package com.example

import com.example.data.ai.EdgeHttpResponse
import com.example.data.ai.EdgeHttpTransport
import com.example.data.comms.TelegramBotClient
import com.example.data.comms.TelegramHttpResponse
import com.example.data.comms.TelegramHttpTransport
import com.example.data.comms.TelegramIncomingMessage
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TelegramSecurityTest {

    @Test
    fun `filterAuthorizedUpdates drops spoofed chat ids and duplicate update or message ids`() {
        val client = TelegramBotClient()
        val raw = listOf(
            TelegramIncomingMessage(1001L, 50L, "999999", "@attacker", "Run malicious action", 1000L),
            TelegramIncomingMessage(1002L, 51L, "123456", "@owner", "Approve order #1", 2000L),
            TelegramIncomingMessage(1002L, 99L, "123456", "@owner", "Duplicate update_id replay", 2001L),
            TelegramIncomingMessage(1003L, 51L, "123456", "@owner", "Duplicate message_id replay", 2002L),
            TelegramIncomingMessage(1004L, 52L, "-100777", "@opsgroup", "Valid secondary group chat", 3000L)
        )

        val batch = client.filterAuthorizedUpdates(
            updates = raw,
            allowedChatIds = setOf("123456", "-100777")
        )

        assertEquals(2, batch.accepted.size)
        assertEquals(1, batch.rejectedUnauthorizedCount)
        assertEquals(2, batch.skippedDuplicateCount)
        assertEquals(51L, batch.accepted[0].messageId)
        assertEquals(52L, batch.accepted[1].messageId)
    }

    @Test
    fun `server edge dispatch mode authenticates with JWT and never requires bot token on phone`() = runTest {
        val actionsSeen = mutableListOf<String>()
        val edgeTransport = object : EdgeHttpTransport {
            override suspend fun postJson(url: String, bearerJwt: String, bodyJson: String): EdgeHttpResponse {
                assertEquals("Bearer supa_jwt_token", "Bearer $bearerJwt")
                val action = JSONObject(bodyJson).getString("action")
                actionsSeen += action
                return when (action) {
                    "verify_bot" -> EdgeHttpResponse(
                        200,
                        """{"ok":true,"id":777,"username":"bizchefs_edge_bot","firstName":"BizChefs Edge"}"""
                    )
                    "send_message" -> EdgeHttpResponse(
                        200,
                        """{"ok":true,"messageId":888,"chatId":"123456","sentEpochSec":1760000000}"""
                    )
                    "fetch_inbox" -> EdgeHttpResponse(
                        200,
                        """{"ok":true,"messages":[{"update_id":301,"message_id":44,"chat_id":"123456","sender_label":"@owner","message_text":"Status check","received_at":1760001000000}]}"""
                    )
                    else -> EdgeHttpResponse(400, """{"error":"unknown"}""")
                }
            }
        }

        val forbiddenDirectTransport = object : TelegramHttpTransport {
            override suspend fun get(url: String): TelegramHttpResponse = error("Direct Bot API must not be called in Edge mode")
            override suspend fun postJson(url: String, jsonBody: String): TelegramHttpResponse = error("Direct Bot API must not be called in Edge mode")
        }

        val client = TelegramBotClient(forbiddenDirectTransport, edgeTransport)
        val url = "https://proj.supabase.co/functions/v1/telegram-dispatch"

        val profile = client.verifyBotViaEdge(url, "supa_jwt_token").getOrThrow()
        assertEquals("bizchefs_edge_bot", profile.username)

        val sent = client.sendMessageViaEdge(url, "supa_jwt_token", "123456", "Hello via Edge").getOrThrow()
        assertEquals(888L, sent.messageId)

        val inbox = client.fetchInboxViaEdge(url, "supa_jwt_token").getOrThrow()
        assertEquals(1, inbox.size)
        assertEquals("Status check", inbox.first().text)
        assertEquals(listOf("verify_bot", "send_message", "fetch_inbox"), actionsSeen)
    }
}
