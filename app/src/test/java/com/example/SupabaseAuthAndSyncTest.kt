package com.example

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.comms.AndroidCommunicationRegistry
import com.example.data.local.BizChefsDatabase
import com.example.data.local.UiPreferences
import com.example.data.local.VaultPreferences
import com.example.data.repository.BizChefsRepository
import com.example.data.sync.*
import com.example.domain.model.LedgerEntryType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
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
class SupabaseAuthAndSyncTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var dsScope: CoroutineScope
    private lateinit var db: BizChefsDatabase
    private lateinit var crypto: InMemoryAesGcmCryptoBox

    private fun newDs(prefix: String): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(scope = dsScope) {
            File(tempFolder.root, "${prefix}_${UUID.randomUUID()}.preferences_pb")
        }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        crypto = InMemoryAesGcmCryptoBox()
        db = Room.inMemoryDatabaseBuilder(context, BizChefsDatabase::class.java)
            .addCallback(BizChefsDatabase.INTEGRITY_CALLBACK)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
        dsScope.cancel()
    }

    @Test
    fun `signIn, auto-refresh near expiry, and fail-closed revocation work cleanly`() = runTest {
        var nowMs = 1_000_000L
        var refreshCalls = 0
        var nextRefreshResp = SyncHttpResponse(
            200,
            """{"access_token":"jwt_rotated","refresh_token":"ref_2","expires_in":3600,"user":{"id":"11111111-1111-1111-1111-111111111111","email":"chef@bizchefs.one"}}"""
        )

        val transport = object : SupabaseAuthTransport {
            override suspend fun postAuth(url: String, anonKey: String, bearerJwt: String?, bodyJson: String): SyncHttpResponse {
                return when {
                    url.contains("grant_type=password") -> SyncHttpResponse(
                        200,
                        """{"access_token":"jwt_initial","refresh_token":"ref_1","expires_in":120,"user":{"id":"11111111-1111-1111-1111-111111111111","email":"chef@bizchefs.one"}}"""
                    )
                    url.contains("grant_type=refresh_token") -> {
                        refreshCalls++
                        nextRefreshResp
                    }
                    else -> SyncHttpResponse(200, "{}")
                }
            }
        }

        val auth = SupabaseAuthClient(
            context = context,
            cryptoBox = crypto,
            transport = transport,
            dataStore = newDs("auth"),
            clockMs = { nowMs }
        )

        val signedIn = auth.signIn("https://proj.supabase.co", "anon_key", "chef@bizchefs.one", "StrongPass!23").getOrThrow()
        assertEquals("jwt_initial", signedIn.accessToken)
        assertEquals("jwt_initial", auth.getValidAccessToken().getOrThrow())
        assertEquals(0, refreshCalls)

        // Advance time into refresh margin (120s - 90s = 30s) -> triggers automatic rotation
        nowMs += 40_000L
        val rotatedToken = auth.getValidAccessToken().getOrThrow()
        assertEquals("jwt_rotated", rotatedToken)
        assertEquals(1, refreshCalls)

        // Revoke token server-side (HTTP 401) -> fails closed & clears tokens
        nextRefreshResp = SyncHttpResponse(401, """{"error":"invalid_grant","error_description":"Refresh token revoked"}""")
        nowMs += 3_550_000L
        val revoked = auth.getValidAccessToken()
        assertTrue(revoked.isFailure)
        val stateAfterRevoke = auth.currentSession()
        assertTrue(stateAfterRevoke.reauthRequired)
        assertFalse(stateAfterRevoke.isAuthenticated)
        assertTrue(stateAfterRevoke.accessToken.isEmpty())
    }

    @Test
    fun `bidirectional sync pushes parent-before-child, retries 401, and pulls preserving local pending and append-only ledger`() = runTest {
        val ui = UiPreferences(context, newDs("ui"))
        val vault = VaultPreferences(context, ui, crypto, pbkdf2Iterations = 12_000, dataStore = newDs("vault"))
        val repo = BizChefsRepository(db, vault, ui, AndroidCommunicationRegistry(context))
        val session = repo.initializeOwner("Tariq", "tariq@bizchefs.one", "4821").getOrThrow()
        val bizLocal = repo.createBusiness("Local Pending Grill", "Food", "USD", "Local edit").getOrThrow()
        repo.logFinancialRecord(bizLocal.id, LedgerEntryType.REVENUE, "Local Sale", "250.00", "USD").getOrThrow()

        var currentAccessToken = "jwt_expired"
        val authTransport = object : SupabaseAuthTransport {
            override suspend fun postAuth(url: String, anonKey: String, bearerJwt: String?, bodyJson: String): SyncHttpResponse {
                return when {
                    url.contains("grant_type=password") -> SyncHttpResponse(
                        200,
                        """{"access_token":"jwt_expired","refresh_token":"ref_ok","expires_in":3600,"user":{"id":"22222222-2222-2222-2222-222222222222","email":"tariq@bizchefs.one"}}"""
                    )
                    url.contains("grant_type=refresh_token") -> {
                        currentAccessToken = "jwt_fresh"
                        SyncHttpResponse(
                            200,
                            """{"access_token":"jwt_fresh","refresh_token":"ref_ok2","expires_in":3600,"user":{"id":"22222222-2222-2222-2222-222222222222","email":"tariq@bizchefs.one"}}"""
                        )
                    }
                    else -> SyncHttpResponse(200, "{}")
                }
            }
        }
        val auth = SupabaseAuthClient(context, crypto, authTransport, newDs("auth2"))
        auth.signIn("https://proj.supabase.co", "anon_pub", "tariq@bizchefs.one", "PassWord!99").getOrThrow()

        val pushedTablesOrder = mutableListOf<String>()
        var strippedOwnerIdSeen = false

        val syncTransport = object : SyncHttpTransport {
            override suspend fun pushOutboxRecord(
                supabaseUrl: String,
                anonKey: String,
                accessToken: String,
                table: String,
                insertOnly: Boolean,
                payloadJson: String
            ): SyncHttpResponse {
                if (accessToken == "jwt_expired") return SyncHttpResponse(401, """{"message":"JWT expired"}""")
                pushedTablesOrder += table
                val json = JSONObject(payloadJson)
                if (!json.has("ownerId") && !json.has("owner_id")) {
                    strippedOwnerIdSeen = true
                }
                return if (table == "financial_records") SyncHttpResponse(409, "duplicate") else SyncHttpResponse(201, "")
            }

            override suspend fun fetchTableRows(
                supabaseUrl: String,
                anonKey: String,
                accessToken: String,
                table: String,
                limit: Int
            ): SyncHttpResponse {
                return when (table) {
                    "businesses" -> SyncHttpResponse(
                        200,
                        """
                        [
                          {"id":"${bizLocal.id}","name":"REMOTE SHOULD NOT OVERWRITE","industry":"Other","currency":"USD","description":"Remote","active":true,"created_at":1000},
                          {"id":"biz_remote_1","name":"Remote Oasis","industry":"Travel","currency":"USD","description":"Pulled from cloud","active":true,"created_at":2000}
                        ]
                        """.trimIndent()
                    )
                    "business_tasks" -> SyncHttpResponse(
                        200,
                        """
                        [
                          {"id":"tsk_remote_1","business_id":"biz_remote_1","assigned_agent_id":null,"title":"Verify Cloud Task","notes":"Pulled cleanly","status":"PENDING","priority":"HIGH","due_at":9000000,"created_at":3000}
                        ]
                        """.trimIndent()
                    )
                    "financial_records" -> SyncHttpResponse(
                        200,
                        """
                        [
                          {"id":"fin_remote_1","business_id":"biz_remote_1","entry_type":"REVENUE","title":"Cloud Invoice","amount_cents":50000,"currency":"USD","verified_source":"Cloud Sync","recorded_at":4000}
                        ]
                        """.trimIndent()
                    )
                    else -> SyncHttpResponse(200, "[]")
                }
            }
        }

        val coordinator = CloudSyncCoordinator(
            context = context,
            cryptoBox = crypto,
            transport = syncTransport,
            dataStore = newDs("sync"),
            supabaseAuthClient = auth
        )

        // Intentionally enqueue child rows BEFORE parent row to verify topological sorting
        coordinator.enqueueLocalMutation(
            ownerId = session.ownerId,
            entityTable = "financial_records",
            entityId = "fin_local_child",
            payloadJson = """{"id":"fin_local_child","business_id":"biz_child_parent","ownerId":"${session.ownerId}","amount_cents":1000}"""
        )
        coordinator.enqueueLocalMutation(
            ownerId = session.ownerId,
            entityTable = "business_tasks",
            entityId = "tsk_local_child",
            payloadJson = """{"id":"tsk_local_child","business_id":"biz_child_parent","ownerId":"${session.ownerId}","title":"Child task"}"""
        )
        // Put bizLocal in outbox too so pullRemoteChanges protects it against remote overwrite
        coordinator.enqueueLocalMutation(
            ownerId = session.ownerId,
            entityTable = "businesses",
            entityId = bizLocal.id,
            payloadJson = """{"id":"${bizLocal.id}","ownerId":"${session.ownerId}","name":"Local Pending Grill"}"""
        )

        // Note: flushOutbox marks bizLocal SYNCED, so enqueue one more local pending edit right after or test pull separately:
        val pushRes = coordinator.flushOutbox(session.ownerId)
        assertEquals(SyncBackendStatus.SYNCED, pushRes.backendStatus)
        assertEquals(listOf("businesses", "business_tasks", "financial_records"), pushedTablesOrder)
        assertTrue(strippedOwnerIdSeen)
        assertEquals(1, pushRes.skippedProtectedCount) // financial_records 409 -> CONFLICT_PROTECTED

        // Now queue an unpushed local change for bizLocal before pulling remote updates
        coordinator.enqueueLocalMutation(
            ownerId = session.ownerId,
            entityTable = "businesses",
            entityId = bizLocal.id,
            payloadJson = """{"id":"${bizLocal.id}","name":"Local Pending Grill"}"""
        )

        val pullRes = coordinator.pullRemoteChanges(db, session.ownerId)
        assertEquals(SyncBackendStatus.SYNCED, pullRes.backendStatus)
        assertEquals(1, pullRes.protectedLocalPendingCount)
        assertTrue(pullRes.pulledInsertedCount >= 3)

        val businesses = repo.businessesFlow.first()
        assertEquals("Local Pending Grill", businesses.first { it.id == bizLocal.id }.name)
        assertEquals("Remote Oasis", businesses.first { it.id == "biz_remote_1" }.name)
        assertTrue(repo.tasksFlow.first().any { it.id == "tsk_remote_1" && it.title == "Verify Cloud Task" })
        assertTrue(repo.financialRecordsFlow.first().any { it.id == "fin_remote_1" && it.amountCents == 50000L })
    }
}
