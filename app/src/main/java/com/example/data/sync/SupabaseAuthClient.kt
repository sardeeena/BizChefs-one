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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

private val Context.supabaseAuthDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "bizchefs_supabase_auth"
)

data class SupabaseAuthSession(
    val supabaseUrl: String = "",
    val supabaseAnonKey: String = "",
    val userId: String = "",
    val email: String = "",
    val accessToken: String = "",
    val refreshToken: String = "",
    val expiresAtEpochMs: Long = 0L,
    val reauthRequired: Boolean = false,
    val lastStatusNote: String = "Local-first mode (no cloud account connected)"
) {
    val isEndpointConfigured: Boolean
        get() = supabaseUrl.startsWith("https://", ignoreCase = true) && supabaseAnonKey.isNotBlank()

    val isAuthenticated: Boolean
        get() = isEndpointConfigured && accessToken.isNotBlank() && !reauthRequired

    fun isExpiringSoon(nowMs: Long = System.currentTimeMillis()): Boolean =
        expiresAtEpochMs <= 0L || nowMs >= (expiresAtEpochMs - REFRESH_MARGIN_MS)

    companion object {
        const val REFRESH_MARGIN_MS = 90_000L
    }
}

interface SupabaseAuthTransport {
    suspend fun postAuth(
        url: String,
        anonKey: String,
        bearerJwt: String?,
        bodyJson: String
    ): SyncHttpResponse
}

class HttpUrlConnectionSupabaseAuthTransport(
    private val allowInsecureForTests: Boolean = false
) : SupabaseAuthTransport {
    override suspend fun postAuth(
        url: String,
        anonKey: String,
        bearerJwt: String?,
        bodyJson: String
    ): SyncHttpResponse = withContext(Dispatchers.IO) {
        if (!allowInsecureForTests && !url.startsWith("https://", ignoreCase = true)) {
            throw SecurityException("Refusing non-HTTPS Supabase Auth endpoint.")
        }
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 15_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("apikey", anonKey)
            if (!bearerJwt.isNullOrBlank()) {
                setRequestProperty("Authorization", "Bearer $bearerJwt")
            }
        }
        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(bodyJson) }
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
 * Real Supabase Auth (GoTrue v1) session manager with AndroidKeystore AES-GCM sealed tokens,
 * automatic refresh-token rotation before expiry, mutex deduplication, and fail-closed lockout
 * if refresh fails or is revoked.
 */
class SupabaseAuthClient(
    private val context: Context,
    private val cryptoBox: CryptoBox,
    private val transport: SupabaseAuthTransport = HttpUrlConnectionSupabaseAuthTransport(),
    private val dataStore: DataStore<Preferences> = context.supabaseAuthDataStore,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private object Keys {
        val SEALED_SESSION = stringPreferencesKey("sealed_supabase_auth_v1")
    }

    private val refreshMutex = Mutex()

    val sessionFlow: Flow<SupabaseAuthSession> = dataStore.data.map { decodeSession(it) }

    suspend fun currentSession(): SupabaseAuthSession = decodeSession(dataStore.data.first())

    suspend fun signUp(
        supabaseUrl: String,
        supabaseAnonKey: String,
        email: String,
        password: String
    ): Result<SupabaseAuthSession> = authenticate(
        endpointSuffix = "/auth/v1/signup",
        supabaseUrl = supabaseUrl,
        supabaseAnonKey = supabaseAnonKey,
        email = email,
        password = password,
        successNote = "Supabase account created & authenticated"
    )

    suspend fun signIn(
        supabaseUrl: String,
        supabaseAnonKey: String,
        email: String,
        password: String
    ): Result<SupabaseAuthSession> = authenticate(
        endpointSuffix = "/auth/v1/token?grant_type=password",
        supabaseUrl = supabaseUrl,
        supabaseAnonKey = supabaseAnonKey,
        email = email,
        password = password,
        successNote = "Authenticated with Supabase Auth"
    )

    private suspend fun authenticate(
        endpointSuffix: String,
        supabaseUrl: String,
        supabaseAnonKey: String,
        email: String,
        password: String,
        successNote: String
    ): Result<SupabaseAuthSession> {
        val cleanUrl = supabaseUrl.trim().trimEnd('/')
        val cleanAnon = supabaseAnonKey.trim()
        val cleanEmail = email.trim()
        if (!cleanUrl.startsWith("https://", ignoreCase = true)) {
            return Result.failure(IllegalArgumentException("Supabase URL must start with https://"))
        }
        if (cleanAnon.isBlank()) {
            return Result.failure(IllegalArgumentException("Supabase anon public key is required."))
        }
        if (!cleanEmail.contains('@') || cleanEmail.length < 5) {
            return Result.failure(IllegalArgumentException("Enter a valid email address."))
        }
        if (password.length < 8) {
            return Result.failure(IllegalArgumentException("Password must be at least 8 characters."))
        }

        val payload = JSONObject().apply {
            put("email", cleanEmail)
            put("password", password)
        }.toString()

        val resp = try {
            transport.postAuth("$cleanUrl$endpointSuffix", cleanAnon, null, payload)
        } catch (e: Exception) {
            return Result.failure(IllegalStateException("Auth request failed: ${e.message ?: "network error"}"))
        }

        if (resp.statusCode !in 200..299) {
            val errMsg = extractAuthError(resp.body, "HTTP ${resp.statusCode}")
            return Result.failure(IllegalStateException("Supabase Auth failed: $errMsg"))
        }

        val parsed = parseTokenResponse(resp.body, cleanUrl, cleanAnon, cleanEmail, successNote)
            ?: return Result.failure(
                IllegalStateException(
                    "Check your email to confirm signup, then sign in with password."
                )
            )

        saveSession(parsed)
        return Result.success(parsed)
    }

    /**
     * Returns a fresh valid Bearer JWT, automatically rotating tokens via refresh_token
     * if expired or within 90 seconds of expiration. Fail-closed on refresh failure.
     */
    suspend fun getValidAccessToken(): Result<String> {
        val initial = currentSession()
        if (!initial.isEndpointConfigured || initial.accessToken.isBlank() || initial.reauthRequired) {
            return Result.failure(IllegalStateException("Supabase session is not signed in."))
        }
        if (!initial.isExpiringSoon(clockMs())) {
            return Result.success(initial.accessToken)
        }
        return refreshSession(force = false).map { it.accessToken }
    }

    suspend fun refreshSession(force: Boolean = true): Result<SupabaseAuthSession> = refreshMutex.withLock {
        val current = currentSession()
        if (!current.isEndpointConfigured || current.refreshToken.isBlank()) {
            val invalidated = current.copy(
                accessToken = "",
                refreshToken = "",
                expiresAtEpochMs = 0L,
                reauthRequired = true,
                lastStatusNote = "Refresh token unavailable; please sign in again"
            )
            saveSession(invalidated)
            return@withLock Result.failure(IllegalStateException("Refresh token unavailable; please sign in again."))
        }

        // Another coroutine may have just refreshed while waiting on the expiry-triggered mutex
        if (!force && current.accessToken.isNotBlank() && !current.reauthRequired && !current.isExpiringSoon(clockMs())) {
            return@withLock Result.success(current)
        }

        val payload = JSONObject().apply {
            put("refresh_token", current.refreshToken)
        }.toString()

        val resp = try {
            transport.postAuth(
                url = "${current.supabaseUrl.trimEnd('/')}/auth/v1/token?grant_type=refresh_token",
                anonKey = current.supabaseAnonKey,
                bearerJwt = null,
                bodyJson = payload
            )
        } catch (e: Exception) {
            return@withLock Result.failure(
                IllegalStateException("Token refresh network error: ${e.message ?: "offline"}")
            )
        }

        if (resp.statusCode !in 200..299) {
            val errMsg = extractAuthError(resp.body, "HTTP ${resp.statusCode}")
            // Fail closed on 400/401/403 revoked or expired refresh tokens
            val revoked = resp.statusCode in listOf(400, 401, 403)
            val updated = current.copy(
                accessToken = if (revoked) "" else current.accessToken,
                refreshToken = if (revoked) "" else current.refreshToken,
                expiresAtEpochMs = if (revoked) 0L else current.expiresAtEpochMs,
                reauthRequired = revoked,
                lastStatusNote = "Session refresh failed ($errMsg)"
            )
            saveSession(updated)
            return@withLock Result.failure(SecurityException("Session expired ($errMsg). Sign in again."))
        }

        val next = parseTokenResponse(
            rawBody = resp.body,
            supabaseUrl = current.supabaseUrl,
            anonKey = current.supabaseAnonKey,
            fallbackEmail = current.email,
            statusNote = "JWT refreshed automatically"
        ) ?: return@withLock Result.failure(IllegalStateException("Malformed refresh response."))

        saveSession(next)
        Result.success(next)
    }

    suspend fun signOut() {
        val current = currentSession()
        if (current.isEndpointConfigured && current.accessToken.isNotBlank()) {
            try {
                transport.postAuth(
                    url = "${current.supabaseUrl.trimEnd('/')}/auth/v1/logout",
                    anonKey = current.supabaseAnonKey,
                    bearerJwt = current.accessToken,
                    bodyJson = "{}"
                )
            } catch (_: Exception) {
                // Local sign-out proceeds even when offline
            }
        }
        saveSession(
            current.copy(
                userId = "",
                accessToken = "",
                refreshToken = "",
                expiresAtEpochMs = 0L,
                reauthRequired = false,
                lastStatusNote = "Signed out from Supabase Auth"
            )
        )
    }

    private fun parseTokenResponse(
        rawBody: String,
        supabaseUrl: String,
        anonKey: String,
        fallbackEmail: String,
        statusNote: String
    ): SupabaseAuthSession? = try {
        val obj = JSONObject(rawBody)
        val access = obj.optString("access_token").trim()
        val refresh = obj.optString("refresh_token").trim()
        if (access.isBlank()) null
        else {
            val expiresInSec = obj.optLong("expires_in", 3600L).coerceAtLeast(60L)
            val userObj = obj.optJSONObject("user")
            val userId = userObj?.optString("id").orEmpty().trim()
            val email = userObj?.optString("email")?.takeIf { it.isNotBlank() } ?: fallbackEmail
            SupabaseAuthSession(
                supabaseUrl = supabaseUrl,
                supabaseAnonKey = anonKey,
                userId = userId,
                email = email,
                accessToken = access,
                refreshToken = refresh,
                expiresAtEpochMs = clockMs() + (expiresInSec * 1000L),
                reauthRequired = false,
                lastStatusNote = statusNote
            )
        }
    } catch (_: Exception) {
        null
    }

    private fun extractAuthError(rawBody: String, fallback: String): String = try {
        val obj = JSONObject(rawBody)
        obj.optString("error_description")
            .ifBlank { obj.optString("msg") }
            .ifBlank { obj.optString("message") }
            .ifBlank { obj.optString("error") }
            .ifBlank { fallback }
    } catch (_: Exception) {
        fallback
    }

    private suspend fun saveSession(session: SupabaseAuthSession) {
        dataStore.edit { prefs ->
            prefs[Keys.SEALED_SESSION] = cryptoBox.encrypt(encodeSession(session))
        }
    }

    private fun decodeSession(prefs: Preferences): SupabaseAuthSession {
        val sealed = prefs[Keys.SEALED_SESSION] ?: return SupabaseAuthSession()
        val raw = cryptoBox.decrypt(sealed) ?: return SupabaseAuthSession()
        return try {
            val obj = JSONObject(raw)
            SupabaseAuthSession(
                supabaseUrl = obj.optString("supabaseUrl", ""),
                supabaseAnonKey = obj.optString("supabaseAnonKey", ""),
                userId = obj.optString("userId", ""),
                email = obj.optString("email", ""),
                accessToken = obj.optString("accessToken", ""),
                refreshToken = obj.optString("refreshToken", ""),
                expiresAtEpochMs = obj.optLong("expiresAtEpochMs", 0L),
                reauthRequired = obj.optBoolean("reauthRequired", false),
                lastStatusNote = obj.optString("lastStatusNote", "Local-first mode")
            )
        } catch (_: Exception) {
            SupabaseAuthSession()
        }
    }

    private fun encodeSession(s: SupabaseAuthSession): String = JSONObject().apply {
        put("supabaseUrl", s.supabaseUrl)
        put("supabaseAnonKey", s.supabaseAnonKey)
        put("userId", s.userId)
        put("email", s.email)
        put("accessToken", s.accessToken)
        put("refreshToken", s.refreshToken)
        put("expiresAtEpochMs", s.expiresAtEpochMs)
        put("reauthRequired", s.reauthRequired)
        put("lastStatusNote", s.lastStatusNote)
    }.toString()
}
