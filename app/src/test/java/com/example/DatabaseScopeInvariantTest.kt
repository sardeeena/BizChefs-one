package com.example

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DatabaseScopeInvariantTest {

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `database rejects cross-owner and cross-business references but permits owner-level agents`() = runTest {
        val db = Room.inMemoryDatabaseBuilder(context, BizChefsDatabase::class.java)
            .addCallback(BizChefsDatabase.INTEGRITY_CALLBACK)
            .allowMainThreadQueries()
            .build()

        try {
            db.ownerWorkspaceDao().insertIfAbsent(OwnerWorkspaceEntity("owner_a", "Owner A", 1, 1))
            db.ownerWorkspaceDao().insertIfAbsent(OwnerWorkspaceEntity("owner_b", "Owner B", 1, 1))
            db.businessDao().upsert(business("business_a", "owner_a"))
            db.businessDao().upsert(business("business_b", "owner_a"))
            db.businessDao().upsert(business("business_foreign", "owner_b"))
            assertSqlConstraint {
                db.businessDao().upsert(business("business_unsupported_currency", "owner_a").copy(currency = "CAD"))
            }
            assertSqlConstraint {
                db.openHelper.writableDatabase.execSQL("UPDATE businesses SET currency = 'CAD' WHERE id = 'business_b'")
            }
            db.businessDao().upsert(business("business_kwd", "owner_a").copy(currency = "KWD"))
            db.businessDao().upsert(business("business_jpy", "owner_a").copy(currency = "JPY"))

            // Ownership is immutable even when a business has no linked agents or child records.
            assertSqlConstraint {
                db.openHelper.writableDatabase.execSQL("UPDATE businesses SET ownerId = 'owner_a' WHERE id = 'business_foreign'")
            }
            assertEquals("owner_b", db.businessDao().getById("business_foreign")!!.ownerId)

            // Ledger currency must remain consistent with the business currency at the DB boundary.
            assertSqlConstraint {
                db.financialRecordDao().insert(
                    FinancialRecordEntity("financial_wrong_currency", "business_a", "REVENUE", "Wrong currency", 100, "USD", "Test", 1)
                )
            }
            assertSqlConstraint {
                db.financialRecordDao().insert(
                    FinancialRecordEntity("financial_unsupported_currency", "business_a", "REVENUE", "Unsupported currency", 100, "CAD", "Test", 1)
                )
            }
            assertSqlConstraint {
                db.financialRecordDao().insert(
                    FinancialRecordEntity("financial_zero", "business_a", "REVENUE", "Zero amount", 0, "EGP", "Test", 1)
                )
            }
            assertSqlConstraint {
                db.financialRecordDao().insert(
                    FinancialRecordEntity("financial_negative", "business_a", "EXPENSE", "Negative amount", -1, "EGP", "Test", 1)
                )
            }
            assertSqlConstraint {
                db.financialRecordDao().insert(
                    FinancialRecordEntity("financial_overflow", "business_a", "REVENUE", "Too large", 10_000_000_000_000L, "EGP", "Test", 1)
                )
            }
            assertSqlConstraint {
                db.financialRecordDao().insert(
                    FinancialRecordEntity("financial_bad_type", "business_a", "TRANSFER", "Invalid type", 100, "EGP", "Test", 1)
                )
            }
            // Historical INCOME is read-only compatibility data, never a valid new ledger write.
            assertSqlConstraint {
                db.financialRecordDao().insert(
                    FinancialRecordEntity("financial_legacy_income_write", "business_a", "INCOME", "Legacy type write", 100, "EGP", "Test", 1)
                )
            }
            db.financialRecordDao().insert(
                FinancialRecordEntity("financial_kwd", "business_kwd", "REVENUE", "KWD precision", 1234, "KWD", "Test", 1)
            )
            db.financialRecordDao().insert(
                FinancialRecordEntity("financial_jpy", "business_jpy", "REVENUE", "JPY precision", 100, "JPY", "Test", 1)
            )
            db.financialRecordDao().insert(
                FinancialRecordEntity("financial_valid", "business_a", "REVENUE", "Valid currency", 100, "EGP", "Test", 1)
            )
            assertSqlConstraint {
                db.openHelper.writableDatabase.execSQL("UPDATE businesses SET currency = 'USD' WHERE id = 'business_a'")
            }
            assertSqlConstraint {
                db.openHelper.writableDatabase.execSQL("UPDATE financial_records SET title = 'Tampered' WHERE id = 'financial_valid'")
            }
            assertSqlConstraint {
                db.openHelper.writableDatabase.execSQL("DELETE FROM financial_records WHERE id = 'financial_valid'")
            }

            db.auditEventDao().insert(
                AuditEventEntity("audit_valid", "owner_a", "OWNER", "business_a", "TEST_EVENT", "SUCCESS", "Immutable", 1, "owner_a")
            )
            assertSqlConstraint {
                db.openHelper.writableDatabase.execSQL("UPDATE audit_events SET details = 'Tampered' WHERE id = 'audit_valid'")
            }
            assertSqlConstraint {
                db.openHelper.writableDatabase.execSQL("DELETE FROM audit_events WHERE id = 'audit_valid'")
            }

            // The ordinary FK checks that both parents exist; this trigger additionally checks ownership.
            assertSqlConstraint {
                db.aiAgentDao().upsert(agent("agent_foreign", "owner_b", "business_a"))
            }

            db.aiAgentDao().upsert(agent("agent_a", "owner_a", "business_a"))
            db.aiAgentDao().upsert(agent("agent_global", "owner_a", null))
            assertSqlConstraint {
                db.openHelper.writableDatabase.execSQL("UPDATE ai_agents SET ownerId = 'owner_b' WHERE id = 'agent_a'")
            }
            // Changing a business owner must not invalidate an already-linked business-scoped agent.
            assertSqlConstraint {
                db.openHelper.writableDatabase.execSQL("UPDATE businesses SET ownerId = 'owner_b' WHERE id = 'business_a'")
            }

            assertSqlConstraint {
                db.businessTaskDao().upsert(task("task_cross", "business_b", "agent_a"))
            }
            // Owner-level agents intentionally may act across the owner's businesses.
            db.businessTaskDao().upsert(task("task_global", "business_b", "agent_global"))
            assertSqlConstraint {
                db.businessTaskDao().upsert(task("task_global_foreign", "business_foreign", "agent_global"))
            }
            assertSqlConstraint {
                db.openHelper.writableDatabase.execSQL("UPDATE business_tasks SET assignedAgentId = 'agent_a' WHERE id = 'task_global'")
            }

            assertSqlConstraint {
                db.approvalRequestDao().insert(approval("approval_cross", "business_b", "agent_a"))
            }
            db.approvalRequestDao().insert(approval("approval_global", "business_b", "agent_global"))
            assertSqlConstraint {
                db.approvalRequestDao().insert(approval("approval_global_foreign", "business_foreign", "agent_global"))
            }
            assertSqlConstraint {
                db.openHelper.writableDatabase.execSQL("UPDATE approval_requests SET agentId = 'agent_a' WHERE id = 'approval_global'")
            }

            assertSqlConstraint {
                db.assistantMessageDao().insert(message("message_cross", "business_b", "agent_a"))
            }
            db.assistantMessageDao().insert(message("message_global", "business_b", "agent_global"))
            assertSqlConstraint {
                db.assistantMessageDao().insert(message("message_global_foreign", "business_foreign", "agent_global"))
            }
            assertSqlConstraint {
                db.openHelper.writableDatabase.execSQL("UPDATE assistant_messages SET agentId = 'agent_a' WHERE id = 'message_global'")
            }
            // Owner-level agents may span their owner's businesses, but reassignment of that
            // business must be blocked while task, approval, or conversation records still refer to them.
            assertSqlConstraint {
                db.openHelper.writableDatabase.execSQL("UPDATE businesses SET ownerId = 'owner_b' WHERE id = 'business_b'")
            }

            db.automationDao().upsertRule(rule("rule_a", "business_a"))
            db.automationDao().upsertRule(rule("rule_b", "business_b"))

            assertSqlConstraint {
                db.automationDao().insertLog(log("log_wrong_scope", "rule_a", "business_b", "key_wrong_scope"))
            }

            db.automationDao().insertLog(log("log_first", "rule_a", "business_a", "global-idempotency-key"))
            assertSqlConstraint {
                db.openHelper.writableDatabase.execSQL("UPDATE automation_logs SET message = 'Tampered' WHERE id = 'log_first'")
            }
            assertSqlConstraint {
                db.openHelper.writableDatabase.execSQL("DELETE FROM automation_logs WHERE id = 'log_first'")
            }
            assertSqlConstraint {
                db.openHelper.writableDatabase.execSQL("DELETE FROM automation_rules WHERE id = 'rule_a'")
            }
            assertEquals(1, db.openHelper.writableDatabase.query("SELECT COUNT(*) FROM automation_logs WHERE id = 'log_first'").use { it.moveToFirst(); it.getInt(0) })
            db.automationDao().insertLog(log("log_update", "rule_b", "business_b", "unique-update-key"))
            assertSqlConstraint {
                db.openHelper.writableDatabase.execSQL("UPDATE automation_logs SET businessId = 'business_a' WHERE id = 'log_update'")
            }
            assertSqlConstraint {
                db.openHelper.writableDatabase.execSQL("UPDATE automation_logs SET idempotencyKey = 'global-idempotency-key' WHERE id = 'log_update'")
            }
            // Idempotency is global across rules, matching repository lookup semantics.
            assertSqlConstraint {
                db.automationDao().insertLog(log("log_duplicate", "rule_b", "business_b", "global-idempotency-key"))
            }
            assertSqlConstraint {
                db.automationDao().insertLog(log("log_blank", "rule_b", "business_b", "   "))
            }

            db.openHelper.writableDatabase.query("PRAGMA foreign_key_check").use {
                assertEquals(0, it.count)
            }
            db.openHelper.writableDatabase.query("PRAGMA integrity_check").use {
                assertEquals(true, it.moveToFirst())
                assertEquals("ok", it.getString(0))
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun `opening an existing database installs guards without deleting historical duplicate logs`() = runTest {
        val dbName = "scope_guard_legacy_duplicates.db"
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()
        if (dbFile.exists()) dbFile.delete()

        val legacyDb = Room.databaseBuilder(context, BizChefsDatabase::class.java, dbName)
            .allowMainThreadQueries()
            .build()
        try {
            legacyDb.ownerWorkspaceDao().insertIfAbsent(OwnerWorkspaceEntity("owner_a", "Owner A", 1, 1))
            legacyDb.ownerWorkspaceDao().insertIfAbsent(OwnerWorkspaceEntity("owner_b", "Owner B", 1, 1))
            legacyDb.businessDao().upsert(business("business_a", "owner_a"))
            legacyDb.businessDao().upsert(business("business_empty_transfer", "owner_a"))
            // Simulate the older conditional trigger already installed on existing v3 databases.
            legacyDb.openHelper.writableDatabase.execSQL(
                """
                CREATE TRIGGER trg_businesses_owner_change_scope_guard
                BEFORE UPDATE OF ownerId ON businesses
                FOR EACH ROW
                WHEN EXISTS (
                    SELECT 1 FROM ai_agents a
                    WHERE a.businessId = OLD.id AND a.ownerId IS NOT NEW.ownerId
                )
                BEGIN
                    SELECT RAISE(ABORT, 'Business ownership cannot change while agent-scoped records belong to another owner');
                END
                """.trimIndent()
            )
            legacyDb.automationDao().upsertRule(rule("rule_a", "business_a"))
            // Simulate historical rows written before the runtime idempotency guard existed.
            legacyDb.automationDao().insertLog(log("legacy_log_1", "rule_a", "business_a", "legacy-duplicate-key"))
            legacyDb.automationDao().insertLog(log("legacy_log_2", "rule_a", "business_a", "legacy-duplicate-key"))
        } finally {
            legacyDb.close()
        }

        val guardedDb = Room.databaseBuilder(context, BizChefsDatabase::class.java, dbName)
            .addCallback(BizChefsDatabase.INTEGRITY_CALLBACK)
            .allowMainThreadQueries()
            .build()
        try {
            val sql = guardedDb.openHelper.writableDatabase
            // Opening an old database must replace the previous conditional owner trigger.
            assertSqlConstraint {
                sql.execSQL("UPDATE businesses SET ownerId = 'owner_b' WHERE id = 'business_empty_transfer'")
            }
            sql.query("SELECT ownerId FROM businesses WHERE id = 'business_empty_transfer'").use {
                assertTrue(it.moveToFirst())
                assertEquals("owner_a", it.getString(0))
            }
            sql.query("SELECT COUNT(*) FROM automation_logs WHERE idempotencyKey = 'legacy-duplicate-key'").use {
                assertTrue(it.moveToFirst())
                assertEquals(2, it.getInt(0))
            }
            assertSqlConstraint {
                guardedDb.automationDao().insertLog(
                    log("new_duplicate", "rule_a", "business_a", "legacy-duplicate-key")
                )
            }
            sql.query("SELECT COUNT(*) FROM automation_logs WHERE idempotencyKey = 'legacy-duplicate-key'").use {
                assertTrue(it.moveToFirst())
                assertEquals(2, it.getInt(0))
            }
        } finally {
            guardedDb.close()
            dbFile.delete()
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
        permissionsCsv = "READ_TASKS,CREATE_TASKS",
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
        ownerId = if (businessId == "business_foreign") "owner_b" else "owner_a"
    )

    private fun approval(id: String, businessId: String?, agentId: String) = ApprovalRequestEntity(
        id = id,
        businessId = businessId,
        agentId = agentId,
        agentName = agentId,
        actionId = "action_$id",
        actionType = "CREATE_TASK",
        summary = "Test approval",
        payloadJson = "{}",
        payloadHash = "test-hash",
        status = "PENDING",
        expiresAt = 10_000,
        createdAt = 1,
        resolvedAt = null,
        resolvedBy = null,
        executionOutcome = null
    )

    private fun message(id: String, businessId: String?, agentId: String) = AssistantMessageEntity(
        id = id,
        conversationKey = "conversation_$id",
        sender = "AI",
        agentId = agentId,
        agentName = agentId,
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
        ownerId = if (businessId == "business_foreign") "owner_b" else "owner_a"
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
        ownerId = if (businessId == "business_foreign") "owner_b" else "owner_a"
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
        ownerId = if (businessId == "business_foreign") "owner_b" else "owner_a"
    )

    private suspend fun assertSqlConstraint(block: suspend () -> Unit) {
        try {
            block()
            fail("Expected SQLite to reject the invalid relationship.")
        } catch (_: SQLiteConstraintException) {
            // Expected: the database-level invariant rejected the write.
        }
    }
}
