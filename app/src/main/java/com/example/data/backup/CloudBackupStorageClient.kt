package com.example.data.backup

import com.example.data.sync.SupabaseAuthClient
import com.example.data.sync.SyncHttpResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

data class CloudBackupItem(
    val name: String,
    val updatedAt: String,
    val sizeBytes: Long
)

interface BackupStorageTransport {
    suspend fun uploadObject(
        supabaseUrl: String,
        anonKey: String,
        accessToken: String,
        bucket: String,
        objectPath: String,
        bytes: ByteArray
    ): SyncHttpResponse

    suspend fun listObjects(
        supabaseUrl: String,
        anonKey: String,
        accessToken: String,
        bucket: String,
        prefix: String
    ): SyncHttpResponse

    suspend fun downloadObject(
        supabaseUrl: String,
        anonKey: String,
        accessToken: String,
        bucket: String,
        objectPath: String
    ): Pair<Int, ByteArray>
}

class HttpUrlConnectionBackupStorageTransport(
    private val allowInsecureForTests: Boolean = false
) : BackupStorageTransport {
    override suspend fun uploadObject(
        supabaseUrl: String,
        anonKey: String,
        accessToken: String,
        bucket: String,
        objectPath: String,
        bytes: ByteArray
    ): SyncHttpResponse = withContext(Dispatchers.IO) {
        if (!allowInsecureForTests && !supabaseUrl.startsWith("https://", ignoreCase = true)) {
            throw SecurityException("Refusing non-HTTPS Supabase Storage endpoint.")
        }
        val cleanBase = supabaseUrl.trimEnd('/')
        val conn = (URL("$cleanBase/storage/v1/object/$bucket/$objectPath").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 30_000
            doOutput = true
            setRequestProperty("Content-Type", "application/octet-stream")
            setRequestProperty("x-upsert", "true")
            setRequestProperty("apikey", anonKey)
            setRequestProperty("Authorization", "Bearer $accessToken")
        }
        try {
            conn.outputStream.use {
                it.write(bytes)
                it.flush()
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            val body = stream?.let { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText() }.orEmpty()
            SyncHttpResponse(code, body)
        } finally {
            conn.disconnect()
        }
    }

    override suspend fun listObjects(
        supabaseUrl: String,
        anonKey: String,
        accessToken: String,
        bucket: String,
        prefix: String
    ): SyncHttpResponse = withContext(Dispatchers.IO) {
        if (!allowInsecureForTests && !supabaseUrl.startsWith("https://", ignoreCase = true)) {
            throw SecurityException("Refusing non-HTTPS Supabase Storage endpoint.")
        }
        val cleanBase = supabaseUrl.trimEnd('/')
        val payload = JSONObject().apply {
            put("prefix", prefix)
            put("limit", 50)
            put("offset", 0)
            put("sortBy", JSONObject().apply {
                put("column", "updated_at")
                put("order", "desc")
            })
        }.toString()
        val conn = (URL("$cleanBase/storage/v1/object/list/$bucket").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 12_000
            readTimeout = 15_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("apikey", anonKey)
            setRequestProperty("Authorization", "Bearer $accessToken")
        }
        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            val body = stream?.let { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText() }.orEmpty()
            SyncHttpResponse(code, body)
        } finally {
            conn.disconnect()
        }
    }

    override suspend fun downloadObject(
        supabaseUrl: String,
        anonKey: String,
        accessToken: String,
        bucket: String,
        objectPath: String
    ): Pair<Int, ByteArray> = withContext(Dispatchers.IO) {
        if (!allowInsecureForTests && !supabaseUrl.startsWith("https://", ignoreCase = true)) {
            throw SecurityException("Refusing non-HTTPS Supabase Storage endpoint.")
        }
        val cleanBase = supabaseUrl.trimEnd('/')
        val conn = (URL("$cleanBase/storage/v1/object/$bucket/$objectPath").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("apikey", anonKey)
            setRequestProperty("Authorization", "Bearer $accessToken")
        }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            val out = ByteArrayOutputStream()
            if (stream != null) {
                val buf = ByteArray(8192)
                var total = 0
                stream.use { s ->
                    while (true) {
                        val read = s.read(buf)
                        if (read <= 0) break
                        total += read
                        require(total <= MAX_CLOUD_BACKUP_BYTES) { "Cloud backup exceeds 50 MB safety limit." }
                        out.write(buf, 0, read)
                    }
                }
            }
            code to out.toByteArray()
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        private const val MAX_CLOUD_BACKUP_BYTES = 50 * 1024 * 1024
    }
}

/**
 * Uploads, lists, and downloads portable AES-256-GCM `.bco` backup archives to the owner's
 * private Supabase Storage bucket (`encrypted-backups/<auth.uid()>/<filename>.bco`).
 * Plaintext uploads are rejected strictly before any network call.
 */
class CloudBackupStorageClient(
    private val supabaseAuthClient: SupabaseAuthClient,
    private val transport: BackupStorageTransport = HttpUrlConnectionBackupStorageTransport()
) {
    suspend fun uploadEncryptedBackup(
        archiveBytes: ByteArray,
        fileName: String
    ): Result<String> {
        if (!hasValidBcoHeader(archiveBytes)) {
            return Result.failure(SecurityException("Refusing upload: payload is not a valid BCO_ENC1 encrypted archive."))
        }
        val session = supabaseAuthClient.currentSession()
        if (!session.isAuthenticated || session.userId.isBlank()) {
            return Result.failure(IllegalStateException("Sign in with Supabase Auth before uploading cloud backups."))
        }
        var token = supabaseAuthClient.getValidAccessToken().getOrElse {
            return Result.failure(it)
        }
        val safeName = sanitizeBcoFileName(fileName)
        val objectPath = "${session.userId}/$safeName"
        return try {
            var resp = transport.uploadObject(
                supabaseUrl = session.supabaseUrl,
                anonKey = session.supabaseAnonKey,
                accessToken = token,
                bucket = BUCKET_NAME,
                objectPath = objectPath,
                bytes = archiveBytes
            )
            if (resp.statusCode == 401) {
                val refreshed = supabaseAuthClient.refreshSession()
                if (refreshed.isSuccess) {
                    token = refreshed.getOrThrow().accessToken
                    resp = transport.uploadObject(
                        supabaseUrl = session.supabaseUrl,
                        anonKey = session.supabaseAnonKey,
                        accessToken = token,
                        bucket = BUCKET_NAME,
                        objectPath = objectPath,
                        bytes = archiveBytes
                    )
                }
            }
            if (resp.statusCode in 200..299) {
                Result.success(safeName)
            } else {
                Result.failure(IllegalStateException("Cloud backup upload failed (HTTP ${resp.statusCode})."))
            }
        } catch (e: Exception) {
            Result.failure(IllegalStateException("Cloud backup upload error: ${e.message ?: "network error"}"))
        }
    }

    suspend fun listEncryptedBackups(): Result<List<CloudBackupItem>> {
        val session = supabaseAuthClient.currentSession()
        if (!session.isAuthenticated || session.userId.isBlank()) {
            return Result.failure(IllegalStateException("Sign in with Supabase Auth to list cloud backups."))
        }
        var token = supabaseAuthClient.getValidAccessToken().getOrElse {
            return Result.failure(it)
        }
        return try {
            var resp = transport.listObjects(
                supabaseUrl = session.supabaseUrl,
                anonKey = session.supabaseAnonKey,
                accessToken = token,
                bucket = BUCKET_NAME,
                prefix = session.userId
            )
            if (resp.statusCode == 401) {
                val refreshed = supabaseAuthClient.refreshSession()
                if (refreshed.isSuccess) {
                    token = refreshed.getOrThrow().accessToken
                    resp = transport.listObjects(
                        supabaseUrl = session.supabaseUrl,
                        anonKey = session.supabaseAnonKey,
                        accessToken = token,
                        bucket = BUCKET_NAME,
                        prefix = session.userId
                    )
                }
            }
            if (resp.statusCode !in 200..299) {
                return Result.failure(IllegalStateException("Unable to list cloud backups (HTTP ${resp.statusCode})."))
            }
            val arr = JSONArray(resp.body)
            val items = buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val name = obj.optString("name", "")
                    if (!name.endsWith(".bco", ignoreCase = true)) continue
                    val meta = obj.optJSONObject("metadata")
                    add(
                        CloudBackupItem(
                            name = name,
                            updatedAt = obj.optString("updated_at", ""),
                            sizeBytes = meta?.optLong("size", 0L) ?: 0L
                        )
                    )
                }
            }
            Result.success(items)
        } catch (e: Exception) {
            Result.failure(IllegalStateException("Cloud backup list error: ${e.message ?: "network error"}"))
        }
    }

    suspend fun downloadEncryptedBackup(fileName: String): Result<ByteArray> {
        val session = supabaseAuthClient.currentSession()
        if (!session.isAuthenticated || session.userId.isBlank()) {
            return Result.failure(IllegalStateException("Sign in with Supabase Auth to download cloud backups."))
        }
        var token = supabaseAuthClient.getValidAccessToken().getOrElse {
            return Result.failure(it)
        }
        val safeName = sanitizeBcoFileName(fileName)
        val objectPath = "${session.userId}/$safeName"
        return try {
            var (code, bytes) = transport.downloadObject(
                supabaseUrl = session.supabaseUrl,
                anonKey = session.supabaseAnonKey,
                accessToken = token,
                bucket = BUCKET_NAME,
                objectPath = objectPath
            )
            if (code == 401) {
                val refreshed = supabaseAuthClient.refreshSession()
                if (refreshed.isSuccess) {
                    token = refreshed.getOrThrow().accessToken
                    val retry = transport.downloadObject(
                        supabaseUrl = session.supabaseUrl,
                        anonKey = session.supabaseAnonKey,
                        accessToken = token,
                        bucket = BUCKET_NAME,
                        objectPath = objectPath
                    )
                    code = retry.first
                    bytes = retry.second
                }
            }
            if (code !in 200..299) {
                return Result.failure(IllegalStateException("Cloud backup download failed (HTTP $code)."))
            }
            if (!hasValidBcoHeader(bytes)) {
                return Result.failure(SecurityException("Downloaded object is not a valid BCO_ENC1 encrypted archive."))
            }
            Result.success(bytes)
        } catch (e: Exception) {
            Result.failure(IllegalStateException("Cloud backup download error: ${e.message ?: "network error"}"))
        }
    }

    companion object {
        const val BUCKET_NAME = "encrypted-backups"
        private val MAGIC_BYTES = "BCO_ENC1".toByteArray(Charsets.US_ASCII)

        fun hasValidBcoHeader(bytes: ByteArray): Boolean =
            bytes.size > 32 && bytes.copyOfRange(0, MAGIC_BYTES.size).contentEquals(MAGIC_BYTES)

        fun sanitizeBcoFileName(raw: String): String {
            val base = raw.substringAfterLast('/').substringAfterLast('\\')
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                .trim('_')
                .ifBlank { "bizchefs-one-backup.bco" }
            return if (base.endsWith(".bco", ignoreCase = true)) base else "$base.bco"
        }
    }
}
