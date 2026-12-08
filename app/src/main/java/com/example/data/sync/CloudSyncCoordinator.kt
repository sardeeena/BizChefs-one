package com.example.data.sync

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.security.CryptoBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

private val Context.syncOutboxDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "bizchefs_sync_outbox"
)

enum class SyncBackendStatus {
    LOCAL_ONLY_UNCONFIGURED,
    READY_IDLE,
    PENDING_CHANGES,
    SYNCED,
    ERROR_RETRYABLE
}

enum class OutboxStatus {
    PENDING,
    SYNCED,
    FAILED,
    CONFLICT_PROTECTED
}

data class SyncEndpointConfig(
    val supabaseUrl: String = "",
    val supabaseAnonKey: String = "",
    val userAccessToken: String = "",
    val enabled: Boolean = false,
    val lastSyncedEpochMs: Long? = null,
    val lastSyncNote: String = "Local-first vault active (no remote Supabase URL configured)."
) {
    val isConfigured: Boolean
        get() = enabled &&
            supabaseUrl.startsWith("https://", ignoreCase = true) &&
            supabaseAnonKey.isNotBlank() &&
            userAccessToken.isNotBlank()
}

data class SyncOutboxItem(
    val id: String,
    val ownerId: String,
    val entityTable: String,
    val entityId: String,
    val operation: String, // "UPSERT" or "INSERT_ONLY"
    val payloadJson: String,
    val idempotencyKey: String,
    val attemptCount: Int,
    val status: OutboxStatus,
    val lastError: String = "",
    val createdAtEpochMs: Long
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("ownerId", ownerId)
        put("entityTable", entityTable)
        put("entityId", entityId)
        put("operation", operation)
        put("payloadJson", payloadJson)
        put("idempotencyKey", idempotencyKey)
        put("attemptCount", attemptCount)
        put("status", status.name)
        put("lastError", lastError)
        put("createdAtEpochMs", createdAtEpochMs)
    }

    companion object {
        fun fromJson(obj: JSONObject): SyncOutboxItem? = try {
            val status = OutboxStatus.entries.firstOrNull { it.name == obj.optString("status") }
                ?: OutboxStatus.PENDING
            SyncOutboxItem(
                id = obj.getString("id"),
                ownerId = obj.getString("ownerId"),
                entityTable = obj.getString("entityTable"),
                entityId = obj.getString("entityId"),
                operation = obj.optString("operation", "UPSERT"),
                payloadJson = obj.optString("payloadJson", "{}"),
                idempotencyKey = obj.optString("idempotencyKey"),
                attemptCount = obj.optInt("attemptCount", 0),
                status = status,
                lastError = obj.optString("lastError", ""),
                createdAtEpochMs = obj.optLong("createdAtEpochMs", 0L)
            )
        } catch (_: Exception) {
            null
        }
    }
}

data class SyncFlushResult(
    val backendStatus: SyncBackendStatus,
    val pushedCount: Int,
    val skippedProtectedCount: Int,
    val failedCount: Int,
    val summary: String
)

data class SyncHttpResponse(
    val statusCode: Int,
    val body: String
)

interface SyncHttpTransport {
    suspend fun pushOutboxRecord(
        supabaseUrl: String,
        anonKey: String,
        accessToken: String,
        table: String,
        insertOnly: Boolean,
        payloadJson: String
    ): SyncHttpResponse
}

class HttpUrlConnectionSyncTransport : SyncHttpTransport {
    override suspend fun pushOutboxRecord(
        supabaseUrl: String,
        anonKey: String,
        accessToken: String,
        table: String,
        insertOnly: Boolean,
        payloadJson: String
    ): SyncHttpResponse = withContext(Dispatchers.IO) {
        if (!supabaseUrl.startsWith("https://", ignoreCase = true)) {
            throw SecurityException("Refusing non-HTTPS Supabase endpoint.")
        }
        val cleanBase = supabaseUrl.trimEnd('/')
        val endpoint = "$cleanBase/rest/v1/$table"
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 15_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("apikey", anonKey)
            setRequestProperty("Authorization", "Bearer $accessToken")
            // Append-only ledger & audit tables strictly reject overwrite conflicts via ignore-duplicates
            setRequestProperty(
                "Prefer",
                if (insertOnly) "resolution=ignore-duplicates,return=minimal" else "resolution=merge-duplicates,return=minimal"
            )
        }
        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payloadJson) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            val body = stream?.let { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText() }.orEmpty()
            SyncHttpResponse(code, body)
        } finally {
            conn.disconnect()
        }
    }
}

/**
 * Offline-first Cloud Sync Coordinator and Outbox Queue.
 * - Never blocks local Room database writes.
 * - Preserves Room as local source of truth; honestly reports LOCAL_ONLY_UNCONFIGURED when backend
 *   credentials are absent instead of simulating cloud sync.
 * - Enforces append-only INSERT_ONLY protection for financial_records & audit_events (never LWW).
 */
class CloudSyncCoordinator(
    private val context: Context,
    private val cryptoBox: CryptoBox,
    private val transport: SyncHttpTransport = HttpUrlConnectionSyncTransport(),
    private val dataStore: DataStore<Preferences> = context.syncOutboxDataStore
) {
    private object Keys {
        val SEALED_CONFIG = stringPreferencesKey("sealed_sync_config_v1")
        val SEALED_OUTBOX = stringPreferencesKey("sealed_sync_outbox_v1")
    }

    val configFlow: Flow<SyncEndpointConfig> = dataStore.data.map { decodeConfig(it) }

    fun observeOutboxForOwner(ownerId: String): Flow<List<SyncOutboxItem>> =
        dataStore.data.map { prefs ->
            if (ownerId.isBlank()) emptyList()
            else decodeOutbox(prefs).filter { it.ownerId == ownerId }.sortedByDescending { it.createdAtEpochMs }
        }

    suspend fun saveSyncConfig(
        supabaseUrl: String,
        supabaseAnonKey: String,
        userAccessToken: String,
        enabled: Boolean
    ): Result<SyncEndpointConfig> {
        val cleanUrl = supabaseUrl.trim()
        if (enabled && !cleanUrl.startsWith("https://", ignoreCase = true)) {
            return Result.failure(IllegalArgumentException("Supabase URL must start with https://"))
        }
        var next = SyncEndpointConfig()
        dataStore.edit { prefs ->
            val current = decodeConfig(prefs)
            next = current.copy(
                supabaseUrl = cleanUrl,
                supabaseAnonKey = supabaseAnonKey.trim(),
                userAccessToken = userAccessToken.trim(),
                enabled = enabled,
                lastSyncNote = if (enabled && cleanUrl.isNotBlank() && userAccessToken.isNotBlank()) {
                    "Free-tier Supabase sync endpoint configured"
                } else {
                    "Local-first vault active (cloud sync disabled or unconfigured)"
                }
            )
            prefs[Keys.SEALED_CONFIG] = cryptoBox.encrypt(encodeConfig(next))
        }
        return Result.success(next)
    }

    /**
     * Enqueues an idempotent sync record without blocking local operations.
     * Append-only tables (`financial_records`, `audit_events`) automatically receive `INSERT_ONLY` protection.
     */
    suspend fun enqueueLocalMutation(
        ownerId: String,
        entityTable: String,
        entityId: String,
        payloadJson: String,
        idempotencyKey: String = "${entityTable}:${entityId}:${ownerId}"
    ) {
        if (ownerId.isBlank() || entityId.isBlank()) return
        val operation = if (entityTable in APPEND_ONLY_TABLES) "INSERT_ONLY" else "UPSERT"
        val item = SyncOutboxItem(
            id = "syn_${UUID.randomUUID().toString().take(8)}",
            ownerId = ownerId,
            entityTable = entityTable,
            entityId = entityId,
            operation = operation,
            payloadJson = payloadJson,
            idempotencyKey = idempotencyKey,
            attemptCount = 0,
            status = OutboxStatus.PENDING,
            createdAtEpochMs = System.currentTimeMillis()
        )
        dataStore.edit { prefs ->
            val current = decodeOutbox(prefs)
            // Deduplicate pending items with identical idempotencyKey, but never mutate CONFLICT_PROTECTED or INSERT_ONLY ledger rows
            val filtered = current.filterNot {
                it.ownerId == ownerId &&
                    it.idempotencyKey == idempotencyKey &&
                    it.status == OutboxStatus.PENDING &&
                    it.operation != "INSERT_ONLY"
            }
            val alreadyQueuedInsertOnly = current.any {
                it.ownerId == ownerId && it.idempotencyKey == idempotencyKey && it.operation == "INSERT_ONLY"
            }
            val updated = if (operation == "INSERT_ONLY" && alreadyQueuedInsertOnly) {
                current
            } else {
                (listOf(item) + filtered).take(MAX_OUTBOX_ITEMS)
            }
            val arr = JSONArray().apply { updated.forEach { put(it.toJson()) } }
            prefs[Keys.SEALED_OUTBOX] = cryptoBox.encrypt(arr.toString())
        }
    }

    suspend fun flushOutbox(ownerId: String): SyncFlushResult {
        val prefs = dataStore.data.first()
        val config = decodeConfig(prefs)
        val pending = decodeOutbox(prefs).filter {
            it.ownerId == ownerId && (it.status == OutboxStatus.PENDING || it.status == OutboxStatus.FAILED)
        }

        if (!config.isConfigured) {
            return SyncFlushResult(
                backendStatus = SyncBackendStatus.LOCAL_ONLY_UNCONFIGURED,
                pushedCount = 0,
                skippedProtectedCount = 0,
                failedCount = 0,
                summary = "Local-first mode: ${pending.size} change(s) retained locally until a Supabase Free backend URL and JWT are configured."
            )
        }
        if (pending.isEmpty()) {
            return SyncFlushResult(
                backendStatus = SyncBackendStatus.READY_IDLE,
                pushedCount = 0,
                skippedProtectedCount = 0,
                failedCount = 0,
                summary = "All local workspace records are already synchronized."
            )
        }

        var pushed = 0
        var protectedConflicts = 0
        var failed = 0
        val updatedStatuses = mutableMapOf<String, SyncOutboxItem>()

        for (item in pending) {
            val isInsertOnly = item.operation == "INSERT_ONLY" || item.entityTable in APPEND_ONLY_TABLES
            try {
                val resp = transport.pushOutboxRecord(
                    supabaseUrl = config.supabaseUrl,
                    anonKey = config.supabaseAnonKey,
                    accessToken = config.userAccessToken,
                    table = item.entityTable,
                    insertOnly = isInsertOnly,
                    payloadJson = item.payloadJson
                )
                when {
                    resp.statusCode in 200..299 -> {
                        pushed++
                        updatedStatuses[item.id] = item.copy(
                            status = OutboxStatus.SYNCED,
                            attemptCount = item.attemptCount + 1,
                            lastError = ""
                        )
                    }
                    resp.statusCode == 409 && isInsertOnly -> {
                        // Financial/audit row already exists remotely: preserve append-only immutability
                        protectedConflicts++
                        updatedStatuses[item.id] = item.copy(
                            status = OutboxStatus.CONFLICT_PROTECTED,
                            attemptCount = item.attemptCount + 1,
                            lastError = "Remote append-only record preserved (HTTP 409)"
                        )
                    }
                    else -> {
                        failed++
                        updatedStatuses[item.id] = item.copy(
                            status = OutboxStatus.FAILED,
                            attemptCount = item.attemptCount + 1,
                            lastError = "HTTP ${resp.statusCode}"
                        )
                    }
                }
            } catch (e: Exception) {
                failed++
                updatedStatuses[item.id] = item.copy(
                    status = OutboxStatus.FAILED,
                    attemptCount = item.attemptCount + 1,
                    lastError = e.message ?: "Network error"
                )
            }
        }

        val now = System.currentTimeMillis()
        val finalNote = "Synced $pushed, protected $protectedConflicts, failed $failed"
        dataStore.edit { mutable ->
            val latest = decodeOutbox(mutable).map { updatedStatuses[it.id] ?: it }
            val arr = JSONArray().apply { latest.forEach { put(it.toJson()) } }
            mutable[Keys.SEALED_OUTBOX] = cryptoBox.encrypt(arr.toString())

            val cfg = decodeConfig(mutable).copy(
                lastSyncedEpochMs = if (pushed > 0) now else decodeConfig(mutable).lastSyncedEpochMs,
                lastSyncNote = finalNote
            )
            mutable[Keys.SEALED_CONFIG] = cryptoBox.encrypt(encodeConfig(cfg))
        }

        val status = if (failed > 0) SyncBackendStatus.ERROR_RETRYABLE else SyncBackendStatus.SYNCED
        return SyncFlushResult(
            backendStatus = status,
            pushedCount = pushed,
            skippedProtectedCount = protectedConflicts,
            failedCount = failed,
            summary = finalNote
        )
    }

    private fun decodeConfig(prefs: Preferences): SyncEndpointConfig {
        val sealed = prefs[Keys.SEALED_CONFIG] ?: return SyncEndpointConfig()
        val raw = cryptoBox.decrypt(sealed) ?: return SyncEndpointConfig()
        return try {
            val o = JSONObject(raw)
            SyncEndpointConfig(
                supabaseUrl = o.optString("supabaseUrl", ""),
                supabaseAnonKey = o.optString("supabaseAnonKey", ""),
                userAccessToken = o.optString("userAccessToken", ""),
                enabled = o.optBoolean("enabled", false),
                lastSyncedEpochMs = if (o.has("lastSyncedEpochMs") && !o.isNull("lastSyncedEpochMs")) {
                    o.optLong("lastSyncedEpochMs")
                } else null,
                lastSyncNote = o.optString("lastSyncNote", "Local-first vault active")
            )
        } catch (_: Exception) {
            SyncEndpointConfig()
        }
    }

    private fun encodeConfig(cfg: SyncEndpointConfig): String = JSONObject().apply {
        put("supabaseUrl", cfg.supabaseUrl)
        put("supabaseAnonKey", cfg.supabaseAnonKey)
        put("userAccessToken", cfg.userAccessToken)
        put("enabled", cfg.enabled)
        if (cfg.lastSyncedEpochMs != null) put("lastSyncedEpochMs", cfg.lastSyncedEpochMs)
        else put("lastSyncedEpochMs", JSONObject.NULL)
        put("lastSyncNote", cfg.lastSyncNote)
    }.toString()

    private fun decodeOutbox(prefs: Preferences): List<SyncOutboxItem> {
        val sealed = prefs[Keys.SEALED_OUTBOX] ?: return emptyList()
        val raw = cryptoBox.decrypt(sealed) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { SyncOutboxItem.fromJson(it) }?.let { add(it) }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    companion object {
        val APPEND_ONLY_TABLES = setOf("financial_records", "audit_events")
        private const val MAX_OUTBOX_ITEMS = 250
    }
}
