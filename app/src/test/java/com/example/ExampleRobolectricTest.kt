package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.ai.AiRequestContext
import com.example.data.ai.PlaceholderAiRepository
import com.example.data.comms.AndroidCommunicationRegistry
import com.example.data.local.BizChefsDatabase
import com.example.data.local.VaultPreferences
import com.example.data.repository.BizChefsRepository
import com.example.domain.model.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    private lateinit var context: Context
    private lateinit var db: BizChefsDatabase
    private lateinit var repository: BizChefsRepository
    private lateinit var aiRepository: PlaceholderAiRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, BizChefsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = BizChefsRepository(
            db = db,
            vault = VaultPreferences(context),
            commsRegistry = AndroidCommunicationRegistry(context)
        )
        aiRepository = PlaceholderAiRepository(repository)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `app name matches BizChefs One`() {
        assertEquals("BizChefs One", context.getString(R.string.app_name))
    }

    @Test
    fun `owner initialization verifies salted passcode and creates personal operator`() = runTest {
        val initRes = repository.initializeOwner("Tariq", "tariq@bizchefs.example", "4821")
        assertTrue(initRes.isSuccess)

        repository.lockSession()
        assertFalse(repository.unlockWorkspace("0000"))
        assertTrue(repository.unlockWorkspace("4821"))

        val agents = repository.agentsFlow.first()
        assertTrue(agents.any { it.isPersonalOperator })
    }

    @Test
    fun `business agent enforces cross-company isolation and approval gate`() = runTest {
        repository.initializeOwner("Tariq", "", "1234")
        val bizA = repository.createBusiness("Alpha Logistics", "Logistics", "USD", "").getOrThrow()
        val bizB = repository.createBusiness("Beta Hospitality", "Hospitality", "AED", "").getOrThrow()

        val agentA = repository.createAiAgent(
            businessId = bizA.id,
            name = "Alpha Ops",
            role = AgentRole.OPERATIONS_MANAGER,
            responsibilities = "Manage Alpha operations",
            permissions = setOf(
                AgentPermission.READ_TASKS,
                AgentPermission.CREATE_TASKS,
                AgentPermission.CROSS_BUSINESS_READ // Must be stripped for business-scoped agents
            ),
            requireApproval = true
        ).getOrThrow()

        assertFalse(AgentPermission.CROSS_BUSINESS_READ in agentA.permissions)

        // Cross-company query must be denied
        val crossReply = aiRepository.processDirective(
            AiRequestContext(
                prompt = "Summarize Beta Hospitality tasks",
                agent = agentA,
                activeBusiness = bizA,
                allBusinesses = listOf(bizA, bizB),
                openTaskCount = 0,
                pendingApprovalCount = 0,
                language = AppLanguage.ENGLISH
            )
        )
        assertEquals(AssistantResponseKind.ACTION_FAILED, crossReply.kind)

        // Task creation with approval gate must queue approval instead of executing immediately
        val approvalReply = aiRepository.processDirective(
            AiRequestContext(
                prompt = "Create task: Inspect fleet schedule",
                agent = agentA,
                activeBusiness = bizA,
                allBusinesses = listOf(bizA, bizB),
                openTaskCount = 0,
                pendingApprovalCount = 0,
                language = AppLanguage.ENGLISH
            )
        )
        assertEquals(AssistantResponseKind.APPROVAL_REQUIRED, approvalReply.kind)
        assertNotNull(approvalReply.approvalId)

        val approvals = repository.approvalsFlow.first()
        assertEquals(1, approvals.size)
        assertEquals(ApprovalStatus.PENDING, approvals.first().status)

        // Approving creates the real task
        repository.resolveApproval(approvalReply.approvalId!!, approved = true).getOrThrow()
        val tasks = repository.tasksFlow.first()
        assertEquals(1, tasks.size)
        assertEquals(bizA.id, tasks.first().businessId)
    }
}
