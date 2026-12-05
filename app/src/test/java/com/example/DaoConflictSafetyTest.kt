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
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DaoConflictSafetyTest {

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `duplicate create operations abort instead of replacing referenced business agent or rule rows`() = runTest {
        val db = Room.inMemoryDatabaseBuilder(context, BizChefsDatabase::class.java)
            .addCallback(BizChefsDatabase.INTEGRITY_CALLBACK)
            .allowMainThreadQueries()
            .build()

        try {
            db.ownerWorkspaceDao().insertIfAbsent(OwnerWorkspaceEntity("owner_a", "Owner A", 1, 1))
            db.ownerWorkspaceDao().insertIfAbsent(OwnerWorkspaceEntity("owner_b", "Owner B", 1, 1))
            db.businessDao().upsert(business("business_a", "owner_a"))
            db.businessDao().upsert(business("business_b", "owner_a"))

            db.aiAgentDao().upsert(agent("agent_a", "owner_a", "business_a"))
            db.businessTaskDao().upsert(task("task_a", "business_a", "agent_a"))
            db.assistantMessageDao().insert(message("message_a", "business_a", "agent_a"))
            db.assistantMessageDao().insert(message("message_b", "business_b", null))

            assertConstraint {
                db.aiAgentDao().upsert(agent("agent_a", "owner_a", "business_b"))
            }
            assertEquals("business_a", db.aiAgentDao().getById("agent_a")!!.businessId)
            assertEquals("agent_a", db.businessTaskDao().getById("task_a")!!.assignedAgentId)
            assertEquals("agent_a", db.assistantMessageDao().getByIdForOwner("message_a", "owner_a")!!.agentId)

            // REPLACE would delete business_b and SET NULL the assistant message's businessId.
            assertConstraint {
                db.businessDao().upsert(business("business_b", "owner_b"))
            }
            assertEquals(
                "owner_a",
                db.openHelper.writableDatabase.query("SELECT ownerId FROM businesses WHERE id = 'business_b'").use {
                    it.moveToFirst()
                    it.getString(0)
                }
            )
            assertEquals("business_b", db.assistantMessageDao().getByIdForOwner("message_b", "owner_a")!!.businessId)

            db.automationDao().upsertRule(rule("rule_a", "business_a"))
            db.automationDao().insertLog(log("log_a", "rule_a", "business_a", "rule-a-key"))
            // REPLACE would cascade-delete the existing execution log.
            assertConstraint {
                db.automationDao().upsertRule(rule("rule_a", "business_b"))
            }
            assertEquals("business_a", db.automationDao().getRuleByIdForOwner("rule_a", "owner_a")!!.businessId)
            assertNotNull(db.automationDao().findLogByIdempotencyKeyForOwner("rule-a-key", "owner_a"))

            // Create-only task and notification IDs must not silently overwrite existing records.
            assertConstraint {
                db.businessTaskDao().upsert(task("task_a", "business_a", null).copy(title = "Overwritten"))
            }
            assertEquals("task_a", db.businessTaskDao().getById("task_a")!!.id)
            assertEquals("task_a", db.businessTaskDao().getById("task_a")!!.title)

            db.notificationDao().upsert(NotificationEntity("notification_a", "business_a", "Original", "Body", "INFO", false, 1, "owner_a"))
            assertConstraint {
                db.notificationDao().upsert(NotificationEntity("notification_a", "business_a", "Overwritten", "Body", "INFO", false, 2, "owner_a"))
            }
            assertEquals("Original", db.notificationDao().getByIdForOwner("notification_a", "owner_a")!!.title)

            db.businessMemberDao().upsert(BusinessMemberEntity("member_a", "business_a", "Original Member", "", "OPERATOR", false, 1))
            assertConstraint {
                db.businessMemberDao().upsert(BusinessMemberEntity("member_a", "business_a", "Overwritten Member", "", "OPERATOR", false, 2))
            }
            db.businessMemberDao().observeMembersForBusiness("business_a").first().let { members ->
                assertEquals("Original Member", members.single { it.id == "member_a" }.fullName)
            }
        } finally {
            db.close()
        }
    }

    private fun business(id: String, ownerId: String) = BusinessEntity(
        id = id,
        ownerId = ownerId,
        name = id,
        industry = "Test",
        currency = "EGP",
        description = "",
        active = true,
        createdAt = 1
    )

    private fun agent(id: String, ownerId: String, businessId: String?) = AiAgentEntity(
        id = id,
        ownerId = ownerId,
        businessId = businessId,
        name = id,
        role = "PERSONAL_ASSISTANT",
        responsibilities = "Test",
        permissionsCsv = "READ_TASKS",
        requireOwnerApproval = true,
        status = "ACTIVE",
        lastActiveAt = null,
        createdAt = 1
    )

    private fun task(id: String, businessId: String?, agentId: String?) = BusinessTaskEntity(
        id = id,
        businessId = businessId,
        assignedAgentId = agentId,
        title = id,
        notes = "",
        status = "PENDING",
        priority = "MEDIUM",
        dueAt = 10_000,
        createdAt = 1,
        ownerId = "owner_a"
    )

    private fun message(id: String, businessId: String?, agentId: String?) = AssistantMessageEntity(
        id = id,
        conversationKey = "conversation_$id",
        sender = "AI",
        agentId = agentId,
        agentName = agentId ?: "Owner",
        businessId = businessId,
        text = "Test",
        kind = "ANSWER",
        actionId = null,
        proposedToolName = null,
        proposedToolPayload = null,
        payloadHash = null,
        approvalId = null,
        actionResolved = false,
        createdAt = 1,
        ownerId = "owner_a"
    )

    private fun rule(id: String, businessId: String?) = AutomationRuleEntity(
        id = id,
        businessId = businessId,
        name = id,
        trigger = "MANUAL_DISPATCH",
        conditionText = "Always",
        action = "NOTIFY_OWNER",
        requireApproval = false,
        enabled = true,
        maxRetries = 0,
        lastRunAt = null,
        createdAt = 1,
        ownerId = "owner_a"
    )

    private fun log(id: String, ruleId: String, businessId: String?, key: String) = AutomationLogEntity(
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
        ownerId = "owner_a"
    )

    private suspend fun assertConstraint(block: suspend () -> Unit) {
        try {
            block()
            fail("Expected duplicate create to be rejected rather than replacing stored data.")
        } catch (_: SQLiteConstraintException) {
            // Expected: ABORT preserves the existing row and all its references.
        }
    }
}
