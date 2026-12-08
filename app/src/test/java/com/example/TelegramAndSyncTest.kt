package com.example

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.test.core.app.ApplicationProvider
import com.example.data.comms.*
import com.example.data.local.ChannelSecretStore
import com.example.data.sync.*
import com.example.domain.model.CommunicationChannel
import com.example.domain.model.MessageDispatchState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TelegramAndSyncTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var dsScope: CoroutineScope
    private val cryptoBox = InMemoryAesGcmCryptoBox()

    private fun newDs(prefix: String): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(scope = dsScope) {
            File(tempFolder.root, "${prefix}_${UUID.randomUUID()}.preferences_pb")
        }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    }

    @After
    fun tearDown() {
        dsScope.cancel()
    }

    @Test
    fun `telegram bot verification, confirmed send, and failed error surface accurately without leaking token`() = runTest {
        val secretDs = newDs("tg_secret")
        val store = ChannelSecretStore(context, cryptoBox, secretDs)
        store.saveTelegramSecret("123456:SECRET_BOT_TOKEN_XYZ", "99887766")

        val fakeTransport = object : TelegramHttpTransport {
            var nextSendOk = true
            override suspend fun get(url: String): TelegramHttpResponse {
                return if (url.endsWith("/getMe")) {
                    TelegramHttpResponse(
                        200,
                        """{"ok":true,"result":{"id":123456,"username":"bizchefs_ops_bot","first_name":"BizChefs Ops"}}"""
                    )
                } else {
                    TelegramHttpResponse(
                        200,
                        """{"ok":true,"result":[{"update_id":501,"message":{"message_id":77,"date":1733660000,"chat":{"id":99887766},"from":{"username":"owner_phone"},"text":"Check kitchen inventory"}}]}"""
                    )
                }
            }

            override suspend fun postJson(url: String, jsonBody: String): TelegramHttpResponse {
                return if (nextSendOk) {
                    TelegramHttpResponse(200, """{"ok":true,"result":{"message_id":4042,"date":1733660100,"chat":{"id":99887766}}}""")
                } else {
                    TelegramHttpResponse(403, """{"ok":false,"description":"Forbidden: bot was blocked by the user"}""")
                }
            }
        }

        val client = TelegramBotClient(fakeTransport)
        val profile = client.verifyBotToken("123456:SECRET_BOT_TOKEN_XYZ").getOrThrow()
        assertEquals("bizchefs_ops_bot", profile.username)

        // Masking hides token in UI
        val cfg = store.getTelegramSecret()
        assertFalse(cfg.maskedBotToken().contains("SECRET_BOT_TOKEN"))

        // Confirmed delivery
        val sendOk = client.sendMessage(cfg.botToken, cfg.defaultChatId, "Morning briefing").getOrThrow()
        assertEquals(4042L, sendOk.messageId)

        // Failed delivery never reports success
        fakeTransport.nextSendOk = false
        val sendErr = client.sendMessage(cfg.botToken, cfg.defaultChatId, "Should fail")
        assertTrue(sendErr.isFailure)

        // Inbound update polling & UnifiedInboxStore recording
        val (updates, nextOffset) = client.fetchUpdates(cfg.botToken, 0L).getOrThrow()
        assertEquals(1, updates.size)
        assertEquals(502L, nextOffset)

        val inbox = UnifiedInboxStore(context, cryptoBox, newDs("inbox"))
        inbox.recordMessage(
            ownerId = "owner_1",
            businessId = "biz_1",
            channel = CommunicationChannel.TELEGRAM,
            direction = InboxDirection.INBOUND,
            peerLabel = updates.first().senderLabel,
            body = updates.first().text,
            dispatchState = MessageDispatchState.DELIVERED,
            externalMessageId = "99887766_77"
        )
        assertEquals(1, inbox.observeForOwner("owner_1").first().size)
        assertEquals(0, inbox.observeForOwner("other_owner").first().size)
    }

    @Test
    fun `offline sync outbox reports unconfigured cleanly and enforces INSERT_ONLY for financial records`() = runTest {
        val syncDs = newDs("sync")
        val seenHeaders = mutableListOf<Boolean>()
        val fakeSyncTransport = object : SyncHttpTransport {
            override suspend fun pushOutboxRecord(
                supabaseUrl: String,
                anonKey: String,
                accessToken: String,
                table: String,
                insertOnly: Boolean,
                payloadJson: String
            ): SyncHttpResponse {
                seenHeaders += insertOnly
                return if (table == "financial_records") {
                    // Simulate duplicate conflict: append-only record preserved on server
                    SyncHttpResponse(409, "Conflict")
                } else {
                    SyncHttpResponse(201, "")
                }
            }
        }

        val coord = CloudSyncCoordinator(context, cryptoBox, fakeSyncTransport, syncDs)
        coord.enqueueLocalMutation("owner_1", "businesses", "biz_1", """{"id":"biz_1"}""")
        coord.enqueueLocalMutation("owner_1", "financial_records", "fin_1", """{"id":"fin_1"}""")

        // Without backend config, stays honestly LOCAL_ONLY_UNCONFIGURED
        val localResult = coord.flushOutbox("owner_1")
        assertEquals(SyncBackendStatus.LOCAL_ONLY_UNCONFIGURED, localResult.backendStatus)

        // Configure valid HTTPS Supabase Free URL
        coord.saveSyncConfig("https://demo.supabase.co", "anon_pub", "jwt_token", enabled = true).getOrThrow()
        val syncResult = coord.flushOutbox("owner_1")
        assertEquals(SyncBackendStatus.SYNCED, syncResult.backendStatus)
        assertEquals(1, syncResult.pushedCount)
        assertEquals(1, syncResult.skippedProtectedCount)
        assertEquals(listOf(true, false), seenHeaders.sortedDescending())

        val outboxItems = coord.observeOutboxForOwner("owner_1").first()
        assertEquals(OutboxStatus.CONFLICT_PROTECTED, outboxItems.first { it.entityTable == "financial_records" }.status)
        assertEquals(OutboxStatus.SYNCED, outboxItems.first { it.entityTable == "businesses" }.status)
    }
}
