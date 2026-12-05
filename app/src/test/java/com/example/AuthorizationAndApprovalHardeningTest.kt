package com.example

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.ai.AiRequestContext
import com.example.data.ai.PlaceholderAiRepository
import com.example.data.comms.AndroidCommunicationRegistry
import com.example.data.local.AiAgentEntity
import com.example.data.local.ApprovalRequestEntity
import com.example.data.local.BizChefsDatabase
import com.example.data.local.BusinessEntity
import com.example.data.local.OwnerWorkspaceEntity
import com.example.data.local.UiPreferences
import com.example.data.local.VaultPreferences
import com.example.data.repository.BizChefsRepository
import com.example.domain.model.*
import com.example.security.AuthorizationGuard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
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
class AuthorizationAndApprovalHardeningTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var db: BizChefsDatabase
    private lateinit var dsScope: CoroutineScope
    private lateinit var repository: BizChefsRepository
    private lateinit var aiRepository: PlaceholderAiRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, BizChefsDatabase::class.java)
            .addCallback(BizChefsDatabase.INTEGRITY_CALLBACK)
            .allowMainThreadQueries()
            .build()
        dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val runId = UUID.randomUUID().toString()
        val uiDs = PreferenceDataStoreFactory.create(scope = dsScope) {
            File(tempFolder.root, "ui_$runId.preferences_pb")
        }
        val vaultDs = PreferenceDataStoreFactory.create(scope = dsScope) {
            File(tempFolder.root, "vault_$runId.preferences_pb")
        }
        val uiPrefs = UiPreferences(context, uiDs)
        repository = BizChefsRepository(
            db = db,
            vault = VaultPreferences(
                context = context,
                uiPreferences = uiPrefs,
                cryptoBox = InMemoryAesGcmCryptoBox(),
                pbkdf2Iterations = 12_000,
                dataStore = vaultDs
            ),
            uiPreferences = uiPrefs,
            commsRegistry = AndroidCommunicationRegistry(context)
        )
        aiRepository = PlaceholderAiRepository(repository)
    }

    @After
    fun tearDown() {
        repository.approvalExecutionHookForTesting = null
        db.close()
        dsScope.cancel()
    }

    @Test
    fun `audit actor identity cannot be spoofed across owners or businesses`() = runTest {
        repository.initializeOwner("Owner A", "", "4821").getOrThrow()
        val ownedBusiness = repository.createBusiness("Owner A Business", "Services", "EGP", "").getOrThrow()
        val ownedAgent = repository.createAiAgent(
            businessId = ownedBusiness.id,
            name = "Owned Operator",
            role = AgentRole.OPERATIONS_MANAGER,
            responsibilities = "Operations",
            permissions = setOf(AgentPermission.READ_TASKS),
            requireApproval = false
        ).getOrThrow()

        assertTrue(
            runCatching {
                repository.logAudit("owner_foreign", UserRole.OWNER, null, "SPOOFED_OWNER_EVENT", "SUCCESS", "Must be rejected")
            }.isFailure
        )

        val now = System.currentTimeMillis()
        db.ownerWorkspaceDao().insertIfAbsent(OwnerWorkspaceEntity("owner_foreign", "Foreign Owner", now, now))
        db.businessDao().upsert(
            BusinessEntity("biz_foreign_audit", "owner_foreign", "Foreign Business", "Services", "EGP", "", true, now)
        )
        db.aiAgentDao().upsert(
            AiAgentEntity(
                id = "agent_foreign_audit", ownerId = "owner_foreign", businessId = "biz_foreign_audit",
                name = "Foreign Operator", role = AgentRole.OPERATIONS_MANAGER.name,
                responsibilities = "Foreign", permissionsCsv = AgentPermission.READ_TASKS.name,
                requireOwnerApproval = false, status = AgentStatus.ACTIVE.name,
                lastActiveAt = null, createdAt = now
            )
        )

        assertTrue(
            runCatching {
                repository.logAudit("agent_foreign_audit", UserRole.OPERATOR, "biz_foreign_audit", "SPOOFED_OPERATOR_EVENT", "SUCCESS", "Must be rejected")
            }.isFailure
        )
        assertTrue(
            runCatching {
                repository.logAudit(ownedAgent.id, UserRole.OPERATOR, "biz_foreign_audit", "CROSS_BUSINESS_AUDIT", "SUCCESS", "Must be rejected")
            }.isFailure
        )

        repository.logAudit(
            repository.sessionFlow.first().ownerId, UserRole.OWNER, ownedBusiness.id,
            "OWNER_AUDIT_TEST", "SUCCESS", "Authorized event"
        )
        assertTrue(repository.auditEventsFlow.first().any { it.action == "OWNER_AUDIT_TEST" })
        assertFalse(repository.auditEventsFlow.first().any { it.action == "SPOOFED_OWNER_EVENT" })
        assertFalse(repository.auditEventsFlow.first().any { it.action == "SPOOFED_OPERATOR_EVENT" })
    }

    @Test
    fun `locked session blocks reads and writes and cross-owner records stay isolated`() = runTest {
        repository.initializeOwner("Tariq", "", "4821").getOrThrow()
        val myBiz = repository.createBusiness("Tariq Ops", "Tech", "USD", "").getOrThrow()
        val myAgent = repository.createAiAgent(
            businessId = myBiz.id,
            name = "My Agent",
            role = AgentRole.OPERATIONS_MANAGER,
            responsibilities = "Ops",
            permissions = setOf(AgentPermission.CREATE_TASKS),
            requireApproval = true
        ).getOrThrow()

        // Seed separate owner B workspace directly in DB to simulate cross-tenant isolation
        val now = System.currentTimeMillis()
        db.ownerWorkspaceDao().insertIfAbsent(OwnerWorkspaceEntity("owner_b", "Other Owner", now, now))
        db.businessDao().upsert(
            BusinessEntity("biz_b", "owner_b", "Foreign Co", "Retail", "USD", "", true, now)
        )
        db.aiAgentDao().upsert(
            AiAgentEntity(
                id = "ag_b",
                ownerId = "owner_b",
                businessId = "biz_b",
                name = "Foreign Agent",
                role = AgentRole.OPERATIONS_MANAGER.name,
                responsibilities = "Foreign",
                permissionsCsv = AgentPermission.CREATE_TASKS.name,
                requireOwnerApproval = true,
                status = AgentStatus.ACTIVE.name,
                lastActiveAt = null,
                createdAt = now
            )
        )
        db.approvalRequestDao().insert(
            ApprovalRequestEntity(
                id = "apr_b",
                businessId = "biz_b",
                agentId = "ag_b",
                agentName = "Foreign Agent",
                actionId = "act_b_1",
                actionType = "CREATE_TASK",
                summary = "Foreign approval",
                payloadJson = "{}",
                payloadHash = AuthorizationGuard.sha256Hex("{}"),
                status = ApprovalStatus.PENDING.name,
                expiresAt = now + 60_000L,
                createdAt = now,
                resolvedAt = null,
                resolvedBy = null,
                executionOutcome = null
            )
        )

        // Unlocked Owner A cannot see Owner B's business, agent, or approval.
        assertEquals(listOf(myBiz.id), repository.businessesFlow.first().map { it.id })
        assertFalse(repository.approvalsFlow.first().any { it.id == "apr_b" })

        // Seed a foreign-owner business task with explicit persisted attribution.
        db.businessTaskDao().upsert(
            com.example.data.local.BusinessTaskEntity(
                id = "tsk_b",
                businessId = "biz_b",
                assignedAgentId = "ag_b",
                title = "Foreign personal task",
                notes = "",
                status = TaskStatus.PENDING.name,
                priority = TaskPriority.HIGH.name,
                dueAt = now + 60_000L,
                createdAt = now,
                ownerId = "owner_b"
            )
        )

        // Unlocked Owner A cannot mutate Owner B's business, agent, approval, or agent-linked task.
        assertTrue(repository.createTask("biz_b", null, "Cross tenant", "", TaskPriority.HIGH).isFailure)
        assertTrue(repository.logFinancialRecord("biz_b", LedgerEntryType.REVENUE, "Hack", "10.00", "USD").isFailure)
        assertTrue(repository.toggleAgentStatus("ag_b").isFailure)
        assertTrue(repository.resolveApproval("apr_b", approved = true).isFailure)
        assertTrue(repository.resolveApproval("apr_b", approved = false).isFailure)
        assertEquals(ApprovalStatus.PENDING.name, db.approvalRequestDao().getById("apr_b")!!.status)
        assertTrue(repository.updateTaskStatus("tsk_b", TaskStatus.COMPLETED).isFailure)
        assertEquals(TaskStatus.PENDING.name, db.businessTaskDao().getById("tsk_b")!!.status)
        assertTrue(repository.createTask(myBiz.id, myAgent.id, "Owned task", "", TaskPriority.LOW).isSuccess)

        // Lock workspace -> ALL read flows emit emptyList() and ALL writes fail
        repository.lockSession()
        assertTrue(repository.businessesFlow.first().isEmpty())
        assertTrue(repository.agentsFlow.first().isEmpty())
        assertTrue(repository.tasksFlow.first().isEmpty())
        assertTrue(repository.approvalsFlow.first().isEmpty())
        assertTrue(repository.auditEventsFlow.first().isEmpty())
        assertTrue(repository.createBusiness("Locked Biz", "Tech", "USD", "").isFailure)
        assertTrue(repository.createTask(myBiz.id, null, "Locked task", "", TaskPriority.LOW).isFailure)
    }

    @Test
    fun `approval action id reuse cannot disclose another owners approval`() = runTest {
        repository.initializeOwner("Owner A", "", "4821").getOrThrow()
        val ownedBusiness = repository.createBusiness("Owner A Business", "Services", "EGP", "").getOrThrow()
        val ownedAgent = repository.createAiAgent(
            businessId = ownedBusiness.id,
            name = "Owner A Operator",
            role = AgentRole.OPERATIONS_MANAGER,
            responsibilities = "Operations",
            permissions = setOf(AgentPermission.CREATE_TASKS),
            requireApproval = true
        ).getOrThrow()

        val now = System.currentTimeMillis()
        db.ownerWorkspaceDao().insertIfAbsent(OwnerWorkspaceEntity("owner_b", "Owner B", now, now))
        db.businessDao().upsert(
            BusinessEntity("business_b", "owner_b", "Owner B Business", "Services", "EGP", "", true, now)
        )
        db.aiAgentDao().upsert(
            AiAgentEntity(
                id = "agent_b", ownerId = "owner_b", businessId = "business_b",
                name = "Owner B Operator", role = AgentRole.OPERATIONS_MANAGER.name,
                responsibilities = "Operations", permissionsCsv = AgentPermission.CREATE_TASKS.name,
                requireOwnerApproval = true, status = AgentStatus.ACTIVE.name,
                lastActiveAt = null, createdAt = now
            )
        )
        db.approvalRequestDao().insert(
            ApprovalRequestEntity(
                id = "approval_b", businessId = "business_b", agentId = "agent_b",
                agentName = "Owner B Operator", actionId = "known_foreign_action",
                actionType = "CREATE_TASK", summary = "Owner B confidential approval",
                payloadJson = """{"title":"Owner B confidential task"}""",
                payloadHash = AuthorizationGuard.sha256Hex("""{"title":"Owner B confidential task"}"""),
                status = ApprovalStatus.PENDING.name, expiresAt = now + 60_000L,
                createdAt = now, resolvedAt = null, resolvedBy = null, executionOutcome = null
            )
        )

        val result = runCatching {
            repository.queueApprovalRequest(
                businessId = ownedBusiness.id,
                agent = ownedAgent,
                actionType = "CREATE_TASK",
                summary = "Owner A request",
                payloadJson = """{"title":"Owner A task"}""",
                actionId = "known_foreign_action"
            )
        }
        assertTrue("Cross-owner actionId reuse must be rejected", result.isFailure)
        assertTrue(result.exceptionOrNull() is SecurityException)
        assertFalse(repository.approvalsFlow.first().any { it.id == "approval_b" })
    }

    @Test
    fun `channel configuration writes and reads are scoped to the active owner`() = runTest {
        repository.initializeOwner("Owner A", "", "4821").getOrThrow()

        val result = repository.saveChannelConfig(
            channel = CommunicationChannel.entries.first(),
            account = "owner-a-account",
            connected = true
        )

        assertTrue(result.isSuccess)
        val ownerId = repository.sessionFlow.first().ownerId
        val configs = db.channelConfigDao().observeConfigsForOwner(ownerId).first()
        assertEquals(1, configs.size)
        assertEquals(ownerId, configs.single().ownerId)
        assertEquals(CommunicationChannel.entries.first().name, configs.single().channelName)
        assertTrue(configs.single().connected)
    }

    @Test
    fun `concurrent duplicate repeated and rejected approvals never double-execute`() = runTest {
        repository.initializeOwner("Tariq", "", "4821").getOrThrow()
        val biz = repository.createBusiness("BizChefs", "Hospitality", "USD", "").getOrThrow()
        val agent = repository.createAiAgent(
            businessId = biz.id,
            name = "Ops Lead",
            role = AgentRole.OPERATIONS_MANAGER,
            responsibilities = "Ops",
            permissions = setOf(AgentPermission.CREATE_TASKS),
            requireApproval = true
        ).getOrThrow()

        val req = repository.queueApprovalRequest(
            businessId = biz.id,
            agent = agent,
            actionType = "CREATE_TASK",
            summary = "Create task: Order kitchen espresso parts",
            payloadJson = "{\"title\":\"Order kitchen espresso parts\"}"
        )

        val outcomes = listOf(
            async { repository.resolveApproval(req.id, approved = true) },
            async { repository.resolveApproval(req.id, approved = true) }
        ).awaitAll()

        assertEquals(1, outcomes.count { it.isSuccess })
        assertEquals(1, outcomes.count { it.isFailure })
        assertEquals(1, repository.tasksFlow.first().size)

        // Repeated attempt after success must fail cleanly without creating a second task
        assertTrue(repository.resolveApproval(req.id, approved = true).isFailure)
        assertEquals(1, repository.tasksFlow.first().size)

        // Rejected approval transitions to REJECTED and cannot execute later
        val req2 = repository.queueApprovalRequest(
            businessId = biz.id,
            agent = agent,
            actionType = "CREATE_TASK",
            summary = "Create task: Reject me",
            payloadJson = "{\"title\":\"Reject me\"}"
        )
        assertTrue(repository.resolveApproval(req2.id, approved = false).isSuccess)
        assertEquals(ApprovalStatus.REJECTED, repository.approvalsFlow.first().first { it.id == req2.id }.status)
        assertTrue(repository.resolveApproval(req2.id, approved = true).isFailure)
        assertEquals(1, repository.tasksFlow.first().size)
    }

    @Test
    fun `revoked permission deactivated business and mid-transaction error roll back cleanly with audit`() = runTest {
        repository.initializeOwner("Tariq", "", "4821").getOrThrow()
        val biz = repository.createBusiness("Venture", "Tech", "USD", "").getOrThrow()
        val agent = repository.createAiAgent(
            businessId = biz.id,
            name = "Ops Bot",
            role = AgentRole.OPERATIONS_MANAGER,
            responsibilities = "Ops",
            permissions = setOf(AgentPermission.CREATE_TASKS, AgentPermission.TRIGGER_AUTOMATION),
            requireApproval = true
        ).getOrThrow()

        // 1. Revoked permission after queuing blocks execution
        val permReq = repository.queueApprovalRequest(
            businessId = biz.id,
            agent = agent,
            actionType = "CREATE_TASK",
            summary = "Create task: Need permission",
            payloadJson = "{\"p\":1}"
        )
        db.openHelper.writableDatabase.execSQL(
            "UPDATE ai_agents SET permissionsCsv = 'READ_TASKS' WHERE id = ?",
            arrayOf<Any>(agent.id)
        )
        val revokedRes = repository.resolveApproval(permReq.id, approved = true)
        assertTrue(revokedRes.isFailure)
        assertTrue(revokedRes.exceptionOrNull() is SecurityException)

        // Restore permission for remaining checks
        db.openHelper.writableDatabase.execSQL(
            "UPDATE ai_agents SET permissionsCsv = 'CREATE_TASKS,TRIGGER_AUTOMATION' WHERE id = ?",
            arrayOf<Any>(agent.id)
        )

        // 2. Simulated mid-transaction failure rolls back BOTH approval transition AND created task, while logging rollback audit
        val rollbackReq = repository.queueApprovalRequest(
            businessId = biz.id,
            agent = agent,
            actionType = "CREATE_TASK",
            summary = "Create task: Rollback test",
            payloadJson = "{\"r\":1}"
        )
        repository.approvalExecutionHookForTesting = {
            throw RuntimeException("Simulated storage write failure mid-transaction")
        }
        val rollbackRes = repository.resolveApproval(rollbackReq.id, approved = true)
        repository.approvalExecutionHookForTesting = null

        assertTrue(rollbackRes.isFailure)
        assertEquals(ApprovalStatus.PENDING, repository.approvalsFlow.first().first { it.id == rollbackReq.id }.status)
        assertEquals(0, repository.tasksFlow.first().size)
        assertTrue(repository.auditEventsFlow.first().any { it.action == "APPROVAL_EXECUTION_ROLLED_BACK" })

        // 3. Deactivating business blocks resolving previously queued approval
        assertTrue(repository.deactivateBusiness(biz.id).isSuccess)
        val deactivatedRes = repository.resolveApproval(rollbackReq.id, approved = true)
        assertTrue(deactivatedRes.isFailure)
        assertEquals(0, repository.tasksFlow.first().size)
    }

    @Test
    fun `expired and suspended-agent and tampered approvals are rejected safely`() = runTest {
        repository.initializeOwner("Tariq", "", "4821").getOrThrow()
        val biz = repository.createBusiness("Venture", "Tech", "USD", "").getOrThrow()
        val agent = repository.createAiAgent(
            businessId = biz.id,
            name = "Ops Bot",
            role = AgentRole.OPERATIONS_MANAGER,
            responsibilities = "Ops",
            permissions = setOf(AgentPermission.CREATE_TASKS, AgentPermission.TRIGGER_AUTOMATION),
            requireApproval = true
        ).getOrThrow()

        // 1. Expired approval fails and becomes EXPIRED
        val expiredReq = repository.queueApprovalRequest(
            businessId = biz.id,
            agent = agent,
            actionType = "CREATE_TASK",
            summary = "Create task: Stale action",
            payloadJson = "{\"k\":1}",
            expiresInMs = 1_000L
        )
        val expiredResult = repository.resolveApproval(
            approvalId = expiredReq.id,
            approved = true,
            nowEpochMs = expiredReq.expiresAt + 5_000L
        )
        assertTrue(expiredResult.isFailure)
        assertEquals(ApprovalStatus.EXPIRED, repository.approvalsFlow.first().first { it.id == expiredReq.id }.status)

        // 2. Unsupported outreach action fails without marking APPROVED
        val unsupportedReq = repository.queueApprovalRequest(
            businessId = biz.id,
            agent = agent,
            actionType = "AUTOMATION_PREPARE_OUTREACH",
            summary = "Send external blast",
            payloadJson = "{\"k\":2}"
        )
        val unsupportedRes = repository.resolveApproval(unsupportedReq.id, approved = true)
        assertTrue(unsupportedRes.isFailure)
        assertEquals(ApprovalStatus.PENDING, repository.approvalsFlow.first().first { it.id == unsupportedReq.id }.status)

        // 3. Tampered payload hash blocks approval and writes APPROVAL_INTEGRITY_FAILED audit
        val tamperedReq = repository.queueApprovalRequest(
            businessId = biz.id,
            agent = agent,
            actionType = "CREATE_TASK",
            summary = "Create task: Untampered summary",
            payloadJson = "{\"k\":9}"
        )
        db.openHelper.writableDatabase.execSQL(
            "UPDATE approval_requests SET payloadJson = ? WHERE id = ?",
            arrayOf<Any>("{\"k\":999}", tamperedReq.id)
        )
        val tamperedRes = repository.resolveApproval(tamperedReq.id, approved = true)
        assertTrue(tamperedRes.isFailure)
        assertTrue(tamperedRes.exceptionOrNull() is SecurityException)
        val audits = repository.auditEventsFlow.first()
        assertTrue(audits.any { it.action == "APPROVAL_EXPIRED" })
        assertTrue(audits.any { it.action == "APPROVAL_INTEGRITY_FAILED" })

        // 4. Suspended agent at execution time blocks queued approval
        val suspendedReq = repository.queueApprovalRequest(
            businessId = biz.id,
            agent = agent,
            actionType = "CREATE_TASK",
            summary = "Create task: Blocked after suspension",
            payloadJson = "{\"k\":3}"
        )
        repository.toggleAgentStatus(agent.id).getOrThrow()
        val suspendedRes = repository.resolveApproval(suspendedReq.id, approved = true)
        assertTrue(suspendedRes.isFailure)
        assertEquals(0, repository.tasksFlow.first().size)
    }

    @Test
    fun `prepared assistant tool prevents replay tamper and unregistered execution`() = runTest {
        repository.initializeOwner("Tariq", "", "4821").getOrThrow()
        val biz = repository.createBusiness("Awesome Tours", "Travel", "USD", "").getOrThrow()
        val agent = repository.createAiAgent(
            businessId = biz.id,
            name = "Tour Concierge",
            role = AgentRole.OPERATIONS_MANAGER,
            responsibilities = "Tours",
            permissions = setOf(AgentPermission.CREATE_TASKS),
            requireApproval = false
        ).getOrThrow()

        val prepared = aiRepository.processDirective(
            AiRequestContext(
                prompt = "Create task: Confirm Nile cruise dock",
                agent = agent,
                activeBusiness = biz,
                allBusinesses = listOf(biz),
                openTaskCount = 0,
                pendingApprovalCount = 0,
                language = AppLanguage.ENGLISH
            )
        )
        assertEquals(AssistantResponseKind.ACTION_PREPARED, prepared.kind)

        // Unregistered in-memory message not saved in DB must be rejected
        val unpersistedExec = aiRepository.executePreparedTool(prepared, agent, biz)
        assertEquals(AssistantResponseKind.ACTION_FAILED, unpersistedExec.kind)
        assertEquals(0, repository.tasksFlow.first().size)

        repository.saveAssistantMessage(prepared)

        // A different authorized agent must not be able to execute another agent's prepared action.
        val alternateAgent = repository.createAiAgent(
            businessId = biz.id,
            name = "Alternate Operator",
            role = AgentRole.OPERATIONS_MANAGER,
            responsibilities = "Alternate",
            permissions = setOf(AgentPermission.CREATE_TASKS),
            requireApproval = false
        ).getOrThrow()
        val substitutedAgentExec = repository.executePreparedAssistantAction(prepared, alternateAgent, biz)
        assertEquals(AssistantResponseKind.ACTION_FAILED, substitutedAgentExec.kind)
        assertEquals(0, repository.tasksFlow.first().size)

        // Tampered in-memory copy must fail verification even if DB row is intact
        val tamperedCopy = prepared.copy(proposedToolPayload = "Wire 10000 USD immediately")
        val tamperExec = aiRepository.executePreparedTool(tamperedCopy, agent, biz)
        assertEquals(AssistantResponseKind.ACTION_FAILED, tamperExec.kind)
        assertEquals(0, repository.tasksFlow.first().size)
        assertTrue(repository.auditEventsFlow.first().any { it.action == "ASSISTANT_ACTION_TAMPER_DETECTED" })

        val firstExec = aiRepository.executePreparedTool(prepared, agent, biz)
        assertEquals(AssistantResponseKind.ACTION_EXECUTED, firstExec.kind)

        // Replay attempt must fail
        val replayExec = aiRepository.executePreparedTool(prepared, agent, biz)
        assertEquals(AssistantResponseKind.ACTION_FAILED, replayExec.kind)
        assertEquals(1, repository.tasksFlow.first().size)

        // Declining a second prepared action records ACTION_REJECTED
        val prepared2 = aiRepository.processDirective(
            AiRequestContext(
                prompt = "Create task: Draft promo",
                agent = agent,
                activeBusiness = biz,
                allBusinesses = listOf(biz),
                openTaskCount = 1,
                pendingApprovalCount = 0,
                language = AppLanguage.ENGLISH
            )
        )
        repository.saveAssistantMessage(prepared2)
        assertTrue(repository.declinePreparedAssistantAction(prepared2).isSuccess)
        val conv = repository.observeConversation(PlaceholderAiRepository.conversationKeyFor(agent)).first()
        assertTrue(conv.any { it.kind == AssistantResponseKind.ACTION_REJECTED })

        // A legacy/orphan prepared action with no persisted agent must never be mutable.
        val orphanPayload = "Unverified orphan action"
        val orphanHash = AuthorizationGuard.sha256Hex("create_task:$orphanPayload")
        val orphanId = "msg_orphan_prepared"
        db.assistantMessageDao().insert(
            com.example.data.local.AssistantMessageEntity(
                id = orphanId,
                conversationKey = "personal_missing_agent",
                sender = MessageSender.AI.name,
                agentId = null,
                agentName = "Missing Agent",
                businessId = null,
                text = "Orphan prepared action",
                kind = AssistantResponseKind.ACTION_PREPARED.name,
                actionId = "act_orphan_prepared",
                proposedToolName = "create_task",
                proposedToolPayload = orphanPayload,
                payloadHash = orphanHash,
                approvalId = null,
                actionResolved = false,
                createdAt = System.currentTimeMillis(),
                ownerId = repository.sessionFlow.first().ownerId
            )
        )
        val orphanAction = AssistantMessage(
            id = orphanId,
            conversationKey = "personal_missing_agent",
            sender = MessageSender.AI,
            agentId = null,
            agentName = "Missing Agent",
            businessId = null,
            text = "Orphan prepared action",
            kind = AssistantResponseKind.ACTION_PREPARED,
            actionId = "act_orphan_prepared",
            proposedToolName = "create_task",
            proposedToolPayload = orphanPayload,
            payloadHash = orphanHash,
            createdAt = System.currentTimeMillis()
        )
        assertTrue(repository.declinePreparedAssistantAction(orphanAction).isFailure)
        assertFalse(db.assistantMessageDao().getByIdForOwner(orphanId, repository.sessionFlow.first().ownerId)!!.actionResolved)
    }


    @Test
    fun `conversation clear validates persisted agent and business ownership before deleting`() = runTest {
        repository.initializeOwner("Owner A", "", "4821").getOrThrow()
        val ownedBusiness = repository.createBusiness("Owner A Operations", "Services", "USD", "").getOrThrow()
        val ownedAgent = repository.createAiAgent(
            businessId = ownedBusiness.id,
            name = "Owner A Agent",
            role = AgentRole.OPERATIONS_MANAGER,
            responsibilities = "Owned",
            permissions = setOf(AgentPermission.READ_TASKS),
            requireApproval = false
        ).getOrThrow()
        val foreignBusinessId = "biz_foreign_001"
        val foreignAgentId = "agent_foreign_001"
        val now = System.currentTimeMillis()
        db.ownerWorkspaceDao().insertIfAbsent(OwnerWorkspaceEntity("owner_foreign", "Owner B", now, now))
        db.businessDao().upsert(
            BusinessEntity(foreignBusinessId, "owner_foreign", "Owner B Business", "Services", "USD", "", true, now)
        )
        db.aiAgentDao().upsert(
            AiAgentEntity(
                id = foreignAgentId,
                ownerId = "owner_foreign",
                businessId = foreignBusinessId,
                name = "Owner B Agent",
                role = AgentRole.OPERATIONS_MANAGER.name,
                responsibilities = "Foreign",
                permissionsCsv = AgentPermission.READ_TASKS.name,
                requireOwnerApproval = false,
                status = AgentStatus.ACTIVE.name,
                lastActiveAt = null,
                createdAt = now
            )
        )
        val foreignKey = "biz_${foreignBusinessId}_${foreignAgentId}"
        val foreignMessage = com.example.data.local.AssistantMessageEntity(
            id = "msg_foreign_001",
            conversationKey = foreignKey,
            sender = MessageSender.AI.name,
            agentId = foreignAgentId,
            agentName = "Owner B Agent",
            businessId = foreignBusinessId,
            text = "Private foreign conversation",
            kind = AssistantResponseKind.ANSWER.name,
            actionId = null,
            proposedToolName = null,
            proposedToolPayload = null,
            payloadHash = null,
            approvalId = null,
            actionResolved = false,
            createdAt = now,
            ownerId = "owner_foreign"
        )
        db.assistantMessageDao().insert(foreignMessage)

        val denied = runCatching { repository.clearConversation(foreignKey) }
        assertTrue("Foreign conversation deletion must be denied", denied.isFailure)
        assertEquals(1, db.assistantMessageDao().getByConversationForOwner(foreignKey, "owner_foreign").size)
        assertTrue(
            "Saving a foreign agent message must be denied",
            runCatching {
                repository.saveAssistantMessage(
                    AssistantMessage(
                        id = "msg_foreign_injection",
                        conversationKey = foreignKey,
                        sender = MessageSender.AI,
                        agentId = foreignAgentId,
                        agentName = "Owner B Agent",
                        businessId = foreignBusinessId,
                        text = "Injected foreign message",
                        kind = AssistantResponseKind.ANSWER,
                        createdAt = now
                    )
                )
            }.isFailure
        )

        val ownedKey = "biz_${ownedBusiness.id}_${ownedAgent.id}"
        repository.saveAssistantMessage(
            AssistantMessage(
                id = "msg_owned_001",
                conversationKey = ownedKey,
                sender = MessageSender.AI,
                agentId = ownedAgent.id,
                agentName = ownedAgent.name,
                businessId = ownedBusiness.id,
                text = "Owned conversation",
                kind = AssistantResponseKind.ANSWER,
                createdAt = now
            )
        )
        repository.clearConversation(ownedKey)
        assertTrue(db.assistantMessageDao().getByConversationForOwner(ownedKey, repository.sessionFlow.first().ownerId).isEmpty())

        // Personal Operator conversations may reference an owned business while retaining
        // the personal key; clearing must validate both relations without rejecting this case.
        val personalAgent = repository.agentsFlow.first().first { it.businessId == null }
        val personalKey = "personal_${personalAgent.id}"
        repository.saveAssistantMessage(
            AssistantMessage(
                id = "msg_personal_owned_business",
                conversationKey = personalKey,
                sender = MessageSender.AI,
                agentId = personalAgent.id,
                agentName = personalAgent.name,
                businessId = ownedBusiness.id,
                text = "Personal operator business context",
                kind = AssistantResponseKind.ANSWER,
                createdAt = now + 1
            )
        )
        repository.clearConversation(personalKey)
        assertTrue(db.assistantMessageDao().getByConversationForOwner(personalKey, repository.sessionFlow.first().ownerId).isEmpty())
    }

    @Test
    fun `automation engine enforces concurrency idempotency queueing disabled skips and honest failure`() = runTest {
        repository.initializeOwner("Tariq", "", "4821").getOrThrow()
        val biz = repository.createBusiness("Ops Co", "Services", "USD", "").getOrThrow()

        val autoTaskRule = repository.createAutomationRule(
            businessId = biz.id,
            name = "Daily Followup",
            trigger = AutomationTrigger.MANUAL_DISPATCH,
            conditionText = "Always",
            action = AutomationAction.CREATE_TASK,
            requireApproval = false,
            maxRetries = 2
        ).getOrThrow()

        // Concurrent runs with same idempotency key produce only ONE executed task & log
        val concurrentRuns = listOf(
            async { repository.executeAutomationNow(autoTaskRule, idempotencyKey = "idem_concurrent_1") },
            async { repository.executeAutomationNow(autoTaskRule, idempotencyKey = "idem_concurrent_1") }
        ).awaitAll().map { it.getOrThrow() }

        assertEquals(AutomationOutcome.EXECUTED, concurrentRuns[0].outcome)
        assertEquals(concurrentRuns[0].id, concurrentRuns[1].id)
        assertEquals(1, repository.tasksFlow.first().size)

        // The same global idempotency key used by different rules must still execute only once.
        val secondRule = repository.createAutomationRule(
            businessId = biz.id,
            name = "Cross-rule Duplicate",
            trigger = AutomationTrigger.MANUAL_DISPATCH,
            conditionText = "Always",
            action = AutomationAction.CREATE_TASK,
            requireApproval = false
        ).getOrThrow()
        val crossRuleRuns = listOf(
            async { repository.executeAutomationNow(autoTaskRule, idempotencyKey = "idem_cross_rule_1") },
            async { repository.executeAutomationNow(secondRule, idempotencyKey = "idem_cross_rule_1") }
        ).awaitAll().map { it.getOrThrow() }
        assertEquals(crossRuleRuns[0].id, crossRuleRuns[1].id)
        assertEquals(2, repository.tasksFlow.first().size)
        assertEquals("Completed idempotency keys must release their in-memory mutex entries.", 0, repository.automationMutexEntryCountForTesting)

        // Approval-gated automation creates QUEUED log and waits for Owner approval before executing task
        val gatedRule = repository.createAutomationRule(
            businessId = biz.id,
            name = "Gated Followup",
            trigger = AutomationTrigger.DAILY_BRIEFING,
            conditionText = "Always",
            action = AutomationAction.CREATE_TASK,
            requireApproval = true
        ).getOrThrow()
        val queuedLog = repository.executeAutomationNow(gatedRule, idempotencyKey = "idem_queued_1").getOrThrow()
        assertEquals(AutomationOutcome.QUEUED, queuedLog.outcome)
        assertEquals(2, repository.tasksFlow.first().size) // Existing two tasks remain; queued automation has not executed.
        val queuedApproval = repository.approvalsFlow.first().first { it.actionType == "AUTOMATION_CREATE_TASK" }
        repository.resolveApproval(queuedApproval.id, approved = true).getOrThrow()
        assertEquals(3, repository.tasksFlow.first().size)

        // Disabled rule logs SKIPPED
        repository.toggleAutomationRule(autoTaskRule.id, false).getOrThrow()
        val disabledRule = repository.automationRulesFlow.first().first { it.id == autoTaskRule.id }
        val skipLog = repository.executeAutomationNow(disabledRule, idempotencyKey = "idem_skip_1").getOrThrow()
        assertEquals(AutomationOutcome.SKIPPED, skipLog.outcome)

        // Outreach rule without live transport logs FAILED honestly
        val outreachRule = repository.createAutomationRule(
            businessId = biz.id,
            name = "Outreach Test",
            trigger = AutomationTrigger.MANUAL_DISPATCH,
            conditionText = "Always",
            action = AutomationAction.PREPARE_OUTREACH,
            requireApproval = false
        ).getOrThrow()
        val failLog = repository.executeAutomationNow(outreachRule, idempotencyKey = "idem_fail_1").getOrThrow()
        assertEquals(AutomationOutcome.FAILED, failLog.outcome)
        assertFalse(failLog.succeeded)
    }

    @Test
    fun `automation execution propagates cancellation and rolls back local effects`() = runTest {
        repository.initializeOwner("Tariq", "", "4821").getOrThrow()
        val biz = repository.createBusiness("Cancellation Test", "Services", "USD", "").getOrThrow()
        val rule = repository.createAutomationRule(
            businessId = biz.id,
            name = "Cancelable Task",
            trigger = AutomationTrigger.MANUAL_DISPATCH,
            conditionText = "Always",
            action = AutomationAction.CREATE_TASK,
            requireApproval = false
        ).getOrThrow()

        repository.automationExecutionHookForTesting = {
            throw CancellationException("Simulated caller cancellation")
        }
        val cancellation = try {
            repository.executeAutomationNow(rule, idempotencyKey = "idem_cancel_test")
            null
        } catch (e: CancellationException) {
            e
        } finally {
            repository.automationExecutionHookForTesting = null
        }

        assertNotNull("Cancellation must propagate to the caller.", cancellation)
        assertTrue("Canceled automation must not create a task.", repository.tasksFlow.first().isEmpty())
        assertFalse(
            "Canceled automation must not leave a success or failure log.",
            repository.automationLogsFlow.first().any { it.idempotencyKey == "idem_cancel_test" }
        )
        assertEquals("Canceled automation must release its in-memory mutex entry.", 0, repository.automationMutexEntryCountForTesting)
    }

    @Test
    fun `exact BigDecimal financial parsing prevents floating-point rounding boundaries and currency mixing`() = runTest {
        // Exact minor unit & boundary tests across 0, 2, and 3 decimal currencies
        assertEquals(1L, SupportedCurrency.parseExactMinorUnits("0.01", "USD").getOrThrow())
        assertEquals(1L, SupportedCurrency.parseExactMinorUnits("0.001", "KWD").getOrThrow())
        assertEquals(1999L, SupportedCurrency.parseExactMinorUnits("19.99", "USD").getOrThrow())
        assertEquals(10500L, SupportedCurrency.parseExactMinorUnits("10.5", "KWD").getOrThrow())
        assertEquals(1500L, SupportedCurrency.parseExactMinorUnits("1500", "JPY").getOrThrow())
        assertEquals(SupportedCurrency.MAX_MINOR_UNITS, SupportedCurrency.parseExactMinorUnits("99999999999.99", "USD").getOrThrow())
        assertEquals("EGP 19.99", SupportedCurrency.formatExactMinorUnits(1999L, "EGP"))
        assertEquals("KWD 10.500", SupportedCurrency.formatExactMinorUnits(10500L, "KWD"))
        assertEquals("JPY 1500", SupportedCurrency.formatExactMinorUnits(1500L, "JPY"))

        // Reject invalid inputs & overflow
        assertTrue(SupportedCurrency.parseExactMinorUnits("", "USD").isFailure)
        assertTrue(SupportedCurrency.parseExactMinorUnits("abc", "USD").isFailure)
        assertTrue(SupportedCurrency.parseExactMinorUnits("-5.00", "USD").isFailure)
        assertTrue(SupportedCurrency.parseExactMinorUnits("0", "USD").isFailure)
        assertTrue(SupportedCurrency.parseExactMinorUnits("10.999", "USD").isFailure)
        assertTrue(SupportedCurrency.parseExactMinorUnits("10.5", "JPY").isFailure)
        assertTrue(SupportedCurrency.parseExactMinorUnits("100000000000.00", "USD").isFailure)
        assertTrue(SupportedCurrency.parseExactMinorUnits("99999999999999", "USD").isFailure)

        // Enforce per-business currency separation
        repository.initializeOwner("Tariq", "", "4821").getOrThrow()
        val egpBiz = repository.createBusiness("Cairo Venture", "Retail", "EGP", "").getOrThrow()
        val mismatch = repository.logFinancialRecord(egpBiz.id, LedgerEntryType.REVENUE, "Sale", "100.00", "USD")
        assertTrue(mismatch.isFailure)

        val exact = repository.logFinancialRecord(egpBiz.id, LedgerEntryType.REVENUE, "Sale", "19.99", "EGP")
        assertTrue(exact.isSuccess)
        assertEquals(1999L, repository.financialRecordsFlow.first().first().amountCents)
    }

    @Test
    fun `personal operator queues approval with OPERATOR audit actor and executes cleanly`() = runTest {
        repository.initializeOwner("Tariq", "", "4821").getOrThrow()
        val personalOperator = repository.agentsFlow.first().first { it.isPersonalOperator }

        val approval = repository.queueApprovalRequest(
            businessId = null,
            agent = personalOperator,
            actionType = "CREATE_TASK",
            summary = "Create personal executive briefing task",
            payloadJson = """{"title":"Review personal schedule"}"""
        )

        val queuedAudit = repository.auditEventsFlow.first().firstOrNull { it.action == "APPROVAL_QUEUED" }
        assertNotNull("Personal AI Operator must record APPROVAL_QUEUED audit event", queuedAudit)
        assertEquals(personalOperator.id, queuedAudit!!.actorId)
        assertEquals(UserRole.OPERATOR, queuedAudit.actorRole)
        assertNull(queuedAudit.businessId)

        assertTrue(repository.resolveApproval(approval.id, approved = true).isSuccess)
        val tasks = repository.tasksFlow.first()
        assertEquals(1, tasks.size)
        assertNull(tasks.first().businessId)
    }

    @Test
    fun `automation rejects blank idempotency key and avoids long-prefix actionId collisions`() = runTest {
        repository.initializeOwner("Tariq", "", "4821").getOrThrow()
        val biz = repository.createBusiness("Ops Co", "Services", "USD", "").getOrThrow()
        val gatedRule = repository.createAutomationRule(
            businessId = biz.id,
            name = "Gated Long Keys",
            trigger = AutomationTrigger.MANUAL_DISPATCH,
            conditionText = "Always",
            action = AutomationAction.CREATE_TASK,
            requireApproval = true
        ).getOrThrow()

        assertTrue(
            "Blank idempotency key must be rejected",
            repository.executeAutomationNow(gatedRule, idempotencyKey = "   ").isFailure
        )

        val sharedPrefix = "automation_shared_prefix_longer_than_24_chars_"
        val logA = repository.executeAutomationNow(gatedRule, idempotencyKey = "${sharedPrefix}alpha").getOrThrow()
        val logB = repository.executeAutomationNow(gatedRule, idempotencyKey = "${sharedPrefix}beta").getOrThrow()

        assertEquals(AutomationOutcome.QUEUED, logA.outcome)
        assertEquals(AutomationOutcome.QUEUED, logB.outcome)
        assertNotEquals(logA.id, logB.id)
        val pendingApprovals = repository.approvalsFlow.first().filter { it.status == ApprovalStatus.PENDING }
        assertEquals(2, pendingApprovals.size)
        assertEquals(2, pendingApprovals.map { it.actionId }.toSet().size)
    }

    @Test
    fun `fresh workspace exposes all 6 communication channels immediately`() = runTest {
        repository.initializeOwner("Tariq", "", "4821").getOrThrow()
        val comms = repository.communicationsFlow.first()
        assertEquals(CommunicationChannel.entries.size, comms.size)
        assertEquals(CommunicationChannel.entries.toSet(), comms.map { it.channel }.toSet())
    }
}
