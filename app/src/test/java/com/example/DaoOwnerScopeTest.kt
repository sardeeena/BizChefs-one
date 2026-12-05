package com.example

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DaoOwnerScopeTest {

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `mutable DAO operations cannot change or delete another owner's rows`() = runTest {
        val db = Room.inMemoryDatabaseBuilder(context, BizChefsDatabase::class.java)
            .addCallback(BizChefsDatabase.INTEGRITY_CALLBACK)
            .allowMainThreadQueries()
            .build()

        try {
            db.ownerWorkspaceDao().insertIfAbsent(OwnerWorkspaceEntity("owner_a", "Owner A", 1, 1))
            db.ownerWorkspaceDao().insertIfAbsent(OwnerWorkspaceEntity("owner_b", "Owner B", 1, 1))
            db.businessDao().upsert(business("business_a", "owner_a"))
            db.businessDao().upsert(business("business_b", "owner_b"))
            db.aiAgentDao().upsert(agent("agent_a", "owner_a", "business_a"))
            db.aiAgentDao().upsert(agent("agent_b", "owner_b", "business_b"))
            db.aiAgentDao().upsert(agent("agent_global_a", "owner_a", null))

            db.businessTaskDao().upsert(task("task_a", "business_a", "agent_a"))
            db.businessTaskDao().upsert(task("task_b", "business_b", "agent_b"))
            db.businessTaskDao().upsert(task("task_personal_a", null, "agent_global_a"))
            db.businessTaskDao().upsert(task("task_unassigned_personal", null, null))
            // Simulate an old inconsistent row; owner-scoped mutation must reject its mismatched agent.
            assertConstraint { db.businessTaskDao().upsert(task("task_mismatch", "business_a", "agent_b")) }
            assertEquals(0, db.businessTaskDao().updateStatus("task_a", "DONE", "owner_b"))
            assertEquals("PENDING", db.businessTaskDao().getByIdForOwner("task_a", "owner_a")!!.status)
            assertEquals(1, db.businessTaskDao().updateStatus("task_a", "DONE", "owner_a"))
            assertEquals(0, db.businessTaskDao().updateStatus("task_personal_a", "DONE", "owner_b"))
            assertEquals(1, db.businessTaskDao().updateStatus("task_personal_a", "DONE", "owner_a"))
            assertEquals(1, db.businessTaskDao().updateStatus("task_unassigned_personal", "DONE", "owner_a"))
            assertEquals(0, db.businessTaskDao().updateStatus("task_unassigned_personal", "PENDING", "owner_b"))
            assertEquals(1, db.businessTaskDao().deleteById("task_unassigned_personal", "owner_a"))

            assertEquals(0, db.aiAgentDao().updateLastActive("agent_a", "owner_b", 100))
            assertEquals(1, db.aiAgentDao().updateLastActive("agent_a", "owner_a", 101))
            assertEquals(101L, db.aiAgentDao().getById("agent_a")!!.lastActiveAt)

            db.notificationDao().upsert(notification("notification_a", "business_a"))
            db.notificationDao().upsert(notification("notification_b", "business_b"))
            db.notificationDao().upsert(notification("notification_global", null))
            assertEquals(0, db.notificationDao().markRead("notification_a", "owner_b"))
            assertEquals(1, db.notificationDao().markRead("notification_a", "owner_a"))
            assertEquals(0, db.notificationDao().markRead("notification_b", "owner_a"))
            assertEquals(1, db.notificationDao().markRead("notification_b", "owner_b"))
            assertEquals(1, db.notificationDao().markRead("notification_global", "owner_a"))
            assertEquals(true, db.notificationDao().getByIdForOwner("notification_global", "owner_a")!!.isRead)

            db.automationDao().upsertRule(rule("rule_a", "business_a"))
            db.automationDao().upsertRule(rule("rule_b", "business_b"))
            assertEquals(0, db.automationDao().setEnabled("rule_a", false, "owner_b"))
            assertEquals(true, db.automationDao().getRuleByIdForOwner("rule_a", "owner_a")!!.enabled)
            assertEquals(1, db.automationDao().setEnabled("rule_a", false, "owner_a"))
            assertEquals(0, db.automationDao().updateLastRun("rule_a", 200, "owner_b"))
            assertEquals(1, db.automationDao().updateLastRun("rule_a", 201, "owner_a"))
            assertEquals(0, db.automationDao().deleteRule("rule_a", "owner_b"))
            assertNotNull(db.automationDao().getRuleByIdForOwner("rule_a", "owner_a"))
            assertEquals(1, db.automationDao().deleteRule("rule_a", "owner_a"))
            assertNull(db.automationDao().getRuleByIdForOwner("rule_a", "owner_a"))

            db.businessMemberDao().upsert(BusinessMemberEntity("member_a", "business_a", "Member A", "", "OPERATOR", false, 1))
            assertEquals(0, db.businessMemberDao().deleteById("member_a", "business_a", "owner_b"))
            assertEquals(1, db.businessMemberDao().deleteById("member_a", "business_a", "owner_a"))

            assertEquals(0, db.businessTaskDao().deleteById("task_b", "owner_a"))
            assertNotNull(db.businessTaskDao().getByIdForOwner("task_b", "owner_b"))
            assertEquals(1, db.businessTaskDao().deleteById("task_b", "owner_b"))
        } finally {
            db.close()
        }
    }

    @Test
    fun `approval finance and member reads are owner filtered in SQLite`() = runTest {
        val db = Room.inMemoryDatabaseBuilder(context, BizChefsDatabase::class.java)
            .addCallback(BizChefsDatabase.INTEGRITY_CALLBACK)
            .allowMainThreadQueries()
            .build()
        try {
            db.ownerWorkspaceDao().insertIfAbsent(OwnerWorkspaceEntity("owner_a", "Owner A", 1, 1))
            db.ownerWorkspaceDao().insertIfAbsent(OwnerWorkspaceEntity("owner_b", "Owner B", 1, 1))
            db.businessDao().upsert(business("business_a", "owner_a"))
            db.businessDao().upsert(business("business_b", "owner_b"))
            db.aiAgentDao().upsert(agent("agent_a", "owner_a", "business_a"))
            db.aiAgentDao().upsert(agent("agent_b", "owner_b", "business_b"))

            db.approvalRequestDao().insert(approval("approval_a", "business_a", "agent_a"))
            db.approvalRequestDao().insert(approval("approval_b", "business_b", "agent_b"))
            db.automationDao().upsertRule(rule("rule_a", "business_a"))
            db.automationDao().upsertRule(rule("rule_b", "business_b"))
            db.automationDao().insertLog(automationLog("log_a", "rule_a", "business_a", "owner_a", "shared-key"))
            db.automationDao().insertLog(automationLog("log_b", "rule_b", "business_b", "owner_b", "shared-key"))
            assertNotNull(db.automationDao().findLogByIdempotencyKeyForOwner("shared-key", "owner_a"))
            assertNotNull(db.automationDao().findLogByIdempotencyKeyForOwner("shared-key", "owner_b"))
            assertConstraint {
                db.automationDao().insertLog(automationLog("log_a_duplicate", "rule_a", "business_a", "owner_a", "shared-key"))
            }
            db.financialRecordDao().insert(financial("financial_a", "business_a"))
            db.financialRecordDao().insert(financial("financial_b", "business_b"))
            db.businessMemberDao().upsert(BusinessMemberEntity("member_a", "business_a", "Member A", "", "OPERATOR", false, 1))
            db.businessMemberDao().upsert(BusinessMemberEntity("member_b", "business_b", "Member B", "", "OPERATOR", false, 1))

            assertEquals(listOf("approval_a"), db.approvalRequestDao().observeForOwner("owner_a").first().map { it.id })
            assertNotNull(db.approvalRequestDao().getByIdForOwner("approval_a", "owner_a"))
            assertNull(db.approvalRequestDao().getByIdForOwner("approval_b", "owner_a"))
            assertEquals(0, db.approvalRequestDao().resolveIfPendingForOwner(
                "approval_b", "owner_a", "REJECTED", 10, "owner_a", "REJECTED"
            ))
            assertEquals(1, db.approvalRequestDao().resolveIfPendingForOwner(
                "approval_b", "owner_b", "REJECTED", 10, "owner_b", "REJECTED"
            ))

            assertEquals(listOf("financial_a"), db.financialRecordDao().observeForOwner("owner_a").first().map { it.id })
            assertEquals(0, db.financialRecordDao().countForBusinessForOwner("business_b", "owner_a"))
            assertEquals(1, db.financialRecordDao().countForBusinessForOwner("business_a", "owner_a"))
            assertEquals(emptyList<String>(), db.businessMemberDao().observeMembersForOwner("business_b", "owner_a").first().map { it.id })
            assertEquals(listOf("member_b"), db.businessMemberDao().observeMembersForOwner("business_b", "owner_b").first().map { it.id })
        } finally {
            db.close()
        }
    }

    private fun automationLog(id: String, ruleId: String, businessId: String, ownerId: String, key: String) = AutomationLogEntity(
        id = id,
        ruleId = ruleId,
        ruleName = ruleId,
        businessId = businessId,
        idempotencyKey = key,
        outcome = "EXECUTED",
        attemptCount = 1,
        succeeded = true,
        message = "Test",
        timestamp = 1,
        ownerId = ownerId
    )

    private fun approval(id: String, businessId: String, agentId: String) = ApprovalRequestEntity(
        id = id,
        businessId = businessId,
        agentId = agentId,
        agentName = agentId,
        actionId = "action_$id",
        actionType = "CREATE_TASK",
        summary = "Test approval",
        payloadJson = "{}",
        payloadHash = "hash_$id",
        status = "PENDING",
        expiresAt = 1000,
        createdAt = 1,
        resolvedAt = null,
        resolvedBy = null,
        executionOutcome = null
    )

    private fun financial(id: String, businessId: String) = FinancialRecordEntity(
        id = id,
        businessId = businessId,
        entryType = "REVENUE",
        title = id,
        amountCents = 100,
        currency = "EGP",
        verifiedSource = "TEST",
        recordedAt = 1
    )

    private suspend fun assertConstraint(block: suspend () -> Unit) {
        try {
            block()
            fail("Expected SQLite to reject a mismatched owner/parent relationship.")
        } catch (_: SQLiteConstraintException) {
            // Expected: the v4 ownership trigger rejected the write.
        }
    }

    private fun business(id: String, ownerId: String) = BusinessEntity(
        id = id, ownerId = ownerId, name = id, industry = "Test",
        currency = "EGP", description = "", active = true, createdAt = 1
    )

    private fun agent(id: String, ownerId: String, businessId: String?) = AiAgentEntity(
        id = id, ownerId = ownerId, businessId = businessId, name = id,
        role = "PERSONAL_ASSISTANT", responsibilities = "Test", permissionsCsv = "READ_TASKS",
        requireOwnerApproval = true, status = "ACTIVE", lastActiveAt = null, createdAt = 1
    )

    private fun task(id: String, businessId: String?, agentId: String?) = BusinessTaskEntity(
        id = id, businessId = businessId, assignedAgentId = agentId, title = id, notes = "",
        status = "PENDING", priority = "MEDIUM", dueAt = 10_000, createdAt = 1,
        ownerId = if (businessId == "business_b") "owner_b" else "owner_a"
    )

    private fun notification(id: String, businessId: String?) = NotificationEntity(
        id = id, businessId = businessId, title = id, body = "Test",
        severity = "INFO", isRead = false, createdAt = 1,
        ownerId = if (businessId == "business_b") "owner_b" else "owner_a"
    )

    private fun rule(id: String, businessId: String?) = AutomationRuleEntity(
        id = id, businessId = businessId, name = id, trigger = "MANUAL_DISPATCH",
        conditionText = "Always", action = "NOTIFY_OWNER", requireApproval = false,
        enabled = true, maxRetries = 0, lastRunAt = null, createdAt = 1,
        ownerId = if (businessId == "business_b") "owner_b" else "owner_a"
    )
}
