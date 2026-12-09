package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.security.CryptoBox
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONObject

private val Context.channelSecretsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "bizchefs_channel_secrets"
)

data class TelegramSecretConfig(
    val botToken: String = "",
    val defaultChatId: String = "",
    val botUsername: String = "",
    val lastUpdateOffset: Long = 0L,
    val verifiedAtEpochMs: Long? = null,
    val allowedChatIdsCsv: String = "",
    val edgeDispatchUrl: String = "",
    val useServerEdgeMode: Boolean = false
) {
    val allowedChatIds: Set<String>
        get() = (allowedChatIdsCsv.split(',') + defaultChatId)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .toSet()

    val isConfigured: Boolean
        get() = if (useServerEdgeMode) {
            edgeDispatchUrl.startsWith("https://", ignoreCase = true) && defaultChatId.isNotBlank()
        } else {
            botToken.isNotBlank() && defaultChatId.isNotBlank()
        }

    val hasToken: Boolean get() = botToken.isNotBlank()

    fun maskedBotToken(): String {
        val clean = botToken.trim()
        if (clean.length <= 10) return if (clean.isEmpty()) "" else "••••"
        return "${clean.take(6)}••••${clean.takeLast(4)}"
    }
}

/**
 * Hardware-backed sealed store for external messaging secrets (such as Telegram Bot tokens)
 * and authorized chat ID allowlists.
 * Tokens are encrypted with AndroidKeystore AES-GCM and are never persisted in Room tables or audit logs.
 */
class ChannelSecretStore(
    private val context: Context,
    private val cryptoBox: CryptoBox,
    private val dataStore: DataStore<Preferences> = context.channelSecretsDataStore
) {
    private object Keys {
        val SEALED_TELEGRAM_CONFIG = stringPreferencesKey("sealed_telegram_secret_v1")
    }

    val telegramSecretFlow: Flow<TelegramSecretConfig> = dataStore.data.map { prefs ->
        decodeTelegram(prefs)
    }

    suspend fun getTelegramSecret(): TelegramSecretConfig =
        decodeTelegram(dataStore.data.first())

    suspend fun saveTelegramSecret(
        botToken: String,
        defaultChatId: String,
        botUsername: String = "",
        verifiedAtEpochMs: Long? = null,
        allowedChatIdsCsv: String? = null,
        edgeDispatchUrl: String? = null,
        useServerEdgeMode: Boolean? = null
    ) {
        dataStore.edit { prefs ->
            val current = decodeTelegram(prefs)
            val nextToken = botToken.trim()
            val cleanEdgeUrl = (edgeDispatchUrl ?: current.edgeDispatchUrl).trim()
            val nextEdgeMode = useServerEdgeMode ?: current.useServerEdgeMode
            require(!nextEdgeMode || cleanEdgeUrl.startsWith("https://", ignoreCase = true)) {
                "Server-side Telegram Edge Dispatch URL must use https://."
            }
            val next = TelegramSecretConfig(
                botToken = nextToken,
                defaultChatId = defaultChatId.trim(),
                botUsername = botUsername.ifBlank { current.botUsername },
                lastUpdateOffset = current.lastUpdateOffset,
                verifiedAtEpochMs = verifiedAtEpochMs ?: if (nextToken == current.botToken) current.verifiedAtEpochMs else null,
                allowedChatIdsCsv = (allowedChatIdsCsv ?: current.allowedChatIdsCsv).trim(),
                edgeDispatchUrl = cleanEdgeUrl,
                useServerEdgeMode = nextEdgeMode
            )
            prefs[Keys.SEALED_TELEGRAM_CONFIG] = cryptoBox.encrypt(encodeTelegram(next))
        }
    }

    suspend fun updateTelegramVerification(
        botUsername: String,
        verifiedAtEpochMs: Long
    ) {
        dataStore.edit { prefs ->
            val current = decodeTelegram(prefs)
            val next = current.copy(
                botUsername = botUsername,
                verifiedAtEpochMs = verifiedAtEpochMs
            )
            prefs[Keys.SEALED_TELEGRAM_CONFIG] = cryptoBox.encrypt(encodeTelegram(next))
        }
    }

    suspend fun updateTelegramOffset(nextOffset: Long) {
        dataStore.edit { prefs ->
            val current = decodeTelegram(prefs)
            val next = current.copy(lastUpdateOffset = maxOf(current.lastUpdateOffset, nextOffset))
            prefs[Keys.SEALED_TELEGRAM_CONFIG] = cryptoBox.encrypt(encodeTelegram(next))
        }
    }

    private fun decodeTelegram(prefs: Preferences): TelegramSecretConfig {
        val sealed = prefs[Keys.SEALED_TELEGRAM_CONFIG] ?: return TelegramSecretConfig()
        val raw = cryptoBox.decrypt(sealed) ?: return TelegramSecretConfig()
        return try {
            val obj = JSONObject(raw)
            TelegramSecretConfig(
                botToken = obj.optString("botToken", ""),
                defaultChatId = obj.optString("defaultChatId", ""),
                botUsername = obj.optString("botUsername", ""),
                lastUpdateOffset = obj.optLong("lastUpdateOffset", 0L),
                verifiedAtEpochMs = if (obj.has("verifiedAtEpochMs") && !obj.isNull("verifiedAtEpochMs")) {
                    obj.optLong("verifiedAtEpochMs")
                } else null,
                allowedChatIdsCsv = obj.optString("allowedChatIdsCsv", ""),
                edgeDispatchUrl = obj.optString("edgeDispatchUrl", ""),
                useServerEdgeMode = obj.optBoolean("useServerEdgeMode", false)
            )
        } catch (_: Exception) {
            TelegramSecretConfig()
        }
    }

    private fun encodeTelegram(cfg: TelegramSecretConfig): String = JSONObject().apply {
        put("botToken", cfg.botToken)
        put("defaultChatId", cfg.defaultChatId)
        put("botUsername", cfg.botUsername)
        put("lastUpdateOffset", cfg.lastUpdateOffset)
        if (cfg.verifiedAtEpochMs != null) put("verifiedAtEpochMs", cfg.verifiedAtEpochMs)
        else put("verifiedAtEpochMs", JSONObject.NULL)
        put("allowedChatIdsCsv", cfg.allowedChatIdsCsv)
        put("edgeDispatchUrl", cfg.edgeDispatchUrl)
        put("useServerEdgeMode", cfg.useServerEdgeMode)
    }.toString()
}
