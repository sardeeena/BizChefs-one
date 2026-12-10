package com.example

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.ai.AiRequestContext
import com.example.data.ai.PlaceholderAiRepository
import com.example.data.comms.AndroidCommunicationRegistry
import com.example.data.comms.TelegramBotClient
import com.example.data.comms.TelegramHttpResponse
import com.example.data.comms.TelegramHttpTransport
import com.example.data.local.BizChefsDatabase
import com.example.data.local.ChannelSecretStore
import com.example.data.local.UiPreferences
import com.example.data.local.VaultPreferences
import com.example.data.repository.BizChefsRepository
import com.example.data.sync.*
import com.example.domain.model.*
import com.example.ui.viewmodel.MainViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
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

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CloudContractAndSyncHardeningTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var dsScope: CoroutineScope
    private lateinit var db: BizChefsDatabase
    private lateinit var crypto: InMemoryAesGcmCryptoBox
    private val mainDispatcher = UnconfinedTestDispatcher()

    private fun newDs(prefix: String): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(scope = dsScope) {
            File(tempFolder.root, "${prefix}_${UUID.randomUUID()}.preferences_pb")
        }

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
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
        Dispatchers.resetMain()
    }

    @Test
    fun `viewmodel outbox payloads strictly match Postgres 001 schema column contract across all synced tables`() = runBlocking {
        withTimeout(15_000L) {
            val ui = UiPreferences(context, newDs("ui_contract"))
            val vault = VaultPreferences(context, ui, crypto, pbkdf2Iterations = 12_000, dataStore = newDs("vault_contract"))
            val repo = BizChefsRepository(db, vault, ui, AndroidCommunicationRegistry(context))
            val session = repo.initializeOwner("Chef Tariq", "tariq@bizchefs.one", "4821").getOrThrow()

            val pushedByTable = mutableMapOf<String, MutableList<JSONObject>>()
            val transport = object : SyncHttpTransport {
                override suspend fun pushOutboxRecord(
                    supabaseUrl: String,
                    anonKey: String,
                    accessToken: String,
                    table: String,
                    insertOnly: Boolean,
                    payloadJson: String
                ): SyncHttpResponse {
                    pushedByTable.getOrPut(table) { mutableListOf() }.add(JSONObject(payloadJson))
                    return SyncHttpResponse(201, "")
                }
            }
            val coordinator = CloudSyncCoordinator(
                context = context,
                cryptoBox = crypto,
                transport = transport,
                dataStore = newDs("sync_contract")
            )
            check(
                coordinator.saveSyncConfig(
                    supabaseUrl = "https://osqzskfotjwxcqhvegkf.supabase.co",
                    supabaseAnonKey = "anon_pub_key",
                    userAccessToken = "jwt_valid_token",
                    enabled = true
                ).getOrThrow().isConfigured
            )

            val telegramTransport = object : TelegramHttpTransport {
                override suspend fun get(url: String): TelegramHttpResponse = TelegramHttpResponse(
                    200,
                    """{"ok":true,"result":{"id":77,"username":"bizchefs_bot","first_name":"BizChefs"}}"""
                )

                override suspend fun postJson(url: String, jsonBody: String): TelegramHttpResponse =
                    TelegramHttpResponse(200, """{"ok":true}""")
            }
            val secretStore = ChannelSecretStore(context, crypto, newDs("chan_sec"))
            val telegramClient = TelegramBotClient(telegramTransport)

            val vmStore = ViewModelStore()
            val vm = ViewModelProvider(
                vmStore,
                object : ViewModelProvider.Factory {
                    @Suppress("UNCHECKED_CAST")
                    override fun <T : ViewModel> create(modelClass: Class<T>): T = MainViewModel(
                        repository = repo,
                        commsRegistry = AndroidCommunicationRegistry(context),
                        channelSecretStore = secretStore,
                        telegramBotClient = telegramClient,
                        cloudSyncCoordinator = coordinator,
                        database = db,
                        appContext = null
                    ) as T
                }
            )[MainViewModel::class.java]
            val collectJob = launch { vm.uiState.collect {} }
            try {
                vm.uiState.first { it.session.isUnlocked && it.session.ownerId == session.ownerId }

                vm.createBusiness("Oasis Bistro", "Hospitality", "USD", "Contract verification")
                val biz = repo.businessesFlow.first { it.isNotEmpty() }.first()

                vm.addBusinessMember(biz.id, "Layla Hassan", "layla@oasis.example", UserRole.OPERATOR, true)
                db.businessMemberDao().observeMembersForOwner(biz.id, session.ownerId).first { it.isNotEmpty() }

                vm.createAiAgent(
                    businessId = biz.id,
                    name = "Nadia Ops",
                    role = AgentRole.CUSTOMER_SUPPORT,
                    responsibilities = "Automate guest logistics",
                    permissions = setOf(
                        AgentPermission.CREATE_TASKS,
                        AgentPermission.READ_TASKS,
                        AgentPermission.TRIGGER_AUTOMATION
                    ),
                    requireApproval = true
                )
                val agent = repo.agentsFlow.first { list -> list.any { it.name == "Nadia Ops" } }
                    .first { it.name == "Nadia Ops" }

                vm.createTask(biz.id, agent.id, "Audit supplier SLA", "Check cold chain", TaskPriority.HIGH)
                repo.tasksFlow.first { list -> list.any { it.title == "Audit supplier SLA" } }

                vm.logFinancialRecord(biz.id, LedgerEntryType.REVENUE, "VIP Catering", "1500.00", "USD")
                repo.financialRecordsFlow.first { list -> list.any { it.title == "VIP Catering" } }

                vm.createAutomationRule(
                    businessId = biz.id,
                    name = "Morning Alert Rule",
                    trigger = AutomationTrigger.DAILY_BRIEFING,
                    conditionText = "08:00 daily",
                    action = AutomationAction.NOTIFY_OWNER,
                    requireApproval = true
                )
                val gatedRule = repo.automationRulesFlow.first { list -> list.any { it.name == "Morning Alert Rule" } }
                    .first { it.name == "Morning Alert Rule" }
                vm.executeAutomationNow(gatedRule)
                val pendingApproval = repo.approvalsFlow.first { list -> list.any { it.status == ApprovalStatus.PENDING } }
                    .first { it.status == ApprovalStatus.PENDING }
                vm.resolveApproval(pendingApproval.id, true)
                repo.approvalsFlow.first { list -> list.any { it.id == pendingApproval.id && it.status == ApprovalStatus.APPROVED } }

                vm.createAutomationRule(
                    businessId = biz.id,
                    name = "Direct Notification Rule",
                    trigger = AutomationTrigger.TASK_OVERDUE,
                    conditionText = "Any overdue task",
                    action = AutomationAction.NOTIFY_OWNER,
                    requireApproval = false
                )
                val directRule = repo.automationRulesFlow.first { list -> list.any { it.name == "Direct Notification Rule" } }
                    .first { it.name == "Direct Notification Rule" }
                vm.executeAutomationNow(directRule)
                val notification = repo.notificationsFlow.first { it.isNotEmpty() }.first()
                vm.markNotificationRead(notification.id)
                repo.notificationsFlow.first { list -> list.any { it.id == notification.id && it.isRead } }

                vm.saveChannelConfig(CommunicationChannel.WHATSAPP, "+201001234567", true)
                vm.saveAndVerifyTelegramBot("12345:AAFakeToken", "99887766", "99887766,55443322")

                coordinator.observeOutboxForOwner(session.ownerId).first { outbox ->
                    val tables = outbox.map { it.entityTable }.toSet()
                    setOf(
                        "businesses",
                        "business_members",
                        "ai_agents",
                        "business_tasks",
                        "financial_records",
                        "automation_rules",
                        "automation_logs",
                        "approval_requests",
                        "notifications",
                        "channel_configs",
                        "authorized_telegram_chats"
                    ).all { it in tables } &&
                        outbox.any { it.entityTable == "channel_configs" && it.entityId == "channel_${session.ownerId}_WHATSAPP" } &&
                        outbox.count { it.entityTable == "authorized_telegram_chats" } >= 2
                }
            } finally {
                collectJob.cancel()
                vmStore.clear()
            }

            val flush = coordinator.flushOutbox(session.ownerId)
            assertEquals(SyncBackendStatus.SYNCED, flush.backendStatus)
            assertEquals(0, flush.failedCount)

            // Assert zero ownerId / owner_id leaks across every outbound payload
            pushedByTable.values.flatten().forEach { payload ->
                assertFalse("Unexpected ownerId leak in $payload", payload.has("ownerId"))
                assertFalse("Unexpected owner_id leak in $payload", payload.has("owner_id"))
            }

            // Exact column assertions matching 001_bizchefs_one_schema.sql
            val rulePayload = pushedByTable["automation_rules"]!!.first()
            assertTrue(rulePayload.has("trigger"))
            assertTrue(rulePayload.has("action"))
            assertTrue(rulePayload.has("updated_at"))
            assertFalse(rulePayload.has("trigger_type"))
            assertFalse(rulePayload.has("action_type"))

            val logPayload = pushedByTable["automation_logs"]!!.first()
            assertTrue(logPayload.has("outcome"))
            assertTrue(logPayload.has("attempt_count"))
            assertTrue(logPayload.has("succeeded"))
            assertTrue(logPayload.has("idempotency_key"))
            assertTrue(logPayload.has("timestamp"))
            assertFalse(logPayload.has("status"))
            assertFalse(logPayload.has("detail"))

            val notifPayload = pushedByTable["notifications"]!!.first()
            assertTrue(notifPayload.has("body"))
            assertTrue(notifPayload.has("is_read"))
            assertTrue(notifPayload.has("updated_at"))
            assertFalse(notifPayload.has("message"))

            val approvalPayload = pushedByTable["approval_requests"]!!.first()
            assertTrue(approvalPayload.has("agent_name"))
            assertTrue(approvalPayload.has("expires_at"))
            assertTrue(approvalPayload.has("resolved_by"))
            assertTrue(approvalPayload.has("execution_outcome"))
            assertTrue(approvalPayload.has("updated_at"))

            val channelPayload = pushedByTable["channel_configs"]!!.first { it.getString("channel_name") == "WHATSAPP" }
            assertEquals("channel_${session.ownerId}_WHATSAPP", channelPayload.getString("id"))
            assertTrue(channelPayload.has("configured_account"))
            assertTrue(channelPayload.has("connected"))
            assertTrue(channelPayload.has("updated_at"))
            assertFalse(channelPayload.has("channel"))
            assertFalse(channelPayload.has("status"))

            val telegramChats = pushedByTable["authorized_telegram_chats"]!!
            assertEquals(setOf("99887766", "55443322"), telegramChats.map { it.getString("chat_id") }.toSet())
            assertTrue(telegramChats.all { it.has("chat_label") && it.getBoolean("enabled") && it.has("created_at") })
        }
    }

    @Test
    fun `bidirectional pull paginates past 500 rows and hydrates all 11 tables with SQLite integrity check`() = runBlocking {
        val ui = UiPreferences(context, newDs("ui_pull"))
        val vault = VaultPreferences(context, ui, crypto, pbkdf2Iterations = 12_000, dataStore = newDs("vault_pull"))
        val repo = BizChefsRepository(db, vault, ui, AndroidCommunicationRegistry(context))
        val session = repo.initializeOwner("Tariq", "tariq@bizchefs.one", "4821").getOrThrow()

        val transport = object : SyncHttpTransport {
            override suspend fun pushOutboxRecord(
                supabaseUrl: String,
                anonKey: String,
                accessToken: String,
                table: String,
                insertOnly: Boolean,
                payloadJson: String
            ): SyncHttpResponse = SyncHttpResponse(201, "")

            override suspend fun fetchTableRowsPage(
                supabaseUrl: String,
                anonKey: String,
                accessToken: String,
                table: String,
                limit: Int,
                offset: Int
            ): SyncHttpResponse {
                if (offset > 0 && table != "business_tasks") return SyncHttpResponse(200, "[]")
                return when (table) {
                    "businesses" -> SyncHttpResponse(
                        200,
                        """[{"id":"biz_cloud_1","name":"Cloud Atelier","industry":"Design","currency":"USD","description":"Remote","active":true,"created_at":1000}]"""
                    )
                    "business_members" -> SyncHttpResponse(
                        200,
                        """[{"id":"mem_cloud_1","business_id":"biz_cloud_1","full_name":"Samira","email":"samira@cloud.example","role":"OPERATOR","can_approve_agent_actions":true,"added_at":1100}]"""
                    )
                    "ai_agents" -> SyncHttpResponse(
                        200,
                        """[{"id":"agt_cloud_1","business_id":"biz_cloud_1","name":"AtelierBot","role":"CUSTOMER_SUPPORT","responsibilities":"Ops","permissions_csv":"CREATE_TASKS,READ_TASKS","require_owner_approval":true,"status":"ACTIVE","last_active_at":null,"created_at":1200}]"""
                    )
                    "business_tasks" -> {
                        val arr = JSONArray()
                        when (offset) {
                            0 -> {
                                for (i in 0 until 500) {
                                    arr.put(
                                        JSONObject().apply {
                                            put("id", "tsk_page1_$i")
                                            put("business_id", "biz_cloud_1")
                                            put("assigned_agent_id", "agt_cloud_1")
                                            put("title", "Paginated Task $i")
                                            put("notes", "Page 1")
                                            put("status", "PENDING")
                                            put("priority", "MEDIUM")
                                            put("due_at", 50_000L + i)
                                            put("created_at", 2_000L + i)
                                        }
                                    )
                                }
                            }
                            500 -> {
                                for (i in 0 until 5) {
                                    arr.put(
                                        JSONObject().apply {
                                            put("id", "tsk_page2_$i")
                                            put("business_id", "biz_cloud_1")
                                            put("assigned_agent_id", "agt_cloud_1")
                                            put("title", "Paginated Task Page 2 $i")
                                            put("notes", "Page 2")
                                            put("status", "IN_PROGRESS")
                                            put("priority", "HIGH")
                                            put("due_at", 60_000L + i)
                                            put("created_at", 3_000L + i)
                                        }
                                    )
                                }
                            }
                        }
                        SyncHttpResponse(200, arr.toString())
                    }
                    "approval_requests" -> SyncHttpResponse(
                        200,
                        """[{"id":"apr_cloud_1","business_id":"biz_cloud_1","agent_id":"agt_cloud_1","agent_name":"AtelierBot","action_id":"act_cloud_1","action_type":"CREATE_TASK","summary":"Cloud Approval","payload_json":"{}","payload_hash":"hash_cloud_1","status":"PENDING","expires_at":9999999999999,"created_at":1400,"resolved_at":null,"resolved_by":null,"execution_outcome":null}]"""
                    )
                    "financial_records" -> SyncHttpResponse(
                        200,
                        """[{"id":"fin_cloud_1","business_id":"biz_cloud_1","entry_type":"REVENUE","title":"Cloud Retainer","amount_cents":80000,"currency":"USD","verified_source":"Cloud Sync","recorded_at":1500}]"""
                    )
                    "automation_rules" -> SyncHttpResponse(
                        200,
                        """[{"id":"rule_cloud_1","business_id":"biz_cloud_1","name":"Auto Digest","trigger":"DAILY_BRIEFING","condition_text":"Daily","action":"NOTIFY_OWNER","require_approval":false,"enabled":true,"max_retries":1,"last_run_at":null,"created_at":1600}]"""
                    )
                    "automation_logs" -> SyncHttpResponse(
                        200,
                        """[{"id":"alog_cloud_1","rule_id":"rule_cloud_1","business_id":"biz_cloud_1","rule_name":"Auto Digest","outcome":"EXECUTED","attempt_count":1,"succeeded":true,"message":"Done","idempotency_key":"idem_cloud_1","timestamp":1700}]"""
                    )
                    "channel_configs" -> SyncHttpResponse(
                        200,
                        """[{"id":"channel_remote_WHATSAPP","channel_name":"WHATSAPP","configured_account":"+201009998877","connected":true,"updated_at":1800}]"""
                    )
                    "notifications" -> SyncHttpResponse(
                        200,
                        """[{"id":"ntf_cloud_1","business_id":"biz_cloud_1","title":"Cloud Ready","body":"Synced across all tables","severity":"INFO","is_read":false,"created_at":1900}]"""
                    )
                    "audit_events" -> SyncHttpResponse(
                        200,
                        """[{"id":"aud_cloud_1","actor_id":"owner_remote","actor_role":"OWNER","business_id":"biz_cloud_1","action":"CLOUD_EVENT","outcome":"SUCCESS","details":"Remote audit","timestamp":2000}]"""
                    )
                    else -> SyncHttpResponse(200, "[]")
                }
            }
        }

        val coordinator = CloudSyncCoordinator(
            context = context,
            cryptoBox = crypto,
            transport = transport,
            dataStore = newDs("sync_pull")
        )
        check(
            coordinator.saveSyncConfig(
                supabaseUrl = "https://osqzskfotjwxcqhvegkf.supabase.co",
                supabaseAnonKey = "anon_pub_key",
                userAccessToken = "jwt_valid_token",
                enabled = true
            ).getOrThrow().isConfigured
        )

        val pull = coordinator.pullRemoteChanges(db, session.ownerId)
        assertEquals(SyncBackendStatus.SYNCED, pull.backendStatus)
        assertEquals(0, pull.failedTablesCount)
        assertTrue(pull.pulledInsertedCount >= 515)

        assertEquals(505, repo.tasksFlow.first().count { it.id.startsWith("tsk_page") })
        assertTrue(repo.businessesFlow.first().any { it.id == "biz_cloud_1" })
        assertTrue(repo.agentsFlow.first().any { it.id == "agt_cloud_1" })
        assertTrue(repo.approvalsFlow.first().any { it.id == "apr_cloud_1" })
        assertTrue(repo.financialRecordsFlow.first().any { it.id == "fin_cloud_1" })
        assertTrue(repo.automationRulesFlow.first().any { it.id == "rule_cloud_1" })
        assertTrue(repo.automationLogsFlow.first().any { it.id == "alog_cloud_1" })
        assertTrue(repo.notificationsFlow.first().any { it.id == "ntf_cloud_1" })
        assertTrue(repo.auditEventsFlow.first().any { it.id == "aud_cloud_1" })
        val whatsappCfg = db.channelConfigDao().observeConfigsForOwner(session.ownerId).first()
            .first { it.channelName == "WHATSAPP" }
        assertEquals("+201009998877", whatsappCfg.configuredAccount)
        assertTrue(whatsappCfg.connected)
        assertEquals("channel_${session.ownerId}_WHATSAPP", whatsappCfg.id)
    }

    @Test
    fun `pagination accepts exactly 10000 rows and rejects 10001 without applying a partial snapshot`() = runBlocking {
        val ui = UiPreferences(context, newDs("ui_page_boundary"))
        val vault = VaultPreferences(context, ui, crypto, pbkdf2Iterations = 12_000, dataStore = newDs("vault_page_boundary"))
        val repo = BizChefsRepository(db, vault, ui, AndroidCommunicationRegistry(context))
        val session = repo.initializeOwner("Boundary Owner", "boundary@bizchefs.one", "4821").getOrThrow()

        var remoteBusinessCount = 10_000
        val probeOffsets = mutableListOf<Int>()
        val transport = object : SyncHttpTransport {
            override suspend fun pushOutboxRecord(
                supabaseUrl: String,
                anonKey: String,
                accessToken: String,
                table: String,
                insertOnly: Boolean,
                payloadJson: String
            ): SyncHttpResponse = SyncHttpResponse(201, "")

            override suspend fun fetchTableRowsPage(
                supabaseUrl: String,
                anonKey: String,
                accessToken: String,
                table: String,
                limit: Int,
                offset: Int
            ): SyncHttpResponse {
                if (table != "businesses") return SyncHttpResponse(200, "[]")
                if (limit == 1) {
                    probeOffsets += offset
                    return if (remoteBusinessCount > offset) {
                        SyncHttpResponse(
                            200,
                            """[{"id":"biz_overflow_10000","name":"Overflow","industry":"General","currency":"EGP","description":"","active":true,"created_at":999999}]"""
                        )
                    } else {
                        SyncHttpResponse(200, "[]")
                    }
                }

                val rows = JSONArray()
                val endExclusive = minOf(offset + limit, remoteBusinessCount)
                for (index in offset until endExclusive) {
                    rows.put(
                        JSONObject().apply {
                            put("id", "biz_boundary_$index")
                            put("name", "Boundary Business $index")
                            put("industry", "General")
                            put("currency", "EGP")
                            put("description", "")
                            put("active", true)
                            put("created_at", 1_000L + index)
                        }
                    )
                }
                return SyncHttpResponse(200, rows.toString())
            }
        }

        val coordinator = CloudSyncCoordinator(
            context = context,
            cryptoBox = crypto,
            transport = transport,
            dataStore = newDs("sync_page_boundary")
        )
        assertTrue(
            coordinator.saveSyncConfig(
                supabaseUrl = "https://osqzskfotjwxcqhvegkf.supabase.co",
                supabaseAnonKey = "anon_pub_key",
                userAccessToken = "jwt_valid_token",
                enabled = true
            ).getOrThrow().isConfigured
        )

        val exactLimit = coordinator.pullRemoteChanges(db, session.ownerId)
        assertEquals(SyncBackendStatus.SYNCED, exactLimit.backendStatus)
        assertEquals(0, exactLimit.failedTablesCount)
        assertEquals(10_000, repo.businessesFlow.first().size)
        assertEquals(listOf(10_000), probeOffsets)

        remoteBusinessCount = 10_001
        val overflow = coordinator.pullRemoteChanges(db, session.ownerId)
        assertEquals(SyncBackendStatus.ERROR_RETRYABLE, overflow.backendStatus)
        assertEquals(1, overflow.failedTablesCount)
        assertEquals(10_000, repo.businessesFlow.first().size)
        assertFalse(repo.businessesFlow.first().any { it.id == "biz_overflow_10000" })
        assertEquals(listOf(10_000, 10_000), probeOffsets)
    }

    @Test
    fun `SyncScheduler schedules connected periodic sync and cancels on sign-out`() {
        val config = Configuration.Builder()
            .setMinimumLoggingLevel(Log.DEBUG)
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, config)
        val wm = WorkManager.getInstance(context)

        SyncScheduler.schedulePeriodic(context, ownerId = "owner_1", repeatIntervalHours = 6L)
        val scheduled = wm.getWorkInfosForUniqueWork(SyncScheduler.UNIQUE_PERIODIC_SYNC_WORK).get()
        assertEquals(1, scheduled.size)
        val workInfo = scheduled.first()
        assertEquals(WorkInfo.State.ENQUEUED, workInfo.state)
        assertEquals(NetworkType.CONNECTED, workInfo.constraints.requiredNetworkType)

        SyncScheduler.cancelPeriodic(context)
        val afterCancel = wm.getWorkInfosForUniqueWork(SyncScheduler.UNIQUE_PERIODIC_SYNC_WORK).get()
        assertTrue(afterCancel.isEmpty() || afterCancel.all { it.state == WorkInfo.State.CANCELLED })
    }

    @Test
    fun `stale Firebase copy removed from PlaceholderAiRepository and localized strings`() = runBlocking {
        val ui = UiPreferences(context, newDs("ui_copy"))
        val vault = VaultPreferences(context, ui, crypto, pbkdf2Iterations = 12_000, dataStore = newDs("vault_copy"))
        val repo = BizChefsRepository(db, vault, ui, AndroidCommunicationRegistry(context))
        val session = repo.initializeOwner("Tariq", "tariq@bizchefs.one", "4821").getOrThrow()
        val placeholderAi = PlaceholderAiRepository(repo)

        assertFalse(placeholderAi.providerLabel.contains("Firebase", ignoreCase = true))
        val briefing = placeholderAi.processDirective(
            AiRequestContext(
                prompt = "Portfolio status?",
                agent = AiAgent(
                    id = "agt_1",
                    ownerId = session.ownerId,
                    businessId = null,
                    name = "Personal",
                    role = AgentRole.PERSONAL_ASSISTANT,
                    responsibilities = "All",
                    permissions = setOf(AgentPermission.READ_TASKS),
                    requireOwnerApproval = false,
                    status = AgentStatus.ACTIVE,
                    lastActiveAt = null,
                    createdAt = 1_000L
                ),
                activeBusiness = null,
                allBusinesses = emptyList(),
                openTaskCount = 0,
                pendingApprovalCount = 0,
                language = AppLanguage.ENGLISH
            )
        )
        assertFalse(briefing.text.contains("Firebase", ignoreCase = true))
        assertTrue(briefing.text.contains("Supabase Edge AI"))

        listOf(
            R.string.auth_subtitle,
            R.string.auth_cloud_notice,
            R.string.assistant_firebase_notice,
            R.string.support_architecture_body
        ).forEach { resId ->
            assertFalse("String $resId still contains Firebase", context.getString(resId).contains("Firebase", ignoreCase = true))
        }
    }
}

