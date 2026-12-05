package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        OwnerWorkspaceEntity::class,
        BusinessEntity::class,
        BusinessMemberEntity::class,
        AiAgentEntity::class,
        BusinessTaskEntity::class,
        ApprovalRequestEntity::class,
        FinancialRecordEntity::class,
        NotificationEntity::class,
        AuditEventEntity::class,
        AutomationRuleEntity::class,
        AutomationLogEntity::class,
        ChannelConfigEntity::class,
        AssistantMessageEntity::class,
        LegacyQuarantineEntity::class
    ],
    version = 4,
    exportSchema = true
)
abstract class BizChefsDatabase : RoomDatabase() {
    abstract fun ownerWorkspaceDao(): OwnerWorkspaceDao
    abstract fun businessDao(): BusinessDao
    abstract fun businessMemberDao(): BusinessMemberDao
    abstract fun aiAgentDao(): AiAgentDao
    abstract fun businessTaskDao(): BusinessTaskDao
    abstract fun approvalRequestDao(): ApprovalRequestDao
    abstract fun financialRecordDao(): FinancialRecordDao
    abstract fun notificationDao(): NotificationDao
    abstract fun auditEventDao(): AuditEventDao
    abstract fun automationDao(): AutomationDao
    abstract fun channelConfigDao(): ChannelConfigDao
    abstract fun assistantMessageDao(): AssistantMessageDao
    abstract fun legacyQuarantineDao(): LegacyQuarantineDao

    companion object {
        /**
         * Runtime invariants not expressible by Room's single-column foreign keys.
         * Installed on create and every open so existing v3 databases receive the guards
         * without destructive table rebuilds or a schema-version change.
         */
        val INTEGRITY_CALLBACK: Callback = object : Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) {
                super.onCreate(db)
                installIntegrityTriggers(db)
            }

            override fun onOpen(db: SupportSQLiteDatabase) {
                super.onOpen(db)
                db.execSQL("PRAGMA foreign_keys = ON")
                installIntegrityTriggers(db)
            }
        }

        private fun installIntegrityTriggers(db: SupportSQLiteDatabase) {
            val triggers = listOf(
                """
                CREATE TRIGGER IF NOT EXISTS trg_ai_agents_owner_business_insert
                BEFORE INSERT ON ai_agents
                FOR EACH ROW
                WHEN NEW.businessId IS NOT NULL
                 AND NOT EXISTS (
                    SELECT 1 FROM businesses
                    WHERE id = NEW.businessId AND ownerId = NEW.ownerId
                 )
                BEGIN
                    SELECT RAISE(ABORT, 'AI agent business must belong to its owner');
                END
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_ai_agents_owner_business_update
                BEFORE UPDATE OF ownerId, businessId ON ai_agents
                FOR EACH ROW
                WHEN NEW.businessId IS NOT NULL
                 AND NOT EXISTS (
                    SELECT 1 FROM businesses
                    WHERE id = NEW.businessId AND ownerId = NEW.ownerId
                 )
                BEGIN
                    SELECT RAISE(ABORT, 'AI agent business must belong to its owner');
                END
                """.trimIndent(),
                """
                DROP TRIGGER IF EXISTS trg_businesses_owner_change_scope_guard
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_businesses_owner_immutable
                BEFORE UPDATE OF ownerId ON businesses
                FOR EACH ROW
                WHEN NEW.ownerId IS NOT OLD.ownerId
                BEGIN
                    SELECT RAISE(ABORT, 'Business ownership is immutable');
                END

                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_business_tasks_agent_scope_insert
                BEFORE INSERT ON business_tasks
                FOR EACH ROW
                WHEN NEW.assignedAgentId IS NOT NULL
                 AND EXISTS (
                    SELECT 1 FROM ai_agents a
                    WHERE a.id = NEW.assignedAgentId
                      AND (
                        (a.businessId IS NOT NULL AND a.businessId IS NOT NEW.businessId)
                        OR (
                            a.businessId IS NULL
                            AND NEW.businessId IS NOT NULL
                            AND NOT EXISTS (
                                SELECT 1 FROM businesses b
                                WHERE b.id = NEW.businessId AND b.ownerId = a.ownerId
                            )
                        )
                      )
                 )
                BEGIN
                    SELECT RAISE(ABORT, 'Task and assigned agent business scopes do not match');
                END
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_business_tasks_agent_scope_update
                BEFORE UPDATE OF businessId, assignedAgentId ON business_tasks
                FOR EACH ROW
                WHEN NEW.assignedAgentId IS NOT NULL
                 AND EXISTS (
                    SELECT 1 FROM ai_agents a
                    WHERE a.id = NEW.assignedAgentId
                      AND (
                        (a.businessId IS NOT NULL AND a.businessId IS NOT NEW.businessId)
                        OR (
                            a.businessId IS NULL
                            AND NEW.businessId IS NOT NULL
                            AND NOT EXISTS (
                                SELECT 1 FROM businesses b
                                WHERE b.id = NEW.businessId AND b.ownerId = a.ownerId
                            )
                        )
                      )
                 )
                BEGIN
                    SELECT RAISE(ABORT, 'Task and assigned agent business scopes do not match');
                END
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_approval_requests_agent_scope_insert
                BEFORE INSERT ON approval_requests
                FOR EACH ROW
                WHEN EXISTS (
                    SELECT 1 FROM ai_agents a
                    WHERE a.id = NEW.agentId
                      AND (
                        (a.businessId IS NOT NULL AND a.businessId IS NOT NEW.businessId)
                        OR (
                            a.businessId IS NULL
                            AND NEW.businessId IS NOT NULL
                            AND NOT EXISTS (
                                SELECT 1 FROM businesses b
                                WHERE b.id = NEW.businessId AND b.ownerId = a.ownerId
                            )
                        )
                      )
                 )
                BEGIN
                    SELECT RAISE(ABORT, 'Approval and agent business scopes do not match');
                END
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_approval_requests_agent_scope_update
                BEFORE UPDATE OF businessId, agentId ON approval_requests
                FOR EACH ROW
                WHEN EXISTS (
                    SELECT 1 FROM ai_agents a
                    WHERE a.id = NEW.agentId
                      AND (
                        (a.businessId IS NOT NULL AND a.businessId IS NOT NEW.businessId)
                        OR (
                            a.businessId IS NULL
                            AND NEW.businessId IS NOT NULL
                            AND NOT EXISTS (
                                SELECT 1 FROM businesses b
                                WHERE b.id = NEW.businessId AND b.ownerId = a.ownerId
                            )
                        )
                      )
                 )
                BEGIN
                    SELECT RAISE(ABORT, 'Approval and agent business scopes do not match');
                END
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_assistant_messages_agent_scope_insert
                BEFORE INSERT ON assistant_messages
                FOR EACH ROW
                WHEN NEW.agentId IS NOT NULL
                 AND EXISTS (
                    SELECT 1 FROM ai_agents a
                    WHERE a.id = NEW.agentId
                      AND (
                        (a.businessId IS NOT NULL AND a.businessId IS NOT NEW.businessId)
                        OR (
                            a.businessId IS NULL
                            AND NEW.businessId IS NOT NULL
                            AND NOT EXISTS (
                                SELECT 1 FROM businesses b
                                WHERE b.id = NEW.businessId AND b.ownerId = a.ownerId
                            )
                        )
                      )
                 )
                BEGIN
                    SELECT RAISE(ABORT, 'Assistant message and agent business scopes do not match');
                END
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_assistant_messages_agent_scope_update
                BEFORE UPDATE OF businessId, agentId ON assistant_messages
                FOR EACH ROW
                WHEN NEW.agentId IS NOT NULL
                 AND EXISTS (
                    SELECT 1 FROM ai_agents a
                    WHERE a.id = NEW.agentId
                      AND (
                        (a.businessId IS NOT NULL AND a.businessId IS NOT NEW.businessId)
                        OR (
                            a.businessId IS NULL
                            AND NEW.businessId IS NOT NULL
                            AND NOT EXISTS (
                                SELECT 1 FROM businesses b
                                WHERE b.id = NEW.businessId AND b.ownerId = a.ownerId
                            )
                        )
                      )
                 )
                BEGIN
                    SELECT RAISE(ABORT, 'Assistant message and agent business scopes do not match');
                END
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_businesses_supported_currency_insert
                BEFORE INSERT ON businesses
                FOR EACH ROW
                WHEN NEW.currency NOT IN ('USD', 'EGP', 'AED', 'SAR', 'EUR', 'GBP', 'KWD', 'JPY')
                BEGIN
                    SELECT RAISE(ABORT, 'Business currency must have an explicitly supported minor-unit definition');
                END
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_businesses_supported_currency_update
                BEFORE UPDATE OF currency ON businesses
                FOR EACH ROW
                WHEN NEW.currency IS NOT OLD.currency
                 AND NEW.currency NOT IN ('USD', 'EGP', 'AED', 'SAR', 'EUR', 'GBP', 'KWD', 'JPY')
                BEGIN
                    SELECT RAISE(ABORT, 'Business currency must have an explicitly supported minor-unit definition');
                END
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_financial_records_value_insert
                BEFORE INSERT ON financial_records
                FOR EACH ROW
                WHEN NEW.amountCents <= 0
                  OR NEW.amountCents > 9999999999999
                  OR NEW.entryType NOT IN ('REVENUE', 'EXPENSE', 'INVOICE')
                  OR NEW.currency NOT IN ('USD', 'EGP', 'AED', 'SAR', 'EUR', 'GBP', 'KWD', 'JPY')
                BEGIN
                    SELECT RAISE(ABORT, 'Financial record amount or entry type is invalid');
                END
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_businesses_currency_update
                BEFORE UPDATE OF currency ON businesses
                FOR EACH ROW
                WHEN EXISTS (
                    SELECT 1 FROM financial_records f
                    WHERE f.businessId = OLD.id AND f.currency IS NOT NEW.currency
                )
                BEGIN
                    SELECT RAISE(ABORT, 'Business currency cannot change while ledger rows use another currency');
                END
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_financial_records_append_only_update
                BEFORE UPDATE ON financial_records
                FOR EACH ROW
                BEGIN
                    SELECT RAISE(ABORT, 'Financial records are append-only');
                END
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_financial_records_append_only_delete
                BEFORE DELETE ON financial_records
                FOR EACH ROW
                BEGIN
                    SELECT RAISE(ABORT, 'Financial records are append-only');
                END
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_audit_events_append_only_update
                BEFORE UPDATE ON audit_events
                FOR EACH ROW
                BEGIN
                    SELECT RAISE(ABORT, 'Audit events are append-only');
                END
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_audit_events_append_only_delete
                BEFORE DELETE ON audit_events
                FOR EACH ROW
                BEGIN
                    SELECT RAISE(ABORT, 'Audit events are append-only');
                END
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_financial_records_currency_insert
                BEFORE INSERT ON financial_records
                FOR EACH ROW
                WHEN NOT EXISTS (
                    SELECT 1 FROM businesses b
                    WHERE b.id = NEW.businessId AND b.currency = NEW.currency
                )
                BEGIN
                    SELECT RAISE(ABORT, 'Financial record currency must match its business');
                END
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_financial_records_currency_update
                BEFORE UPDATE OF businessId, currency ON financial_records
                FOR EACH ROW
                WHEN NOT EXISTS (
                    SELECT 1 FROM businesses b
                    WHERE b.id = NEW.businessId AND b.currency = NEW.currency
                )
                BEGIN
                    SELECT RAISE(ABORT, 'Financial record currency must match its business');
                END
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_automation_logs_rule_scope_insert
                BEFORE INSERT ON automation_logs
                FOR EACH ROW
                WHEN EXISTS (
                    SELECT 1 FROM automation_rules r
                    WHERE r.id = NEW.ruleId
                      AND r.businessId IS NOT NEW.businessId
                 )
                BEGIN
                    SELECT RAISE(ABORT, 'Automation log business must match its rule');
                END
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_automation_logs_rule_scope_update
                BEFORE UPDATE OF businessId, ruleId ON automation_logs
                FOR EACH ROW
                WHEN EXISTS (
                    SELECT 1 FROM automation_rules r
                    WHERE r.id = NEW.ruleId
                      AND r.businessId IS NOT NEW.businessId
                 )
                BEGIN
                    SELECT RAISE(ABORT, 'Automation log business must match its rule');
                END
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_automation_rules_preserve_logs_delete
                BEFORE DELETE ON automation_rules
                FOR EACH ROW
                WHEN EXISTS (
                    SELECT 1 FROM automation_logs WHERE ruleId = OLD.id
                )
                BEGIN
                    SELECT RAISE(ABORT, 'Automation rules with execution history cannot be deleted');
                END
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_automation_logs_append_only_update
                BEFORE UPDATE ON automation_logs
                FOR EACH ROW
                BEGIN
                    SELECT RAISE(ABORT, 'Automation logs are append-only');
                END
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_automation_logs_append_only_delete
                BEFORE DELETE ON automation_logs
                FOR EACH ROW
                BEGIN
                    SELECT RAISE(ABORT, 'Automation logs are append-only');
                END
                """.trimIndent(),
                """
                DROP TRIGGER IF EXISTS trg_automation_logs_idempotency_insert
                """.trimIndent(),
                """
                DROP TRIGGER IF EXISTS trg_automation_logs_idempotency_update
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_automation_logs_idempotency_insert
                BEFORE INSERT ON automation_logs
                FOR EACH ROW
                WHEN TRIM(NEW.idempotencyKey) = ''
                  OR EXISTS (
                    SELECT 1 FROM automation_logs
                    WHERE idempotencyKey = NEW.idempotencyKey
                      AND ownerId = NEW.ownerId
                  )
                BEGIN
                    SELECT RAISE(ABORT, 'Automation idempotency key must be nonblank and unique within its owner');
                END
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_automation_logs_idempotency_update
                BEFORE UPDATE OF idempotencyKey, ownerId ON automation_logs
                FOR EACH ROW
                WHEN TRIM(NEW.idempotencyKey) = ''
                  OR EXISTS (
                    SELECT 1 FROM automation_logs
                    WHERE idempotencyKey = NEW.idempotencyKey
                      AND ownerId = NEW.ownerId
                      AND id != OLD.id
                  )
                BEGIN
                    SELECT RAISE(ABORT, 'Automation idempotency key must be nonblank and unique within its owner');
                END
                """.trimIndent()
            )
            triggers.forEach(db::execSQL)
            val ownerAttributionTriggers = listOf(
                """
                CREATE TRIGGER IF NOT EXISTS trg_business_tasks_owner_guard_insert
                BEFORE INSERT ON business_tasks
                FOR EACH ROW
                WHEN NEW.ownerId IS NULL OR NOT EXISTS (SELECT 1 FROM owner_workspaces WHERE ownerId = NEW.ownerId) OR (NEW.businessId IS NOT NULL AND NOT EXISTS (SELECT 1 FROM businesses b WHERE b.id = NEW.businessId AND b.ownerId = NEW.ownerId)) OR (NEW.assignedAgentId IS NOT NULL AND NOT EXISTS (SELECT 1 FROM ai_agents a WHERE a.id = NEW.assignedAgentId AND a.ownerId = NEW.ownerId AND (a.businessId IS NULL OR a.businessId = NEW.businessId)))
                BEGIN
                    SELECT RAISE(ABORT, 'business_tasks owner attribution is missing or inconsistent');
                END
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_business_tasks_owner_guard_update
                BEFORE UPDATE OF ownerId, businessId, assignedAgentId ON business_tasks
                FOR EACH ROW
                WHEN NEW.ownerId IS NOT OLD.ownerId OR (NEW.ownerId IS NULL OR NOT EXISTS (SELECT 1 FROM owner_workspaces WHERE ownerId = NEW.ownerId) OR (NEW.businessId IS NOT NULL AND NOT EXISTS (SELECT 1 FROM businesses b WHERE b.id = NEW.businessId AND b.ownerId = NEW.ownerId)) OR (NEW.assignedAgentId IS NOT NULL AND NOT EXISTS (SELECT 1 FROM ai_agents a WHERE a.id = NEW.assignedAgentId AND a.ownerId = NEW.ownerId AND (a.businessId IS NULL OR a.businessId = NEW.businessId))))
                BEGIN
                    SELECT RAISE(ABORT, 'business_tasks ownership is immutable');
                END
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_notifications_owner_guard_insert
                BEFORE INSERT ON notifications
                FOR EACH ROW
                WHEN NEW.ownerId IS NULL OR NOT EXISTS (SELECT 1 FROM owner_workspaces WHERE ownerId = NEW.ownerId) OR (NEW.businessId IS NOT NULL AND NOT EXISTS (SELECT 1 FROM businesses b WHERE b.id = NEW.businessId AND b.ownerId = NEW.ownerId))
                BEGIN
                    SELECT RAISE(ABORT, 'notifications owner attribution is missing or inconsistent');
                END
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_notifications_owner_guard_update
                BEFORE UPDATE OF ownerId, businessId ON notifications
                FOR EACH ROW
                WHEN NEW.ownerId IS NOT OLD.ownerId OR (NEW.ownerId IS NULL OR NOT EXISTS (SELECT 1 FROM owner_workspaces WHERE ownerId = NEW.ownerId) OR (NEW.businessId IS NOT NULL AND NOT EXISTS (SELECT 1 FROM businesses b WHERE b.id = NEW.businessId AND b.ownerId = NEW.ownerId)))
                BEGIN
                    SELECT RAISE(ABORT, 'notifications ownership is immutable');
                END
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_audit_events_owner_guard_insert
                BEFORE INSERT ON audit_events
                FOR EACH ROW
                WHEN NEW.ownerId IS NULL OR NOT EXISTS (SELECT 1 FROM owner_workspaces WHERE ownerId = NEW.ownerId) OR (NEW.businessId IS NOT NULL AND NOT EXISTS (SELECT 1 FROM businesses b WHERE b.id = NEW.businessId AND b.ownerId = NEW.ownerId)) OR (NEW.actorRole = 'OWNER' AND NEW.actorId != NEW.ownerId) OR (NEW.actorRole = 'OPERATOR' AND NOT EXISTS (SELECT 1 FROM ai_agents a WHERE a.id = NEW.actorId AND a.ownerId = NEW.ownerId AND (a.businessId IS NULL OR a.businessId = NEW.businessId)))
                BEGIN
                    SELECT RAISE(ABORT, 'audit_events owner attribution is missing or inconsistent');
                END
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_audit_events_owner_guard_update
                BEFORE UPDATE OF ownerId, actorId, actorRole, businessId ON audit_events
                FOR EACH ROW
                WHEN NEW.ownerId IS NOT OLD.ownerId OR (NEW.ownerId IS NULL OR NOT EXISTS (SELECT 1 FROM owner_workspaces WHERE ownerId = NEW.ownerId) OR (NEW.businessId IS NOT NULL AND NOT EXISTS (SELECT 1 FROM businesses b WHERE b.id = NEW.businessId AND b.ownerId = NEW.ownerId)) OR (NEW.actorRole = 'OWNER' AND NEW.actorId != NEW.ownerId) OR (NEW.actorRole = 'OPERATOR' AND NOT EXISTS (SELECT 1 FROM ai_agents a WHERE a.id = NEW.actorId AND a.ownerId = NEW.ownerId AND (a.businessId IS NULL OR a.businessId = NEW.businessId))))
                BEGIN
                    SELECT RAISE(ABORT, 'audit_events ownership is immutable');
                END
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_automation_rules_owner_guard_insert
                BEFORE INSERT ON automation_rules
                FOR EACH ROW
                WHEN NEW.ownerId IS NULL OR NOT EXISTS (SELECT 1 FROM owner_workspaces WHERE ownerId = NEW.ownerId) OR (NEW.businessId IS NOT NULL AND NOT EXISTS (SELECT 1 FROM businesses b WHERE b.id = NEW.businessId AND b.ownerId = NEW.ownerId))
                BEGIN
                    SELECT RAISE(ABORT, 'automation_rules owner attribution is missing or inconsistent');
                END
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_automation_rules_owner_guard_update
                BEFORE UPDATE OF ownerId, businessId ON automation_rules
                FOR EACH ROW
                WHEN NEW.ownerId IS NOT OLD.ownerId OR (NEW.ownerId IS NULL OR NOT EXISTS (SELECT 1 FROM owner_workspaces WHERE ownerId = NEW.ownerId) OR (NEW.businessId IS NOT NULL AND NOT EXISTS (SELECT 1 FROM businesses b WHERE b.id = NEW.businessId AND b.ownerId = NEW.ownerId)))
                BEGIN
                    SELECT RAISE(ABORT, 'automation_rules ownership is immutable');
                END
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_automation_logs_owner_guard_insert
                BEFORE INSERT ON automation_logs
                FOR EACH ROW
                WHEN NEW.ownerId IS NULL OR NOT EXISTS (SELECT 1 FROM owner_workspaces WHERE ownerId = NEW.ownerId) OR NOT EXISTS (SELECT 1 FROM automation_rules r WHERE r.id = NEW.ruleId AND r.ownerId = NEW.ownerId AND r.businessId IS NEW.businessId) OR (NEW.businessId IS NOT NULL AND NOT EXISTS (SELECT 1 FROM businesses b WHERE b.id = NEW.businessId AND b.ownerId = NEW.ownerId))
                BEGIN
                    SELECT RAISE(ABORT, 'automation_logs owner attribution is missing or inconsistent');
                END
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_automation_logs_owner_guard_update
                BEFORE UPDATE OF ownerId, ruleId, businessId ON automation_logs
                FOR EACH ROW
                WHEN NEW.ownerId IS NOT OLD.ownerId OR (NEW.ownerId IS NULL OR NOT EXISTS (SELECT 1 FROM owner_workspaces WHERE ownerId = NEW.ownerId) OR NOT EXISTS (SELECT 1 FROM automation_rules r WHERE r.id = NEW.ruleId AND r.ownerId = NEW.ownerId AND r.businessId IS NEW.businessId) OR (NEW.businessId IS NOT NULL AND NOT EXISTS (SELECT 1 FROM businesses b WHERE b.id = NEW.businessId AND b.ownerId = NEW.ownerId)))
                BEGIN
                    SELECT RAISE(ABORT, 'automation_logs ownership is immutable');
                END
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_assistant_messages_owner_guard_insert
                BEFORE INSERT ON assistant_messages
                FOR EACH ROW
                WHEN NEW.ownerId IS NULL OR NOT EXISTS (SELECT 1 FROM owner_workspaces WHERE ownerId = NEW.ownerId) OR (NEW.agentId IS NOT NULL AND NOT EXISTS (SELECT 1 FROM ai_agents a WHERE a.id = NEW.agentId AND a.ownerId = NEW.ownerId AND (a.businessId IS NULL OR a.businessId = NEW.businessId))) OR (NEW.businessId IS NOT NULL AND NOT EXISTS (SELECT 1 FROM businesses b WHERE b.id = NEW.businessId AND b.ownerId = NEW.ownerId))
                BEGIN
                    SELECT RAISE(ABORT, 'assistant_messages owner attribution is missing or inconsistent');
                END
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_assistant_messages_owner_guard_update
                BEFORE UPDATE OF ownerId, agentId, businessId ON assistant_messages
                FOR EACH ROW
                WHEN NEW.ownerId IS NOT OLD.ownerId OR (NEW.ownerId IS NULL OR NOT EXISTS (SELECT 1 FROM owner_workspaces WHERE ownerId = NEW.ownerId) OR (NEW.agentId IS NOT NULL AND NOT EXISTS (SELECT 1 FROM ai_agents a WHERE a.id = NEW.agentId AND a.ownerId = NEW.ownerId AND (a.businessId IS NULL OR a.businessId = NEW.businessId))) OR (NEW.businessId IS NOT NULL AND NOT EXISTS (SELECT 1 FROM businesses b WHERE b.id = NEW.businessId AND b.ownerId = NEW.ownerId)))
                BEGIN
                    SELECT RAISE(ABORT, 'assistant_messages ownership is immutable');
                END
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_channel_configs_owner_guard_insert
                BEFORE INSERT ON channel_configs
                FOR EACH ROW
                WHEN NEW.ownerId IS NULL OR NOT EXISTS (SELECT 1 FROM owner_workspaces WHERE ownerId = NEW.ownerId)
                BEGIN
                    SELECT RAISE(ABORT, 'channel_configs owner attribution is missing or inconsistent');
                END
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_channel_configs_owner_guard_update
                BEFORE UPDATE OF ownerId, channelName ON channel_configs
                FOR EACH ROW
                WHEN NEW.ownerId IS NOT OLD.ownerId OR (NEW.ownerId IS NULL OR NOT EXISTS (SELECT 1 FROM owner_workspaces WHERE ownerId = NEW.ownerId))
                BEGIN
                    SELECT RAISE(ABORT, 'channel_configs ownership is immutable');
                END
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_legacy_quarantine_owner_guard_insert
                BEFORE INSERT ON legacy_quarantine
                FOR EACH ROW
                WHEN NEW.ownerId IS NOT NULL AND NOT EXISTS (SELECT 1 FROM owner_workspaces WHERE ownerId = NEW.ownerId)
                BEGIN
                    SELECT RAISE(ABORT, 'Quarantine owner must reference an existing owner');
                END
                """.trimIndent(),
                """
                CREATE TRIGGER IF NOT EXISTS trg_legacy_quarantine_owner_immutable
                BEFORE UPDATE OF ownerId ON legacy_quarantine
                FOR EACH ROW
                WHEN NEW.ownerId IS NOT OLD.ownerId
                BEGIN
                    SELECT RAISE(ABORT, 'Quarantine ownership is immutable');
                END
                """.trimIndent()
            )
            ownerAttributionTriggers.forEach(db::execSQL)
        }

        @Volatile
        private var INSTANCE: BizChefsDatabase? = null

        /**
         * Non-destructive, transaction-safe Room migration from v1 to v2:
         * - Does NOT toggle PRAGMA foreign_keys inside Room's active migration transaction.
         * - Rebuilds tables in strict parent-before-child topological order so every new FK references
         *   an already-rebuilt parent table with matching primary keys and indexes.
         * - Quarantines unrepairable orphan records verbatim in `legacy_quarantine` (zero silent drops,
         *   no fabricated businesses/owners, and no promotion of orphaned business agents to global scope).
         * - Records `REPAIRED_SET_NULL` snapshots in `legacy_quarantine` for nullable SET NULL relations
         *   and appends orphaned context to repaired `audit_events`.
         * - Invalidates unverified migrated `PENDING` approvals to `EXPIRED` with `executionOutcome` and
         *   `LEGACY_PENDING_APPROVAL_EXPIRED` audit trail entries so they can never execute.
         * - Verifies both `PRAGMA foreign_key_check` and `PRAGMA integrity_check` before commit.
         */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // 0. Create legacy_quarantine table + indexes
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `legacy_quarantine` (
                        `id` TEXT NOT NULL,
                        `sourceTable` TEXT NOT NULL,
                        `sourceRowId` TEXT NOT NULL,
                        `missingParentTable` TEXT NOT NULL,
                        `missingParentId` TEXT,
                        `resolution` TEXT NOT NULL,
                        `reason` TEXT NOT NULL,
                        `rawRowPayload` TEXT NOT NULL,
                        `quarantinedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_legacy_quarantine_sourceTable_sourceRowId` ON `legacy_quarantine` (`sourceTable`, `sourceRowId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_legacy_quarantine_resolution` ON `legacy_quarantine` (`resolution`)")

                // 1. Create parent owner_workspaces table and backfill valid non-blank owners from v1 rows
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `owner_workspaces` (
                        `ownerId` TEXT NOT NULL,
                        `ownerName` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`ownerId`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT OR IGNORE INTO `owner_workspaces` (`ownerId`, `ownerName`, `createdAt`, `updatedAt`)
                    SELECT `ownerId`, 'Owner', MIN(`createdAt`), MIN(`createdAt`)
                    FROM `businesses`
                    WHERE `ownerId` IS NOT NULL AND TRIM(`ownerId`) != ''
                    GROUP BY `ownerId`
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT OR IGNORE INTO `owner_workspaces` (`ownerId`, `ownerName`, `createdAt`, `updatedAt`)
                    SELECT `ownerId`, 'Owner', MIN(`createdAt`), MIN(`createdAt`)
                    FROM `ai_agents`
                    WHERE `ownerId` IS NOT NULL AND TRIM(`ownerId`) != ''
                    GROUP BY `ownerId`
                    """.trimIndent()
                )

                // 2. businesses -> quarantine blank ownerId rows, rebuild with RESTRICT FK to owner_workspaces
                db.execSQL(
                    """
                    INSERT INTO `legacy_quarantine` (
                        `id`, `sourceTable`, `sourceRowId`, `missingParentTable`, `missingParentId`,
                        `resolution`, `reason`, `rawRowPayload`, `quarantinedAt`
                    )
                    SELECT
                        'q_biz_' || b.`id`,
                        'businesses',
                        b.`id`,
                        'owner_workspaces',
                        b.`ownerId`,
                        'QUARANTINED',
                        'Business row has blank/missing ownerId and cannot satisfy FK to owner_workspaces without fabricating an owner',
                        'id=' || COALESCE(b.`id`, '<null>') || ';ownerId=' || COALESCE(b.`ownerId`, '<null>') || ';name=' || COALESCE(b.`name`, '<null>') || ';industry=' || COALESCE(b.`industry`, '<null>') || ';currency=' || COALESCE(b.`currency`, '<null>') || ';active=' || COALESCE(b.`active`, 0) || ';createdAt=' || COALESCE(b.`createdAt`, 0),
                        CAST(strftime('%s', 'now') AS INTEGER) * 1000
                    FROM `businesses` b
                    WHERE b.`ownerId` IS NULL OR TRIM(b.`ownerId`) = ''
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `businesses_new` (
                        `id` TEXT NOT NULL,
                        `ownerId` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `industry` TEXT NOT NULL,
                        `currency` TEXT NOT NULL,
                        `description` TEXT NOT NULL,
                        `active` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`ownerId`) REFERENCES `owner_workspaces`(`ownerId`) ON UPDATE CASCADE ON DELETE RESTRICT
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO `businesses_new` (`id`, `ownerId`, `name`, `industry`, `currency`, `description`, `active`, `createdAt`)
                    SELECT `id`, `ownerId`, `name`, `industry`, `currency`, `description`, `active`, `createdAt`
                    FROM `businesses`
                    WHERE `ownerId` IN (SELECT `ownerId` FROM `owner_workspaces`)
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `businesses`")
                db.execSQL("ALTER TABLE `businesses_new` RENAME TO `businesses`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_businesses_ownerId` ON `businesses` (`ownerId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_businesses_ownerId_name` ON `businesses` (`ownerId`, `name`)")

                // 3. business_members -> quarantine orphans referencing missing businesses, copy valid rows
                db.execSQL(
                    """
                    INSERT INTO `legacy_quarantine` (
                        `id`, `sourceTable`, `sourceRowId`, `missingParentTable`, `missingParentId`,
                        `resolution`, `reason`, `rawRowPayload`, `quarantinedAt`
                    )
                    SELECT
                        'q_mem_' || m.`id`,
                        'business_members',
                        m.`id`,
                        'businesses',
                        m.`businessId`,
                        'QUARANTINED',
                        'Orphaned business_members row references missing parent businessId',
                        'id=' || COALESCE(m.`id`, '<null>') || ';businessId=' || COALESCE(m.`businessId`, '<null>') || ';fullName=' || COALESCE(m.`fullName`, '<null>') || ';email=' || COALESCE(m.`email`, '<null>') || ';role=' || COALESCE(m.`role`, '<null>') || ';addedAt=' || COALESCE(m.`addedAt`, 0),
                        CAST(strftime('%s', 'now') AS INTEGER) * 1000
                    FROM `business_members` m
                    WHERE m.`businessId` IS NULL OR m.`businessId` NOT IN (SELECT `id` FROM `businesses`)
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `business_members_new` (
                        `id` TEXT NOT NULL,
                        `businessId` TEXT NOT NULL,
                        `fullName` TEXT NOT NULL,
                        `email` TEXT NOT NULL,
                        `role` TEXT NOT NULL,
                        `canApproveAgentActions` INTEGER NOT NULL,
                        `addedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`businessId`) REFERENCES `businesses`(`id`) ON UPDATE CASCADE ON DELETE RESTRICT
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO `business_members_new` (`id`, `businessId`, `fullName`, `email`, `role`, `canApproveAgentActions`, `addedAt`)
                    SELECT m.`id`, m.`businessId`, m.`fullName`, m.`email`, m.`role`, m.`canApproveAgentActions`, m.`addedAt`
                    FROM `business_members` m
                    WHERE m.`businessId` IN (SELECT `id` FROM `businesses`)
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `business_members`")
                db.execSQL("ALTER TABLE `business_members_new` RENAME TO `business_members`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_business_members_businessId` ON `business_members` (`businessId`)")

                // 4. ai_agents -> NEVER promote orphaned business-scoped agent to global (businessId=NULL); quarantine invalid FK rows
                db.execSQL(
                    """
                    INSERT INTO `legacy_quarantine` (
                        `id`, `sourceTable`, `sourceRowId`, `missingParentTable`, `missingParentId`,
                        `resolution`, `reason`, `rawRowPayload`, `quarantinedAt`
                    )
                    SELECT
                        'q_ag_' || ag.`id`,
                        'ai_agents',
                        ag.`id`,
                        CASE
                            WHEN ag.`ownerId` IS NULL OR ag.`ownerId` NOT IN (SELECT `ownerId` FROM `owner_workspaces`) THEN 'owner_workspaces'
                            ELSE 'businesses'
                        END,
                        CASE
                            WHEN ag.`ownerId` IS NULL OR ag.`ownerId` NOT IN (SELECT `ownerId` FROM `owner_workspaces`) THEN ag.`ownerId`
                            ELSE ag.`businessId`
                        END,
                        'QUARANTINED',
                        CASE
                            WHEN ag.`ownerId` IS NULL OR ag.`ownerId` NOT IN (SELECT `ownerId` FROM `owner_workspaces`)
                                THEN 'Agent row has missing/blank ownerId'
                            ELSE 'Orphaned business-scoped agent quarantined instead of promoting to global Personal Operator (businessId=NULL)'
                        END,
                        'id=' || COALESCE(ag.`id`, '<null>') || ';ownerId=' || COALESCE(ag.`ownerId`, '<null>') || ';businessId=' || COALESCE(ag.`businessId`, '<null>') || ';name=' || COALESCE(ag.`name`, '<null>') || ';role=' || COALESCE(ag.`role`, '<null>') || ';permissionsCsv=' || COALESCE(ag.`permissionsCsv`, '<null>') || ';status=' || COALESCE(ag.`status`, '<null>') || ';createdAt=' || COALESCE(ag.`createdAt`, 0),
                        CAST(strftime('%s', 'now') AS INTEGER) * 1000
                    FROM `ai_agents` ag
                    WHERE ag.`ownerId` IS NULL
                       OR ag.`ownerId` NOT IN (SELECT `ownerId` FROM `owner_workspaces`)
                       OR (ag.`businessId` IS NOT NULL AND ag.`businessId` NOT IN (SELECT `id` FROM `businesses`))
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `ai_agents_new` (
                        `id` TEXT NOT NULL,
                        `ownerId` TEXT NOT NULL,
                        `businessId` TEXT,
                        `name` TEXT NOT NULL,
                        `role` TEXT NOT NULL,
                        `responsibilities` TEXT NOT NULL,
                        `permissionsCsv` TEXT NOT NULL,
                        `requireOwnerApproval` INTEGER NOT NULL,
                        `status` TEXT NOT NULL,
                        `lastActiveAt` INTEGER,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`ownerId`) REFERENCES `owner_workspaces`(`ownerId`) ON UPDATE CASCADE ON DELETE RESTRICT,
                        FOREIGN KEY(`businessId`) REFERENCES `businesses`(`id`) ON UPDATE CASCADE ON DELETE RESTRICT
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO `ai_agents_new` (`id`, `ownerId`, `businessId`, `name`, `role`, `responsibilities`, `permissionsCsv`, `requireOwnerApproval`, `status`, `lastActiveAt`, `createdAt`)
                    SELECT `id`, `ownerId`, `businessId`, `name`, `role`, `responsibilities`, `permissionsCsv`, `requireOwnerApproval`, `status`, `lastActiveAt`, `createdAt`
                    FROM `ai_agents`
                    WHERE `ownerId` IN (SELECT `ownerId` FROM `owner_workspaces`)
                      AND (`businessId` IS NULL OR `businessId` IN (SELECT `id` FROM `businesses`))
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `ai_agents`")
                db.execSQL("ALTER TABLE `ai_agents_new` RENAME TO `ai_agents`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_ai_agents_ownerId` ON `ai_agents` (`ownerId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_ai_agents_businessId` ON `ai_agents` (`businessId`)")

                // 5. business_tasks -> quarantine orphaned businessId (no silent scope mutation); record REPAIRED_SET_NULL for missing assignedAgentId (SET NULL policy)
                db.execSQL(
                    """
                    INSERT INTO `legacy_quarantine` (
                        `id`, `sourceTable`, `sourceRowId`, `missingParentTable`, `missingParentId`,
                        `resolution`, `reason`, `rawRowPayload`, `quarantinedAt`
                    )
                    SELECT
                        'q_tsk_biz_' || t.`id`,
                        'business_tasks',
                        t.`id`,
                        'businesses',
                        t.`businessId`,
                        'QUARANTINED',
                        'Orphaned business task references missing businessId; quarantined without moving to owner personal scope',
                        'id=' || COALESCE(t.`id`, '<null>') || ';businessId=' || COALESCE(t.`businessId`, '<null>') || ';assignedAgentId=' || COALESCE(t.`assignedAgentId`, '<null>') || ';title=' || COALESCE(t.`title`, '<null>') || ';status=' || COALESCE(t.`status`, '<null>') || ';priority=' || COALESCE(t.`priority`, '<null>') || ';createdAt=' || COALESCE(t.`createdAt`, 0),
                        CAST(strftime('%s', 'now') AS INTEGER) * 1000
                    FROM `business_tasks` t
                    WHERE t.`businessId` IS NOT NULL AND t.`businessId` NOT IN (SELECT `id` FROM `businesses`)
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO `legacy_quarantine` (
                        `id`, `sourceTable`, `sourceRowId`, `missingParentTable`, `missingParentId`,
                        `resolution`, `reason`, `rawRowPayload`, `quarantinedAt`
                    )
                    SELECT
                        'q_tsk_ag_' || t.`id`,
                        'business_tasks',
                        t.`id`,
                        'ai_agents',
                        t.`assignedAgentId`,
                        'REPAIRED_SET_NULL',
                        'Task assignedAgentId referenced missing/quarantined agent; cleared to NULL per SET NULL policy while preserving task',
                        'id=' || COALESCE(t.`id`, '<null>') || ';businessId=' || COALESCE(t.`businessId`, '<null>') || ';assignedAgentId=' || COALESCE(t.`assignedAgentId`, '<null>') || ';title=' || COALESCE(t.`title`, '<null>') || ';status=' || COALESCE(t.`status`, '<null>'),
                        CAST(strftime('%s', 'now') AS INTEGER) * 1000
                    FROM `business_tasks` t
                    WHERE (t.`businessId` IS NULL OR t.`businessId` IN (SELECT `id` FROM `businesses`))
                      AND t.`assignedAgentId` IS NOT NULL
                      AND t.`assignedAgentId` NOT IN (SELECT `id` FROM `ai_agents`)
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `business_tasks_new` (
                        `id` TEXT NOT NULL,
                        `businessId` TEXT,
                        `assignedAgentId` TEXT,
                        `title` TEXT NOT NULL,
                        `notes` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `priority` TEXT NOT NULL,
                        `dueAt` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`businessId`) REFERENCES `businesses`(`id`) ON UPDATE CASCADE ON DELETE RESTRICT,
                        FOREIGN KEY(`assignedAgentId`) REFERENCES `ai_agents`(`id`) ON UPDATE CASCADE ON DELETE SET NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO `business_tasks_new` (`id`, `businessId`, `assignedAgentId`, `title`, `notes`, `status`, `priority`, `dueAt`, `createdAt`)
                    SELECT `id`, `businessId`,
                        CASE WHEN `assignedAgentId` IN (SELECT `id` FROM `ai_agents`) THEN `assignedAgentId` ELSE NULL END,
                        `title`, `notes`, `status`, `priority`, `dueAt`, `createdAt`
                    FROM `business_tasks`
                    WHERE `businessId` IS NULL OR `businessId` IN (SELECT `id` FROM `businesses`)
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `business_tasks`")
                db.execSQL("ALTER TABLE `business_tasks_new` RENAME TO `business_tasks`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_business_tasks_businessId_status` ON `business_tasks` (`businessId`, `status`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_business_tasks_assignedAgentId` ON `business_tasks` (`assignedAgentId`)")

                // 6. approval_requests -> quarantine orphaned rows; expire unverified legacy PENDING approvals (never executable)
                db.execSQL(
                    """
                    INSERT INTO `legacy_quarantine` (
                        `id`, `sourceTable`, `sourceRowId`, `missingParentTable`, `missingParentId`,
                        `resolution`, `reason`, `rawRowPayload`, `quarantinedAt`
                    )
                    SELECT
                        'q_apr_' || a.`id`,
                        'approval_requests',
                        a.`id`,
                        CASE
                            WHEN (a.`businessId` IS NOT NULL AND a.`businessId` NOT IN (SELECT `id` FROM `businesses`))
                             AND (a.`agentId` IS NULL OR a.`agentId` NOT IN (SELECT `id` FROM `ai_agents`))
                                THEN 'businesses,ai_agents'
                            WHEN a.`businessId` IS NOT NULL AND a.`businessId` NOT IN (SELECT `id` FROM `businesses`)
                                THEN 'businesses'
                            ELSE 'ai_agents'
                        END,
                        CASE
                            WHEN a.`businessId` IS NOT NULL AND a.`businessId` NOT IN (SELECT `id` FROM `businesses`)
                                THEN a.`businessId`
                            ELSE a.`agentId`
                        END,
                        'QUARANTINED',
                        'Orphaned approval request references missing parent business or AI agent',
                        'id=' || COALESCE(a.`id`, '<null>') || ';businessId=' || COALESCE(a.`businessId`, '<null>') || ';agentId=' || COALESCE(a.`agentId`, '<null>') || ';actionType=' || COALESCE(a.`actionType`, '<null>') || ';status=' || COALESCE(a.`status`, '<null>') || ';summary=' || COALESCE(a.`summary`, '<null>') || ';payloadJson=' || COALESCE(a.`payloadJson`, '<null>') || ';createdAt=' || COALESCE(a.`createdAt`, 0),
                        CAST(strftime('%s', 'now') AS INTEGER) * 1000
                    FROM `approval_requests` a
                    WHERE (a.`businessId` IS NOT NULL AND a.`businessId` NOT IN (SELECT `id` FROM `businesses`))
                       OR a.`agentId` IS NULL
                       OR a.`agentId` NOT IN (SELECT `id` FROM `ai_agents`)
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `approval_requests_new` (
                        `id` TEXT NOT NULL,
                        `businessId` TEXT,
                        `agentId` TEXT NOT NULL,
                        `agentName` TEXT NOT NULL,
                        `actionId` TEXT NOT NULL,
                        `actionType` TEXT NOT NULL,
                        `summary` TEXT NOT NULL,
                        `payloadJson` TEXT NOT NULL,
                        `payloadHash` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `expiresAt` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `resolvedAt` INTEGER,
                        `resolvedBy` TEXT,
                        `executionOutcome` TEXT,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`businessId`) REFERENCES `businesses`(`id`) ON UPDATE CASCADE ON DELETE RESTRICT,
                        FOREIGN KEY(`agentId`) REFERENCES `ai_agents`(`id`) ON UPDATE CASCADE ON DELETE RESTRICT
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO `approval_requests_new` (
                        `id`, `businessId`, `agentId`, `agentName`, `actionId`, `actionType`,
                        `summary`, `payloadJson`, `payloadHash`, `status`, `expiresAt`,
                        `createdAt`, `resolvedAt`, `resolvedBy`, `executionOutcome`
                    )
                    SELECT a.`id`, a.`businessId`, a.`agentId`, a.`agentName`,
                        'legacy_act_' || a.`id`,
                        a.`actionType`, a.`summary`, a.`payloadJson`,
                        'legacy_unhashed_' || a.`id`,
                        CASE WHEN a.`status` = 'PENDING' THEN 'EXPIRED' ELSE a.`status` END,
                        a.`createdAt`,
                        a.`createdAt`,
                        CASE WHEN a.`status` = 'PENDING' THEN COALESCE(a.`resolvedAt`, a.`createdAt`) ELSE a.`resolvedAt` END,
                        CASE WHEN a.`status` = 'PENDING' THEN 'system_migration_1_2' ELSE 'legacy_v1' END,
                        CASE WHEN a.`status` = 'PENDING' THEN 'MIGRATION_INVALIDATED_UNVERIFIED_LEGACY' ELSE 'LEGACY_HISTORICAL_' || a.`status` END
                    FROM `approval_requests` a
                    WHERE (a.`businessId` IS NULL OR a.`businessId` IN (SELECT `id` FROM `businesses`))
                      AND a.`agentId` IN (SELECT `id` FROM `ai_agents`)
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `approval_requests`")
                db.execSQL("ALTER TABLE `approval_requests_new` RENAME TO `approval_requests`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_approval_requests_businessId_status` ON `approval_requests` (`businessId`, `status`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_approval_requests_agentId` ON `approval_requests` (`agentId`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_approval_requests_actionId` ON `approval_requests` (`actionId`)")

                // 7. financial_records -> quarantine orphaned records without inventing parent businesses; copy valid rows
                db.execSQL(
                    """
                    INSERT INTO `legacy_quarantine` (
                        `id`, `sourceTable`, `sourceRowId`, `missingParentTable`, `missingParentId`,
                        `resolution`, `reason`, `rawRowPayload`, `quarantinedAt`
                    )
                    SELECT
                        'q_fin_' || f.`id`,
                        'financial_records',
                        f.`id`,
                        'businesses',
                        f.`businessId`,
                        'QUARANTINED',
                        'Orphaned financial_records row references missing parent businessId; preserved intact in quarantine',
                        'id=' || COALESCE(f.`id`, '<null>') || ';businessId=' || COALESCE(f.`businessId`, '<null>') || ';entryType=' || COALESCE(f.`entryType`, '<null>') || ';title=' || COALESCE(f.`title`, '<null>') || ';amountCents=' || COALESCE(f.`amountCents`, 0) || ';currency=' || COALESCE(f.`currency`, '<null>') || ';verifiedSource=' || COALESCE(f.`verifiedSource`, '<null>') || ';recordedAt=' || COALESCE(f.`recordedAt`, 0),
                        CAST(strftime('%s', 'now') AS INTEGER) * 1000
                    FROM `financial_records` f
                    WHERE f.`businessId` IS NULL OR f.`businessId` NOT IN (SELECT `id` FROM `businesses`)
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `financial_records_new` (
                        `id` TEXT NOT NULL,
                        `businessId` TEXT NOT NULL,
                        `entryType` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `amountCents` INTEGER NOT NULL,
                        `currency` TEXT NOT NULL,
                        `verifiedSource` TEXT NOT NULL,
                        `recordedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`businessId`) REFERENCES `businesses`(`id`) ON UPDATE CASCADE ON DELETE RESTRICT
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO `financial_records_new` (`id`, `businessId`, `entryType`, `title`, `amountCents`, `currency`, `verifiedSource`, `recordedAt`)
                    SELECT f.`id`, f.`businessId`, f.`entryType`, f.`title`, f.`amountCents`, f.`currency`, f.`verifiedSource`, f.`recordedAt`
                    FROM `financial_records` f
                    WHERE f.`businessId` IN (SELECT `id` FROM `businesses`)
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `financial_records`")
                db.execSQL("ALTER TABLE `financial_records_new` RENAME TO `financial_records`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_financial_records_businessId_recordedAt` ON `financial_records` (`businessId`, `recordedAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_financial_records_businessId_currency` ON `financial_records` (`businessId`, `currency`)")

                // 8. notifications -> log REPAIRED_SET_NULL for missing businessId before nulling per SET NULL policy
                db.execSQL(
                    """
                    INSERT INTO `legacy_quarantine` (
                        `id`, `sourceTable`, `sourceRowId`, `missingParentTable`, `missingParentId`,
                        `resolution`, `reason`, `rawRowPayload`, `quarantinedAt`
                    )
                    SELECT
                        'q_ntf_' || n.`id`,
                        'notifications',
                        n.`id`,
                        'businesses',
                        n.`businessId`,
                        'REPAIRED_SET_NULL',
                        'Notification referenced missing businessId; cleared to NULL per SET NULL policy while preserving notification',
                        'id=' || COALESCE(n.`id`, '<null>') || ';businessId=' || COALESCE(n.`businessId`, '<null>') || ';title=' || COALESCE(n.`title`, '<null>') || ';severity=' || COALESCE(n.`severity`, '<null>') || ';createdAt=' || COALESCE(n.`createdAt`, 0),
                        CAST(strftime('%s', 'now') AS INTEGER) * 1000
                    FROM `notifications` n
                    WHERE n.`businessId` IS NOT NULL AND n.`businessId` NOT IN (SELECT `id` FROM `businesses`)
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `notifications_new` (
                        `id` TEXT NOT NULL,
                        `businessId` TEXT,
                        `title` TEXT NOT NULL,
                        `body` TEXT NOT NULL,
                        `severity` TEXT NOT NULL,
                        `isRead` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`businessId`) REFERENCES `businesses`(`id`) ON UPDATE CASCADE ON DELETE SET NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO `notifications_new` (`id`, `businessId`, `title`, `body`, `severity`, `isRead`, `createdAt`)
                    SELECT `id`,
                        CASE WHEN `businessId` IN (SELECT `id` FROM `businesses`) THEN `businessId` ELSE NULL END,
                        `title`, `body`, `severity`, `isRead`, `createdAt`
                    FROM `notifications`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `notifications`")
                db.execSQL("ALTER TABLE `notifications_new` RENAME TO `notifications`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notifications_businessId_isRead_createdAt` ON `notifications` (`businessId`, `isRead`, `createdAt`)")

                // 9. audit_events -> record REPAIRED_SET_NULL + preserve immutable audit trail with orphaned reference annotation; append migration expiration audits
                db.execSQL(
                    """
                    INSERT INTO `legacy_quarantine` (
                        `id`, `sourceTable`, `sourceRowId`, `missingParentTable`, `missingParentId`,
                        `resolution`, `reason`, `rawRowPayload`, `quarantinedAt`
                    )
                    SELECT
                        'q_aud_' || e.`id`,
                        'audit_events',
                        e.`id`,
                        'businesses',
                        e.`businessId`,
                        'REPAIRED_SET_NULL',
                        'Audit event referenced missing businessId; moved to owner scope (NULL) and annotated details to preserve audit continuity',
                        'id=' || COALESCE(e.`id`, '<null>') || ';actorId=' || COALESCE(e.`actorId`, '<null>') || ';businessId=' || COALESCE(e.`businessId`, '<null>') || ';action=' || COALESCE(e.`action`, '<null>') || ';outcome=' || COALESCE(e.`outcome`, '<null>') || ';timestamp=' || COALESCE(e.`timestamp`, 0),
                        CAST(strftime('%s', 'now') AS INTEGER) * 1000
                    FROM `audit_events` e
                    WHERE e.`businessId` IS NOT NULL AND e.`businessId` NOT IN (SELECT `id` FROM `businesses`)
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `audit_events_new` (
                        `id` TEXT NOT NULL,
                        `actorId` TEXT NOT NULL,
                        `actorRole` TEXT NOT NULL,
                        `businessId` TEXT,
                        `action` TEXT NOT NULL,
                        `outcome` TEXT NOT NULL,
                        `details` TEXT NOT NULL,
                        `timestamp` INTEGER NOT NULL,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`businessId`) REFERENCES `businesses`(`id`) ON UPDATE CASCADE ON DELETE RESTRICT
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO `audit_events_new` (`id`, `actorId`, `actorRole`, `businessId`, `action`, `outcome`, `details`, `timestamp`)
                    SELECT `id`, `actorId`, `actorRole`,
                        CASE WHEN `businessId` IN (SELECT `id` FROM `businesses`) THEN `businessId` ELSE NULL END,
                        `action`, `outcome`,
                        CASE
                            WHEN `businessId` IS NOT NULL AND `businessId` NOT IN (SELECT `id` FROM `businesses`)
                                THEN `details` || ' [Orphaned v1 businessId=' || `businessId` || ']'
                            ELSE `details`
                        END,
                        `timestamp`
                    FROM `audit_events`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `audit_events`")
                db.execSQL("ALTER TABLE `audit_events_new` RENAME TO `audit_events`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_audit_events_businessId_timestamp` ON `audit_events` (`businessId`, `timestamp`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_audit_events_actorId_timestamp` ON `audit_events` (`actorId`, `timestamp`)")

                // Record audit event for every migrated legacy PENDING approval invalidated to EXPIRED
                db.execSQL(
                    """
                    INSERT OR IGNORE INTO `audit_events` (`id`, `actorId`, `actorRole`, `businessId`, `action`, `outcome`, `details`, `timestamp`)
                    SELECT
                        'aud_mig_apr_' || a.`id`,
                        COALESCE((SELECT ag.`ownerId` FROM `ai_agents` ag WHERE ag.`id` = a.`agentId`), 'system_migration_1_2'),
                        'OWNER',
                        a.`businessId`,
                        'LEGACY_PENDING_APPROVAL_EXPIRED',
                        'EXPIRED',
                        'Legacy v1 PENDING approval ' || a.`id` || ' expired during v1->v2 migration (unverified actionId/payloadHash)',
                        COALESCE(a.`resolvedAt`, a.`createdAt`)
                    FROM `approval_requests` a
                    WHERE a.`executionOutcome` = 'MIGRATION_INVALIDATED_UNVERIFIED_LEGACY'
                    """.trimIndent()
                )

                // 10. automation_rules -> quarantine orphaned business-scoped rules (never promote to owner-wide)
                db.execSQL(
                    """
                    INSERT INTO `legacy_quarantine` (
                        `id`, `sourceTable`, `sourceRowId`, `missingParentTable`, `missingParentId`,
                        `resolution`, `reason`, `rawRowPayload`, `quarantinedAt`
                    )
                    SELECT
                        'q_auto_' || r.`id`,
                        'automation_rules',
                        r.`id`,
                        'businesses',
                        r.`businessId`,
                        'QUARANTINED',
                        'Orphaned automation rule references missing businessId; quarantined without promoting to global scope',
                        'id=' || COALESCE(r.`id`, '<null>') || ';businessId=' || COALESCE(r.`businessId`, '<null>') || ';name=' || COALESCE(r.`name`, '<null>') || ';trigger=' || COALESCE(r.`trigger`, '<null>') || ';action=' || COALESCE(r.`action`, '<null>') || ';enabled=' || COALESCE(r.`enabled`, 0) || ';createdAt=' || COALESCE(r.`createdAt`, 0),
                        CAST(strftime('%s', 'now') AS INTEGER) * 1000
                    FROM `automation_rules` r
                    WHERE r.`businessId` IS NOT NULL AND r.`businessId` NOT IN (SELECT `id` FROM `businesses`)
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `automation_rules_new` (
                        `id` TEXT NOT NULL,
                        `businessId` TEXT,
                        `name` TEXT NOT NULL,
                        `trigger` TEXT NOT NULL,
                        `conditionText` TEXT NOT NULL,
                        `action` TEXT NOT NULL,
                        `requireApproval` INTEGER NOT NULL,
                        `enabled` INTEGER NOT NULL,
                        `maxRetries` INTEGER NOT NULL,
                        `lastRunAt` INTEGER,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`businessId`) REFERENCES `businesses`(`id`) ON UPDATE CASCADE ON DELETE RESTRICT
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO `automation_rules_new` (`id`, `businessId`, `name`, `trigger`, `conditionText`, `action`, `requireApproval`, `enabled`, `maxRetries`, `lastRunAt`, `createdAt`)
                    SELECT `id`, `businessId`, `name`, `trigger`, `conditionText`, `action`, `requireApproval`, `enabled`, 2, `lastRunAt`, `createdAt`
                    FROM `automation_rules`
                    WHERE `businessId` IS NULL OR `businessId` IN (SELECT `id` FROM `businesses`)
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `automation_rules`")
                db.execSQL("ALTER TABLE `automation_rules_new` RENAME TO `automation_rules`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_automation_rules_businessId_enabled` ON `automation_rules` (`businessId`, `enabled`)")

                // 11. automation_logs -> quarantine orphans referencing missing ruleId or missing businessId
                db.execSQL(
                    """
                    INSERT INTO `legacy_quarantine` (
                        `id`, `sourceTable`, `sourceRowId`, `missingParentTable`, `missingParentId`,
                        `resolution`, `reason`, `rawRowPayload`, `quarantinedAt`
                    )
                    SELECT
                        'q_alog_' || l.`id`,
                        'automation_logs',
                        l.`id`,
                        CASE
                            WHEN (l.`ruleId` IS NULL OR l.`ruleId` NOT IN (SELECT `id` FROM `automation_rules`))
                             AND (l.`businessId` IS NOT NULL AND l.`businessId` NOT IN (SELECT `id` FROM `businesses`))
                                THEN 'automation_rules,businesses'
                            WHEN l.`ruleId` IS NULL OR l.`ruleId` NOT IN (SELECT `id` FROM `automation_rules`)
                                THEN 'automation_rules'
                            ELSE 'businesses'
                        END,
                        CASE
                            WHEN l.`ruleId` IS NULL OR l.`ruleId` NOT IN (SELECT `id` FROM `automation_rules`)
                                THEN l.`ruleId`
                            ELSE l.`businessId`
                        END,
                        'QUARANTINED',
                        'Orphaned automation_logs row references missing ruleId or businessId',
                        'id=' || COALESCE(l.`id`, '<null>') || ';ruleId=' || COALESCE(l.`ruleId`, '<null>') || ';ruleName=' || COALESCE(l.`ruleName`, '<null>') || ';businessId=' || COALESCE(l.`businessId`, '<null>') || ';succeeded=' || COALESCE(l.`succeeded`, 0) || ';message=' || COALESCE(l.`message`, '<null>') || ';timestamp=' || COALESCE(l.`timestamp`, 0),
                        CAST(strftime('%s', 'now') AS INTEGER) * 1000
                    FROM `automation_logs` l
                    WHERE l.`ruleId` IS NULL
                       OR l.`ruleId` NOT IN (SELECT `id` FROM `automation_rules`)
                       OR (l.`businessId` IS NOT NULL AND l.`businessId` NOT IN (SELECT `id` FROM `businesses`))
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `automation_logs_new` (
                        `id` TEXT NOT NULL,
                        `ruleId` TEXT NOT NULL,
                        `ruleName` TEXT NOT NULL,
                        `businessId` TEXT,
                        `idempotencyKey` TEXT NOT NULL,
                        `outcome` TEXT NOT NULL,
                        `attemptCount` INTEGER NOT NULL,
                        `succeeded` INTEGER NOT NULL,
                        `message` TEXT NOT NULL,
                        `timestamp` INTEGER NOT NULL,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`ruleId`) REFERENCES `automation_rules`(`id`) ON UPDATE CASCADE ON DELETE CASCADE,
                        FOREIGN KEY(`businessId`) REFERENCES `businesses`(`id`) ON UPDATE CASCADE ON DELETE RESTRICT
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO `automation_logs_new` (`id`, `ruleId`, `ruleName`, `businessId`, `idempotencyKey`, `outcome`, `attemptCount`, `succeeded`, `message`, `timestamp`)
                    SELECT l.`id`, l.`ruleId`, l.`ruleName`, l.`businessId`,
                        'legacy_idem_' || l.`id`,
                        CASE WHEN l.`succeeded` = 1 THEN 'EXECUTED' ELSE 'FAILED' END,
                        1,
                        l.`succeeded`, l.`message`, l.`timestamp`
                    FROM `automation_logs` l
                    WHERE l.`ruleId` IN (SELECT `id` FROM `automation_rules`)
                      AND (l.`businessId` IS NULL OR l.`businessId` IN (SELECT `id` FROM `businesses`))
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `automation_logs`")
                db.execSQL("ALTER TABLE `automation_logs_new` RENAME TO `automation_logs`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_automation_logs_ruleId_timestamp` ON `automation_logs` (`ruleId`, `timestamp`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_automation_logs_businessId` ON `automation_logs` (`businessId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_automation_logs_idempotencyKey` ON `automation_logs` (`idempotencyKey`)")

                // 12. assistant_messages -> record REPAIRED_SET_NULL if agentId or businessId is missing, then apply SET NULL policy
                db.execSQL(
                    """
                    INSERT INTO `legacy_quarantine` (
                        `id`, `sourceTable`, `sourceRowId`, `missingParentTable`, `missingParentId`,
                        `resolution`, `reason`, `rawRowPayload`, `quarantinedAt`
                    )
                    SELECT
                        'q_msg_' || m.`id`,
                        'assistant_messages',
                        m.`id`,
                        CASE
                            WHEN (m.`agentId` IS NOT NULL AND m.`agentId` NOT IN (SELECT `id` FROM `ai_agents`))
                             AND (m.`businessId` IS NOT NULL AND m.`businessId` NOT IN (SELECT `id` FROM `businesses`))
                                THEN 'ai_agents,businesses'
                            WHEN m.`agentId` IS NOT NULL AND m.`agentId` NOT IN (SELECT `id` FROM `ai_agents`)
                                THEN 'ai_agents'
                            ELSE 'businesses'
                        END,
                        CASE
                            WHEN m.`agentId` IS NOT NULL AND m.`agentId` NOT IN (SELECT `id` FROM `ai_agents`)
                                THEN m.`agentId`
                            ELSE m.`businessId`
                        END,
                        'REPAIRED_SET_NULL',
                        'Assistant message referenced missing agentId or businessId; cleared dangling FK to NULL per SET NULL policy',
                        'id=' || COALESCE(m.`id`, '<null>') || ';conversationKey=' || COALESCE(m.`conversationKey`, '<null>') || ';agentId=' || COALESCE(m.`agentId`, '<null>') || ';businessId=' || COALESCE(m.`businessId`, '<null>') || ';kind=' || COALESCE(m.`kind`, '<null>') || ';createdAt=' || COALESCE(m.`createdAt`, 0),
                        CAST(strftime('%s', 'now') AS INTEGER) * 1000
                    FROM `assistant_messages` m
                    WHERE (m.`agentId` IS NOT NULL AND m.`agentId` NOT IN (SELECT `id` FROM `ai_agents`))
                       OR (m.`businessId` IS NOT NULL AND m.`businessId` NOT IN (SELECT `id` FROM `businesses`))
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `assistant_messages_new` (
                        `id` TEXT NOT NULL,
                        `conversationKey` TEXT NOT NULL,
                        `sender` TEXT NOT NULL,
                        `agentId` TEXT,
                        `agentName` TEXT NOT NULL,
                        `businessId` TEXT,
                        `text` TEXT NOT NULL,
                        `kind` TEXT NOT NULL,
                        `actionId` TEXT,
                        `proposedToolName` TEXT,
                        `proposedToolPayload` TEXT,
                        `payloadHash` TEXT,
                        `approvalId` TEXT,
                        `actionResolved` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`agentId`) REFERENCES `ai_agents`(`id`) ON UPDATE CASCADE ON DELETE SET NULL,
                        FOREIGN KEY(`businessId`) REFERENCES `businesses`(`id`) ON UPDATE CASCADE ON DELETE SET NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO `assistant_messages_new` (
                        `id`, `conversationKey`, `sender`, `agentId`, `agentName`, `businessId`,
                        `text`, `kind`, `actionId`, `proposedToolName`, `proposedToolPayload`,
                        `payloadHash`, `approvalId`, `actionResolved`, `createdAt`
                    )
                    SELECT `id`, `conversationKey`, `sender`,
                        CASE WHEN `agentId` IN (SELECT `id` FROM `ai_agents`) THEN `agentId` ELSE NULL END,
                        `agentName`,
                        CASE WHEN `businessId` IN (SELECT `id` FROM `businesses`) THEN `businessId` ELSE NULL END,
                        `text`, `kind`, NULL, `proposedToolName`, `proposedToolPayload`,
                        NULL, `approvalId`, `actionResolved`, `createdAt`
                    FROM `assistant_messages`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `assistant_messages`")
                db.execSQL("ALTER TABLE `assistant_messages_new` RENAME TO `assistant_messages`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_assistant_messages_conversationKey_createdAt` ON `assistant_messages` (`conversationKey`, `createdAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_assistant_messages_agentId` ON `assistant_messages` (`agentId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_assistant_messages_businessId` ON `assistant_messages` (`businessId`)")

                // Verify foreign key consistency and SQLite structural integrity before transaction commit
                db.query("PRAGMA foreign_key_check").use { cursor ->
                    check(!cursor.moveToFirst()) {
                        "Foreign key integrity check failed during migration 1 -> 2."
                    }
                }
                db.query("PRAGMA integrity_check").use { cursor ->
                    check(cursor.moveToFirst() && cursor.getString(0).equals("ok", ignoreCase = true)) {
                        "SQLite integrity_check failed during migration 1 -> 2."
                    }
                }
            }
        }

        /**
         * Non-destructive upgrade from the previously released Room v2 schema (13 entities)
         * to v3 (14 entities). Existing v2 tables and rows are deliberately untouched.
         */
        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `legacy_quarantine` (
                        `id` TEXT NOT NULL,
                        `sourceTable` TEXT NOT NULL,
                        `sourceRowId` TEXT NOT NULL,
                        `missingParentTable` TEXT NOT NULL,
                        `missingParentId` TEXT,
                        `resolution` TEXT NOT NULL,
                        `reason` TEXT NOT NULL,
                        `rawRowPayload` TEXT NOT NULL,
                        `quarantinedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_legacy_quarantine_sourceTable_sourceRowId` ON `legacy_quarantine` (`sourceTable`, `sourceRowId`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_legacy_quarantine_resolution` ON `legacy_quarantine` (`resolution`)"
                )

                db.query("PRAGMA foreign_key_check").use { cursor ->
                    check(!cursor.moveToFirst()) {
                        "Foreign key integrity check failed during migration 2 -> 3."
                    }
                }
                db.query("PRAGMA integrity_check").use { cursor ->
                    check(cursor.moveToFirst() && cursor.getString(0).equals("ok", ignoreCase = true)) {
                        "SQLite integrity_check failed during migration 2 -> 3."
                    }
                }
            }
        }


        /**
         * Adds explicit, nullable owner attribution to legacy owner-scoped records.
         *
         * This first v4 migration is intentionally conservative: it backfills only where
         * existing relational data proves ownership. Ambiguous/personal legacy rows remain
         * NULL and must remain inaccessible until a later reviewed reconciliation.
         * No rows are deleted and no historical values are rewritten.
         */
        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val tables = listOf(
                    "business_tasks",
                    "notifications",
                    "audit_events",
                    "automation_rules",
                    "automation_logs",
                    "assistant_messages",
                    "legacy_quarantine"
                )
                tables.forEach { table ->
                    db.execSQL("ALTER TABLE `$table` ADD COLUMN `ownerId` TEXT")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_${table}_ownerId` ON `$table` (`ownerId`)")
                }

                // Rebuild globally keyed v3 channel configs. Legacy rows receive stable IDs
                // but remain unattributed (NULL ownerId) and are never adopted by an owner.
                db.execSQL("""
                    CREATE TABLE `channel_configs_new` (
                        `id` TEXT NOT NULL,
                        `ownerId` TEXT,
                        `channelName` TEXT NOT NULL,
                        `configuredAccount` TEXT NOT NULL,
                        `connected` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                """.trimIndent())
                db.execSQL("""
                    INSERT INTO `channel_configs_new`
                        (`id`, `ownerId`, `channelName`, `configuredAccount`, `connected`, `updatedAt`)
                    SELECT 'legacy_channel_' || lower(hex(`channelName`)), NULL, `channelName`,
                           `configuredAccount`, `connected`, `updatedAt`
                    FROM `channel_configs`
                """.trimIndent())
                db.execSQL("DROP TABLE `channel_configs`")
                db.execSQL("ALTER TABLE `channel_configs_new` RENAME TO `channel_configs`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_channel_configs_ownerId` ON `channel_configs` (`ownerId`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_channel_configs_ownerId_channelName` ON `channel_configs` (`ownerId`, `channelName`)")
                db.execSQL("DROP INDEX IF EXISTS `index_automation_logs_idempotencyKey`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_automation_logs_ownerId_idempotencyKey` ON `automation_logs` (`ownerId`, `idempotencyKey`)")

                // Preserve full source snapshots when present parents disagree. These
                // records remain ownerless and are never exposed to an unlocked owner.
                db.execSQL("""
                    INSERT OR IGNORE INTO legacy_quarantine
                        (id, sourceTable, sourceRowId, missingParentTable, missingParentId,
                         resolution, reason, rawRowPayload, quarantinedAt, ownerId)
                    SELECT 'v4_owner_conflict_task_' || t.id, 'business_tasks', t.id,
                           'owner_attribution', COALESCE(t.assignedAgentId, t.businessId),
                           'QUARANTINED', 'Business and assigned-agent ownership/scope conflict',
                           'id=' || t.id || ';businessId=' || COALESCE(t.businessId, '<null>') ||
                           ';assignedAgentId=' || COALESCE(t.assignedAgentId, '<null>') ||
                           ';title=' || t.title || ';notes=' || t.notes || ';status=' || t.status ||
                           ';priority=' || t.priority || ';dueAt=' || t.dueAt || ';createdAt=' || t.createdAt,
                           t.createdAt, NULL
                    FROM business_tasks t
                    JOIN businesses b ON b.id = t.businessId
                    JOIN ai_agents a ON a.id = t.assignedAgentId
                    WHERE b.ownerId != a.ownerId
                       OR (a.businessId IS NOT NULL AND a.businessId != t.businessId)
                """.trimIndent())
                db.execSQL("""
                    INSERT OR IGNORE INTO legacy_quarantine
                        (id, sourceTable, sourceRowId, missingParentTable, missingParentId,
                         resolution, reason, rawRowPayload, quarantinedAt, ownerId)
                    SELECT 'v4_owner_conflict_audit_' || e.id, 'audit_events', e.id,
                           'owner_attribution', e.actorId, 'QUARANTINED',
                           'Audit business and known actor ownership conflict',
                           'id=' || e.id || ';actorId=' || e.actorId || ';actorRole=' || e.actorRole ||
                           ';businessId=' || COALESCE(e.businessId, '<null>') || ';action=' || e.action ||
                           ';outcome=' || e.outcome || ';details=' || e.details || ';timestamp=' || e.timestamp,
                           e.timestamp, NULL
                    FROM audit_events e
                    JOIN businesses b ON b.id = e.businessId
                    WHERE (e.actorRole = 'OWNER'
                           AND e.actorId IN (SELECT ownerId FROM owner_workspaces)
                           AND e.actorId != b.ownerId)
                       OR (e.actorRole = 'OPERATOR'
                           AND e.actorId IN (SELECT id FROM ai_agents)
                           AND (
                               (SELECT ownerId FROM ai_agents WHERE id = e.actorId) != b.ownerId
                               OR ((SELECT businessId FROM ai_agents WHERE id = e.actorId) IS NOT NULL
                                   AND (SELECT businessId FROM ai_agents WHERE id = e.actorId) != e.businessId)
                           ))
                """.trimIndent())
                db.execSQL("""
                    INSERT OR IGNORE INTO legacy_quarantine
                        (id, sourceTable, sourceRowId, missingParentTable, missingParentId,
                         resolution, reason, rawRowPayload, quarantinedAt, ownerId)
                    SELECT 'v4_owner_conflict_log_' || l.id, 'automation_logs', l.id,
                           'owner_attribution', l.ruleId, 'QUARANTINED',
                           'Automation log and referenced rule business/owner scope conflict',
                           'id=' || l.id || ';ruleId=' || l.ruleId || ';ruleName=' || l.ruleName ||
                           ';businessId=' || COALESCE(l.businessId, '<null>') ||
                           ';idempotencyKey=' || l.idempotencyKey || ';outcome=' || l.outcome ||
                           ';attemptCount=' || l.attemptCount || ';succeeded=' || l.succeeded ||
                           ';message=' || l.message || ';timestamp=' || l.timestamp,
                           l.timestamp, NULL
                    FROM automation_logs l
                    JOIN automation_rules r ON r.id = l.ruleId
                    LEFT JOIN businesses b ON b.id = r.businessId
                    WHERE r.businessId IS NOT l.businessId
                       OR (r.businessId IS NOT NULL AND (b.ownerId IS NULL OR r.ownerId != b.ownerId))
                """.trimIndent())
                db.execSQL("""
                    INSERT OR IGNORE INTO legacy_quarantine
                        (id, sourceTable, sourceRowId, missingParentTable, missingParentId,
                         resolution, reason, rawRowPayload, quarantinedAt, ownerId)
                    SELECT 'v4_owner_conflict_message_' || m.id, 'assistant_messages', m.id,
                           'owner_attribution', COALESCE(m.agentId, m.businessId), 'QUARANTINED',
                           'Assistant message agent and business ownership/scope conflict',
                           'id=' || m.id || ';conversationKey=' || m.conversationKey ||
                           ';sender=' || m.sender || ';agentId=' || COALESCE(m.agentId, '<null>') ||
                           ';agentName=' || m.agentName || ';businessId=' || COALESCE(m.businessId, '<null>') ||
                           ';text=' || m.text || ';kind=' || m.kind ||
                           ';actionId=' || COALESCE(m.actionId, '<null>') ||
                           ';proposedToolName=' || COALESCE(m.proposedToolName, '<null>') ||
                           ';proposedToolPayload=' || COALESCE(m.proposedToolPayload, '<null>') ||
                           ';payloadHash=' || COALESCE(m.payloadHash, '<null>') ||
                           ';approvalId=' || COALESCE(m.approvalId, '<null>') ||
                           ';actionResolved=' || m.actionResolved || ';createdAt=' || m.createdAt,
                           m.createdAt, NULL
                    FROM assistant_messages m
                    JOIN ai_agents a ON a.id = m.agentId
                    JOIN businesses b ON b.id = m.businessId
                    WHERE a.ownerId != b.ownerId
                       OR (a.businessId IS NOT NULL AND a.businessId != m.businessId)
                """.trimIndent())

                db.execSQL("""
                    INSERT OR IGNORE INTO legacy_quarantine
                        (id, sourceTable, sourceRowId, missingParentTable, missingParentId,
                         resolution, reason, rawRowPayload, quarantinedAt, ownerId)
                    SELECT 'v4_owner_conflict_personal_task_' || t.id, 'business_tasks', t.id,
                           'owner_attribution', a.id, 'QUARANTINED',
                           'Personal task references a business-scoped agent without its business',
                           'id=' || t.id || ';businessId=<null>;assignedAgentId=' || a.id ||
                           ';title=' || t.title || ';notes=' || t.notes || ';status=' || t.status ||
                           ';priority=' || t.priority || ';dueAt=' || t.dueAt || ';createdAt=' || t.createdAt,
                           t.createdAt, NULL
                    FROM business_tasks t
                    JOIN ai_agents a ON a.id = t.assignedAgentId
                    WHERE t.businessId IS NULL AND a.businessId IS NOT NULL
                """.trimIndent())
                db.execSQL("""
                    INSERT OR IGNORE INTO legacy_quarantine
                        (id, sourceTable, sourceRowId, missingParentTable, missingParentId,
                         resolution, reason, rawRowPayload, quarantinedAt, ownerId)
                    SELECT 'v4_owner_conflict_personal_message_' || m.id, 'assistant_messages', m.id,
                           'owner_attribution', a.id, 'QUARANTINED',
                           'Personal assistant message references a business-scoped agent without its business',
                           'id=' || m.id || ';conversationKey=' || m.conversationKey ||
                           ';sender=' || m.sender || ';agentId=' || a.id ||
                           ';agentName=' || m.agentName || ';businessId=<null>;text=' || m.text ||
                           ';kind=' || m.kind || ';actionId=' || COALESCE(m.actionId, '<null>') ||
                           ';proposedToolName=' || COALESCE(m.proposedToolName, '<null>') ||
                           ';proposedToolPayload=' || COALESCE(m.proposedToolPayload, '<null>') ||
                           ';payloadHash=' || COALESCE(m.payloadHash, '<null>') ||
                           ';approvalId=' || COALESCE(m.approvalId, '<null>') ||
                           ';actionResolved=' || m.actionResolved || ';createdAt=' || m.createdAt,
                           m.createdAt, NULL
                    FROM assistant_messages m
                    JOIN ai_agents a ON a.id = m.agentId
                    WHERE m.businessId IS NULL AND a.businessId IS NOT NULL
                """.trimIndent())
                // Tasks: attribute only when all available parent relationships agree.
                db.execSQL("""
                    UPDATE business_tasks
                    SET ownerId = (
                        SELECT CASE
                            WHEN b.ownerId IS NOT NULL AND a.ownerId IS NOT NULL AND b.ownerId = a.ownerId AND (a.businessId IS NULL OR a.businessId = b.id) THEN b.ownerId
                            WHEN b.ownerId IS NOT NULL AND assignedAgentId IS NULL THEN b.ownerId
                            WHEN b.ownerId IS NULL AND a.ownerId IS NOT NULL AND businessId IS NULL THEN a.ownerId
                            ELSE NULL
                        END
                        FROM businesses b
                        LEFT JOIN ai_agents a ON a.id = business_tasks.assignedAgentId
                        WHERE b.id = business_tasks.businessId
                    )
                    WHERE businessId IS NOT NULL
                """.trimIndent())
                db.execSQL("""
                    UPDATE business_tasks
                    SET ownerId = (
                        SELECT a.ownerId FROM ai_agents a
                        WHERE a.id = business_tasks.assignedAgentId
                          AND a.businessId IS NULL
                    )
                    WHERE businessId IS NULL AND assignedAgentId IS NOT NULL
                """.trimIndent())

                // Notifications and rules: only an extant business proves ownership.
                db.execSQL("""
                    UPDATE notifications SET ownerId = (
                        SELECT ownerId FROM businesses WHERE id = notifications.businessId
                    ) WHERE businessId IS NOT NULL
                """.trimIndent())
                db.execSQL("""
                    UPDATE automation_rules SET ownerId = (
                        SELECT ownerId FROM businesses WHERE id = automation_rules.businessId
                    ) WHERE businessId IS NOT NULL
                """.trimIndent())

                // Audit events: business and actor must agree when both can be resolved.
                db.execSQL("""
                    UPDATE audit_events
                    SET ownerId = CASE
                        WHEN actorRole = 'OWNER' THEN (
                            SELECT w.ownerId FROM owner_workspaces w
                            WHERE w.ownerId = audit_events.actorId
                              AND (audit_events.businessId IS NULL OR EXISTS (
                                  SELECT 1 FROM businesses b
                                  WHERE b.id = audit_events.businessId AND b.ownerId = w.ownerId
                              ))
                        )
                        WHEN actorRole = 'OPERATOR' THEN (
                            SELECT a.ownerId FROM ai_agents a
                            WHERE a.id = audit_events.actorId
                              AND (
                                  (a.businessId IS NULL AND audit_events.businessId IS NULL)
                                  OR (audit_events.businessId IS NOT NULL AND EXISTS (
                                      SELECT 1 FROM businesses b
                                      WHERE b.id = audit_events.businessId
                                        AND b.ownerId = a.ownerId
                                        AND (a.businessId IS NULL OR a.businessId = b.id)
                                  ))
                              )
                        )
                        ELSE NULL
                    END
                    WHERE actorRole IN ('OWNER', 'OPERATOR')
                """.trimIndent())

                db.execSQL("""
                    INSERT OR IGNORE INTO legacy_quarantine
                        (id, sourceTable, sourceRowId, missingParentTable, missingParentId,
                         resolution, reason, rawRowPayload, quarantinedAt, ownerId)
                    SELECT 'v4_owner_conflict_audit_missing_business_' || e.id,
                           'audit_events', e.id, 'owner_attribution', a.businessId,
                           'QUARANTINED',
                           'Business-scoped operator audit event has no matching business relation',
                           'id=' || e.id || ';actorId=' || e.actorId || ';actorRole=' || e.actorRole ||
                           ';businessId=<null>;action=' || e.action || ';outcome=' || e.outcome ||
                           ';details=' || e.details || ';timestamp=' || e.timestamp,
                           e.timestamp, NULL
                    FROM audit_events e
                    JOIN ai_agents a ON a.id = e.actorId
                    WHERE e.actorRole = 'OPERATOR'
                      AND e.businessId IS NULL
                      AND a.businessId IS NOT NULL
                """.trimIndent())

                // Automation logs inherit ownership only when rule/business IDs agree.
                db.execSQL("""
                    UPDATE automation_logs
                    SET ownerId = (
                        SELECT CASE
                            WHEN r.businessId IS NOT NULL
                                 AND r.businessId = automation_logs.businessId
                                 AND r.ownerId = b.ownerId THEN r.ownerId
                            WHEN r.businessId IS NULL
                                 AND automation_logs.businessId IS NULL THEN r.ownerId
                            ELSE NULL
                        END
                        FROM automation_rules r
                        LEFT JOIN businesses b ON b.id = r.businessId
                        WHERE r.id = automation_logs.ruleId
                    )
                    WHERE ruleId IN (SELECT id FROM automation_rules)
                """.trimIndent())

                // Assistant messages: all present agent/business parents must agree.
                db.execSQL("""
                    UPDATE assistant_messages
                    SET ownerId = CASE
                        WHEN agentId IS NOT NULL AND businessId IS NOT NULL THEN (
                            SELECT a.ownerId FROM ai_agents a
                            JOIN businesses b ON b.id = assistant_messages.businessId
                            WHERE a.id = assistant_messages.agentId
                              AND a.ownerId = b.ownerId
                              AND (a.businessId IS NULL OR a.businessId = b.id)
                        )
                        WHEN agentId IS NOT NULL AND businessId IS NULL THEN (
                            SELECT a.ownerId FROM ai_agents a
                            WHERE a.id = assistant_messages.agentId AND a.businessId IS NULL
                        )
                        WHEN agentId IS NULL AND businessId IS NOT NULL THEN (
                            SELECT b.ownerId FROM businesses b WHERE b.id = assistant_messages.businessId
                        )
                        ELSE NULL
                    END
                    WHERE agentId IS NOT NULL OR businessId IS NOT NULL
                """.trimIndent())

                // Quarantine ownership is intentionally not inferred from free-form payload.
                db.query("PRAGMA foreign_key_check").use { cursor ->
                    check(!cursor.moveToFirst()) { "Foreign key integrity check failed during migration 3 -> 4." }
                }
                db.query("PRAGMA integrity_check").use { cursor ->
                    check(cursor.moveToFirst() && cursor.getString(0).equals("ok", ignoreCase = true)) {
                        "SQLite integrity_check failed during migration 3 -> 4."
                    }
                }
            }
        }

        fun getInstance(context: Context): BizChefsDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    BizChefsDatabase::class.java,
                    "bizchefs_one_vault.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .addCallback(INTEGRITY_CALLBACK)
                    .build()
                    .also { INSTANCE = it }
            }
    }
}
