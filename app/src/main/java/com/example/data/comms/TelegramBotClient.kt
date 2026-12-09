package com.example.data.comms

import com.example.data.ai.EdgeHttpTransport
import com.example.data.ai.HttpUrlConnectionEdgeTransport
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

data class TelegramFilteredBatch(
    val accepted: List<TelegramIncomingMessage>,
    val rejectedUnauthorizedCount: Int,
    val skippedDuplicateCount: Int
)

/**
 * Real Telegram Bot API client over HTTPS supporting:
 * 1) Server-side authenticated Supabase Edge Dispatch mode (`telegram-dispatch` keeps TELEGRAM_BOT_TOKEN off-device)
 * 2) Direct Bot API mode sealed via AndroidKeyStore when no server is used
 * Enforces owner chat_id allowlist filtering and update/message deduplication.
 * Delivery is reported as confirmed ONLY when Telegram returns ok=true with a message_id.
 */
class TelegramBotClient(
    private val transport: TelegramHttpTransport = HttpUrlConnectionTelegramTransport(),
    private val edgeTransport: EdgeHttpTransport = HttpUrlConnectionEdgeTransport()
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

    suspend fun verifyBotViaEdge(edgeDispatchUrl: String, bearerJwt: String): Result<TelegramBotProfile> {
        val url = edgeDispatchUrl.trim()
        if (!url.startsWith("https://", ignoreCase = true)) {
            return Result.failure(IllegalArgumentException("Edge Dispatch URL must use https://"))
        }
        if (bearerJwt.isBlank()) {
            return Result.failure(IllegalStateException("Sign in to Supabase Auth before using Edge Telegram mode."))
        }
        return try {
            val resp = edgeTransport.postJson(url, bearerJwt, JSONObject().put("action", "verify_bot").toString())
            val json = JSONObject(resp.body)
            if (resp.statusCode in 200..299 && json.optBoolean("ok", false)) {
                Result.success(
                    TelegramBotProfile(
                        id = json.optLong("id", 0L),
                        username = json.optString("username", "bot"),
                        firstName = json.optString("firstName", "BizChefs Bot")
                    )
                )
            } else {
                val err = json.optString("error").ifBlank { "HTTP ${resp.statusCode}" }
                Result.failure(IllegalStateException("Server Telegram verification failed: $err"))
            }
        } catch (e: Exception) {
            Result.failure(IllegalStateException("Telegram Edge error: ${e.message ?: "network error"}"))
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

    suspend fun sendMessageViaEdge(
        edgeDispatchUrl: String,
        bearerJwt: String,
        chatId: String,
        text: String
    ): Result<TelegramSendResult> {
        val url = edgeDispatchUrl.trim()
        val cleanChatId = chatId.trim()
        val cleanText = text.trim()
        if (!url.startsWith("https://", ignoreCase = true)) {
            return Result.failure(IllegalArgumentException("Edge Dispatch URL must use https://"))
        }
        if (bearerJwt.isBlank()) return Result.failure(IllegalStateException("Sign in to Supabase Auth first."))
        if (cleanChatId.isBlank()) return Result.failure(IllegalArgumentException("Target Telegram Chat ID is required."))
        if (cleanText.isBlank()) return Result.failure(IllegalArgumentException("Message text cannot be empty."))

        return try {
            val payload = JSONObject().apply {
                put("action", "send_message")
                put("chatId", cleanChatId)
                put("text", cleanText.take(4096))
            }.toString()
            val resp = edgeTransport.postJson(url, bearerJwt, payload)
            val json = JSONObject(resp.body)
            if (resp.statusCode in 200..299 && json.optBoolean("ok", false)) {
                Result.success(
                    TelegramSendResult(
                        messageId = json.getLong("messageId"),
                        chatId = json.optString("chatId", cleanChatId),
                        sentEpochSec = json.optLong("sentEpochSec", System.currentTimeMillis() / 1000L)
                    )
                )
            } else {
                val err = json.optString("error").ifBlank { "HTTP ${resp.statusCode}" }
                Result.failure(IllegalStateException("Server Telegram dispatch failed: $err"))
            }
        } catch (e: Exception) {
            Result.failure(IllegalStateException("Server Telegram dispatch error: ${e.message ?: "network error"}"))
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

    suspend fun fetchInboxViaEdge(
        edgeDispatchUrl: String,
        bearerJwt: String,
        sinceEpochMs: Long = 0L
    ): Result<List<TelegramIncomingMessage>> {
        val url = edgeDispatchUrl.trim()
        if (!url.startsWith("https://", ignoreCase = true)) {
            return Result.failure(IllegalArgumentException("Edge Dispatch URL must use https://"))
        }
        if (bearerJwt.isBlank()) return Result.failure(IllegalStateException("Sign in to Supabase Auth first."))
        return try {
            val payload = JSONObject().apply {
                put("action", "fetch_inbox")
                put("sinceEpochMs", sinceEpochMs)
            }.toString()
            val resp = edgeTransport.postJson(url, bearerJwt, payload)
            val json = JSONObject(resp.body)
            if (resp.statusCode !in 200..299 || !json.optBoolean("ok", false)) {
                val err = json.optString("error").ifBlank { "HTTP ${resp.statusCode}" }
                return Result.failure(IllegalStateException("Server Telegram inbox fetch failed: $err"))
            }
            val arr = json.optJSONArray("messages")
            val items = buildList {
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val row = arr.getJSONObject(i)
                        add(
                            TelegramIncomingMessage(
                                updateId = row.optLong("update_id", 0L),
                                messageId = row.optLong("message_id", 0L),
                                chatId = row.optString("chat_id", ""),
                                senderLabel = row.optString("sender_label", ""),
                                text = row.optString("message_text", ""),
                                timestampEpochMs = row.optLong("received_at", 0L)
                            )
                        )
                    }
                }
            }
            Result.success(items)
        } catch (e: Exception) {
            Result.failure(IllegalStateException("Server Telegram inbox error: ${e.message ?: "network error"}"))
        }
    }

    /**
     * Filters raw Telegram updates against the owner's authorized chat allowlist and deduplicates
     * by both update_id and (chat_id, message_id) so spoofed/unlisted chats and replay updates are blocked.
     */
    fun filterAuthorizedUpdates(
        updates: List<TelegramIncomingMessage>,
        allowedChatIds: Set<String>,
        seenKeys: MutableSet<String> = mutableSetOf()
    ): TelegramFilteredBatch {
        val accepted = mutableListOf<TelegramIncomingMessage>()
        var rejectedUnauthorized = 0
        var skippedDuplicates = 0

        for (msg in updates) {
            val cleanChatId = msg.chatId.trim()
            if (allowedChatIds.isEmpty() || cleanChatId !in allowedChatIds) {
                rejectedUnauthorized++
                continue
            }
            val updKey = if (msg.updateId > 0L) "upd:${msg.updateId}" else ""
            val msgKey = "msg:$cleanChatId:${msg.messageId}"
            val isDup = (updKey.isNotEmpty() && updKey in seenKeys) || (msg.messageId > 0L && msgKey in seenKeys)
            if (isDup) {
                skippedDuplicates++
                continue
            }
            if (updKey.isNotEmpty()) seenKeys += updKey
            if (msg.messageId > 0L) seenKeys += msgKey
            accepted += msg
        }

        return TelegramFilteredBatch(
            accepted = accepted,
            rejectedUnauthorizedCount = rejectedUnauthorized,
            skippedDuplicateCount = skippedDuplicates
        )
    }

    companion object {
        private const val TELEGRAM_BASE_URL = "https://api.telegram.org"
    }
}
