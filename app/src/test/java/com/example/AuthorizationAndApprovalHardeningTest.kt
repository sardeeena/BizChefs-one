package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.ai.AiRequestContext
import com.example.data.ai.PlaceholderAiRepository
import com.example.data.comms.AndroidCommunicationRegistry
import com.example.data.local.BizChefsDatabase
import com.example.data.local.UiPreferences
import com.example.data.local.VaultPreferences
import com.example.data.repository.BizChefsRepository
import com.example.domain.model.*
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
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
        db.close()
        dsScope.cancel()
    }

    @Test
    fun `concurrent and duplicate approval attempts execute at most once`() = runTest {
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
    fun `prepared assistant tool prevents replay and records rejection cleanly`() = runTest {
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
        repository.saveAssistantMessage(prepared)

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
    }

    @Test
    fun `automation engine enforces idempotency disabled skips approval queue and honest outreach failure`() = runTest {
        repository.initializeOwner("Tariq", "", "4821").getOrThrow()
        val biz = repository.createBusiness("Ops Co", "Services", "USD", "").getOrThrow()

        val autoTaskRule = repository.createAutomationRule(
            businessId = biz.id,
            name = "Daily Followup",
            trigger = AutomationTrigger.MANUAL_DISPATCH,
            conditionText = "Always",
            action = AutomationAction.CREATE_TASK,
            requireApproval = false
        ).getOrThrow()

        // Same idempotency key executes only once
        val run1 = repository.executeAutomationNow(autoTaskRule, idempotencyKey = "idem_fixed_1").getOrThrow()
        val run2 = repository.executeAutomationNow(autoTaskRule, idempotencyKey = "idem_fixed_1").getOrThrow()
        assertEquals(AutomationOutcome.EXECUTED, run1.outcome)
        assertEquals(run1.id, run2.id)
        assertEquals(1, repository.tasksFlow.first().size)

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
    fun `exact BigDecimal financial parsing prevents floating-point rounding and currency mixing`() = runTest {
        // Exact minor unit tests across 0, 2, and 3 decimal currencies
        assertEquals(1999L, SupportedCurrency.parseExactMinorUnits("19.99", "USD").getOrThrow())
        assertEquals(10500L, SupportedCurrency.parseExactMinorUnits("10.5", "KWD").getOrThrow())
        assertEquals(1500L, SupportedCurrency.parseExactMinorUnits("1500", "JPY").getOrThrow())
        assertEquals("EGP 19.99", SupportedCurrency.formatExactMinorUnits(1999L, "EGP"))
        assertEquals("KWD 10.500", SupportedCurrency.formatExactMinorUnits(10500L, "KWD"))
        assertEquals("JPY 1500", SupportedCurrency.formatExactMinorUnits(1500L, "JPY"))

        // Reject invalid inputs
        assertTrue(SupportedCurrency.parseExactMinorUnits("-5.00", "USD").isFailure)
        assertTrue(SupportedCurrency.parseExactMinorUnits("0", "USD").isFailure)
        assertTrue(SupportedCurrency.parseExactMinorUnits("10.999", "USD").isFailure)
        assertTrue(SupportedCurrency.parseExactMinorUnits("10.5", "JPY").isFailure)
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
}
