package com.example.data.comms

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

data class TelegramHttpResponse(
    val statusCode: Int,
    val body: String
)

interface TelegramHttpTransport {
    suspend fun get(url: String): TelegramHttpResponse
    suspend fun postJson(url: String, jsonBody: String): TelegramHttpResponse
}

class HttpUrlConnectionTelegramTransport : TelegramHttpTransport {
    override suspend fun get(url: String): TelegramHttpResponse = withContext(Dispatchers.IO) {
        if (!url.startsWith("https://api.telegram.org/")) {
            throw SecurityException("Refusing non-Telegram HTTPS endpoint.")
        }
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 15_000
        }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            val body = stream?.let { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText() }.orEmpty()
            TelegramHttpResponse(code, body)
        } finally {
            conn.disconnect()
        }
    }

    override suspend fun postJson(url: String, jsonBody: String): TelegramHttpResponse = withContext(Dispatchers.IO) {
        if (!url.startsWith("https://api.telegram.org/")) {
            throw SecurityException("Refusing non-Telegram HTTPS endpoint.")
        }
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 15_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(jsonBody) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            val body = stream?.let { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText() }.orEmpty()
            TelegramHttpResponse(code, body)
        } finally {
            conn.disconnect()
        }
    }
}

data class TelegramBotProfile(
    val id: Long,
    val username: String,
    val firstName: String
)

data class TelegramSendResult(
    val messageId: Long,
    val chatId: String,
    val sentEpochSec: Long
)

data class TelegramIncomingMessage(
    val updateId: Long,
    val messageId: Long,
    val chatId: String,
    val senderLabel: String,
    val text: String,
    val timestampEpochMs: Long
)

/**
 * Real Telegram Bot API client over HTTPS.
 * Delivery is reported as confirmed ONLY when api.telegram.org returns ok=true with a message_id.
 * Never logs the bot token.
 */
class TelegramBotClient(
    private val transport: TelegramHttpTransport = HttpUrlConnectionTelegramTransport()
) {
    suspend fun verifyBotToken(botToken: String): Result<TelegramBotProfile> {
        val cleanToken = botToken.trim()
        if (cleanToken.isBlank() || !cleanToken.contains(':')) {
            return Result.failure(IllegalArgumentException("Enter a valid Telegram Bot token (from @BotFather)."))
        }
        return try {
            val resp = transport.get("$TELEGRAM_BASE_URL/bot$cleanToken/getMe")
            val json = JSONObject(resp.body)
            if (resp.statusCode in 200..299 && json.optBoolean("ok", false)) {
                val res = json.getJSONObject("result")
                Result.success(
                    TelegramBotProfile(
                        id = res.getLong("id"),
                        username = res.optString("username", "bot"),
                        firstName = res.optString("first_name", "BizChefs Bot")
                    )
                )
            } else {
                val desc = json.optString("description").ifBlank { "HTTP ${resp.statusCode}" }
                Result.failure(IllegalStateException("Telegram verification failed: $desc"))
            }
        } catch (e: Exception) {
            Result.failure(IllegalStateException("Telegram API unreachable: ${e.message ?: "network error"}"))
        }
    }

    suspend fun sendMessage(
        botToken: String,
        chatId: String,
        text: String
    ): Result<TelegramSendResult> {
        val cleanToken = botToken.trim()
        val cleanChatId = chatId.trim()
        val cleanText = text.trim()
        if (cleanToken.isBlank()) return Result.failure(IllegalStateException("Telegram bot token is not configured."))
        if (cleanChatId.isBlank()) return Result.failure(IllegalArgumentException("Target Telegram Chat ID is required."))
        if (cleanText.isBlank()) return Result.failure(IllegalArgumentException("Message text cannot be empty."))

        return try {
            val payload = JSONObject().apply {
                put("chat_id", cleanChatId)
                put("text", cleanText.take(4096))
            }.toString()
            val resp = transport.postJson("$TELEGRAM_BASE_URL/bot$cleanToken/sendMessage", payload)
            val json = JSONObject(resp.body)
            if (resp.statusCode in 200..299 && json.optBoolean("ok", false)) {
                val res = json.getJSONObject("result")
                Result.success(
                    TelegramSendResult(
                        messageId = res.getLong("message_id"),
                        chatId = res.optJSONObject("chat")?.opt("id")?.toString() ?: cleanChatId,
                        sentEpochSec = res.optLong("date", System.currentTimeMillis() / 1000L)
                    )
                )
            } else {
                val desc = json.optString("description").ifBlank { "HTTP ${resp.statusCode}" }
                Result.failure(IllegalStateException("Telegram delivery failed: $desc"))
            }
        } catch (e: Exception) {
            Result.failure(IllegalStateException("Telegram delivery error: ${e.message ?: "network error"}"))
        }
    }

    suspend fun fetchUpdates(
        botToken: String,
        offset: Long = 0L
    ): Result<Pair<List<TelegramIncomingMessage>, Long>> {
        val cleanToken = botToken.trim()
        if (cleanToken.isBlank()) return Result.failure(IllegalStateException("Telegram bot token is not configured."))
        return try {
            val query = if (offset > 0L) "?offset=$offset&limit=25" else "?limit=25"
            val resp = transport.get("$TELEGRAM_BASE_URL/bot$cleanToken/getUpdates$query")
            val json = JSONObject(resp.body)
            if (resp.statusCode !in 200..299 || !json.optBoolean("ok", false)) {
                val desc = json.optString("description").ifBlank { "HTTP ${resp.statusCode}" }
                return Result.failure(IllegalStateException("Telegram poll failed: $desc"))
            }
            val arr = json.optJSONArray("result")
            val items = mutableListOf<TelegramIncomingMessage>()
            var maxUpdateId = offset - 1
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val upd = arr.getJSONObject(i)
                    val updateId = upd.getLong("update_id")
                    if (updateId > maxUpdateId) maxUpdateId = updateId
                    val msg = upd.optJSONObject("message") ?: continue
                    val msgText = msg.optString("text").trim()
                    if (msgText.isEmpty()) continue
                    val chat = msg.optJSONObject("chat")
                    val from = msg.optJSONObject("from")
                    val chatId = chat?.opt("id")?.toString().orEmpty()
                    val senderLabel = from?.optString("username")?.takeIf { it.isNotBlank() }?.let { "@$it" }
                        ?: from?.optString("first_name")?.takeIf { it.isNotBlank() }
                        ?: chatId
                    items += TelegramIncomingMessage(
                        updateId = updateId,
                        messageId = msg.optLong("message_id", 0L),
                        chatId = chatId,
                        senderLabel = senderLabel,
                        text = msgText,
                        timestampEpochMs = msg.optLong("date", System.currentTimeMillis() / 1000L) * 1000L
                    )
                }
            }
            val nextOffset = if (maxUpdateId >= offset) maxUpdateId + 1 else offset
            Result.success(items to nextOffset)
        } catch (e: Exception) {
            Result.failure(IllegalStateException("Telegram poll error: ${e.message ?: "network error"}"))
        }
    }

    companion object {
        private const val TELEGRAM_BASE_URL = "https://api.telegram.org"
    }
}
