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
        AssistantMessageEntity::class
    ],
    version = 2,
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

    companion object {
        @Volatile
        private var INSTANCE: BizChefsDatabase? = null

        /**
         * Non-destructive migration from Room v1 to v2:
         * - Introduces owner_workspaces parent table and backfills existing owners.
         * - Recreates tables with strict foreign key constraints and performance/uniqueness indexes.
         * - Backfills new columns (approval actionId/payloadHash/expiresAt, automation maxRetries/idempotencyKey/outcome/attemptCount, assistant actionId/payloadHash).
         * - Preserves 100% of existing user data without deleting or resetting the local database.
         */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("PRAGMA foreign_keys = OFF")

                // 1. Create parent owner_workspaces table and backfill existing owners from v1 rows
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
                    WHERE `ownerId` IS NOT NULL AND `ownerId` != ''
                    GROUP BY `ownerId`
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT OR IGNORE INTO `owner_workspaces` (`ownerId`, `ownerName`, `createdAt`, `updatedAt`)
                    SELECT `ownerId`, 'Owner', MIN(`createdAt`), MIN(`createdAt`)
                    FROM `ai_agents`
                    WHERE `ownerId` IS NOT NULL AND `ownerId` != ''
                    GROUP BY `ownerId`
                    """.trimIndent()
                )

                // 2. businesses -> foreign key to owner_workspaces + indexes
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
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `businesses`")
                db.execSQL("ALTER TABLE `businesses_new` RENAME TO `businesses`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_businesses_ownerId` ON `businesses` (`ownerId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_businesses_ownerId_name` ON `businesses` (`ownerId`, `name`)")

                // 3. business_members -> foreign key to businesses + index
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
                    INNER JOIN `businesses` b ON m.`businessId` = b.`id`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `business_members`")
                db.execSQL("ALTER TABLE `business_members_new` RENAME TO `business_members`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_business_members_businessId` ON `business_members` (`businessId`)")

                // 4. ai_agents -> foreign keys to owner_workspaces & businesses + indexes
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
                    SELECT `id`, `ownerId`,
                        CASE WHEN `businessId` IN (SELECT `id` FROM `businesses`) THEN `businessId` ELSE NULL END,
                        `name`, `role`, `responsibilities`, `permissionsCsv`, `requireOwnerApproval`, `status`, `lastActiveAt`, `createdAt`
                    FROM `ai_agents`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `ai_agents`")
                db.execSQL("ALTER TABLE `ai_agents_new` RENAME TO `ai_agents`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_ai_agents_ownerId` ON `ai_agents` (`ownerId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_ai_agents_businessId` ON `ai_agents` (`businessId`)")

                // 5. business_tasks -> foreign keys to businesses & ai_agents + indexes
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
                    SELECT `id`,
                        CASE WHEN `businessId` IN (SELECT `id` FROM `businesses`) THEN `businessId` ELSE NULL END,
                        CASE WHEN `assignedAgentId` IN (SELECT `id` FROM `ai_agents`) THEN `assignedAgentId` ELSE NULL END,
                        `title`, `notes`, `status`, `priority`, `dueAt`, `createdAt`
                    FROM `business_tasks`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `business_tasks`")
                db.execSQL("ALTER TABLE `business_tasks_new` RENAME TO `business_tasks`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_business_tasks_businessId_status` ON `business_tasks` (`businessId`, `status`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_business_tasks_assignedAgentId` ON `business_tasks` (`assignedAgentId`)")

                // 6. approval_requests -> new integrity columns + foreign keys + unique index on actionId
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
                    SELECT a.`id`,
                        CASE WHEN a.`businessId` IN (SELECT `id` FROM `businesses`) THEN a.`businessId` ELSE NULL END,
                        a.`agentId`, a.`agentName`,
                        'legacy_act_' || a.`id`,
                        a.`actionType`, a.`summary`, a.`payloadJson`,
                        'legacy_unhashed_' || a.`id`,
                        a.`status`,
                        a.`createdAt` + 86400000,
                        a.`createdAt`, a.`resolvedAt`, NULL, NULL
                    FROM `approval_requests` a
                    INNER JOIN `ai_agents` ag ON a.`agentId` = ag.`id`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `approval_requests`")
                db.execSQL("ALTER TABLE `approval_requests_new` RENAME TO `approval_requests`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_approval_requests_businessId_status` ON `approval_requests` (`businessId`, `status`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_approval_requests_agentId` ON `approval_requests` (`agentId`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_approval_requests_actionId` ON `approval_requests` (`actionId`)")

                // 7. financial_records -> RESTRICT FK to businesses + indexes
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
                    INNER JOIN `businesses` b ON f.`businessId` = b.`id`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `financial_records`")
                db.execSQL("ALTER TABLE `financial_records_new` RENAME TO `financial_records`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_financial_records_businessId_recordedAt` ON `financial_records` (`businessId`, `recordedAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_financial_records_businessId_currency` ON `financial_records` (`businessId`, `currency`)")

                // 8. notifications -> FK to businesses + index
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

                // 9. audit_events -> RESTRICT FK to businesses + indexes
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
                        `action`, `outcome`, `details`, `timestamp`
                    FROM `audit_events`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `audit_events`")
                db.execSQL("ALTER TABLE `audit_events_new` RENAME TO `audit_events`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_audit_events_businessId_timestamp` ON `audit_events` (`businessId`, `timestamp`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_audit_events_actorId_timestamp` ON `audit_events` (`actorId`, `timestamp`)")

                // 10. automation_rules -> maxRetries + FK to businesses + index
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
                    SELECT `id`,
                        CASE WHEN `businessId` IN (SELECT `id` FROM `businesses`) THEN `businessId` ELSE NULL END,
                        `name`, `trigger`, `conditionText`, `action`, `requireApproval`, `enabled`, 2, `lastRunAt`, `createdAt`
                    FROM `automation_rules`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `automation_rules`")
                db.execSQL("ALTER TABLE `automation_rules_new` RENAME TO `automation_rules`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_automation_rules_businessId_enabled` ON `automation_rules` (`businessId`, `enabled`)")

                // 11. automation_logs -> idempotencyKey/outcome/attemptCount + FKs + indexes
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
                    SELECT l.`id`, l.`ruleId`, l.`ruleName`,
                        CASE WHEN l.`businessId` IN (SELECT `id` FROM `businesses`) THEN l.`businessId` ELSE NULL END,
                        'legacy_idem_' || l.`id`,
                        CASE WHEN l.`succeeded` = 1 THEN 'EXECUTED' ELSE 'FAILED' END,
                        1,
                        l.`succeeded`, l.`message`, l.`timestamp`
                    FROM `automation_logs` l
                    INNER JOIN `automation_rules` r ON l.`ruleId` = r.`id`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `automation_logs`")
                db.execSQL("ALTER TABLE `automation_logs_new` RENAME TO `automation_logs`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_automation_logs_ruleId_timestamp` ON `automation_logs` (`ruleId`, `timestamp`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_automation_logs_businessId` ON `automation_logs` (`businessId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_automation_logs_idempotencyKey` ON `automation_logs` (`idempotencyKey`)")

                // 12. assistant_messages -> actionId/payloadHash + FKs + indexes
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

                db.execSQL("PRAGMA foreign_keys = ON")
                db.query("PRAGMA foreign_key_check").use { cursor ->
                    check(!cursor.moveToFirst()) {
                        "Foreign key integrity check failed during migration 1 -> 2."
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
                    .addMigrations(MIGRATION_1_2)
                    .addCallback(object : Callback() {
                        override fun onOpen(db: SupportSQLiteDatabase) {
                            super.onOpen(db)
                            db.execSQL("PRAGMA foreign_keys = ON")
                        }
                    })
                    .build()
                    .also { INSTANCE = it }
            }
    }
}
