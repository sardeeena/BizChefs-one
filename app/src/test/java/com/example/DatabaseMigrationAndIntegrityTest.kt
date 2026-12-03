package com.example

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.example.data.comms.AndroidCommunicationRegistry
import com.example.data.local.BizChefsDatabase
import com.example.data.local.UiPreferences
import com.example.data.local.VaultPreferences
import com.example.data.repository.BizChefsRepository
import com.example.domain.model.ApprovalStatus
import com.example.domain.model.LedgerEntryType
import com.example.domain.model.QuarantineResolution
import com.example.security.AuthorizationGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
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
class DatabaseMigrationAndIntegrityTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    private fun createEmptyV1Database(dbFile: File): SQLiteDatabase {
        dbFile.parentFile?.mkdirs()
        if (dbFile.exists()) dbFile.delete()
        return SQLiteDatabase.openOrCreateDatabase(dbFile, null).apply {
            execSQL("CREATE TABLE IF NOT EXISTS `businesses` (`id` TEXT NOT NULL, `ownerId` TEXT NOT NULL, `name` TEXT NOT NULL, `industry` TEXT NOT NULL, `currency` TEXT NOT NULL, `description` TEXT NOT NULL, `active` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            execSQL("CREATE TABLE IF NOT EXISTS `business_members` (`id` TEXT NOT NULL, `businessId` TEXT NOT NULL, `fullName` TEXT NOT NULL, `email` TEXT NOT NULL, `role` TEXT NOT NULL, `canApproveAgentActions` INTEGER NOT NULL, `addedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            execSQL("CREATE TABLE IF NOT EXISTS `ai_agents` (`id` TEXT NOT NULL, `ownerId` TEXT NOT NULL, `businessId` TEXT, `name` TEXT NOT NULL, `role` TEXT NOT NULL, `responsibilities` TEXT NOT NULL, `permissionsCsv` TEXT NOT NULL, `requireOwnerApproval` INTEGER NOT NULL, `status` TEXT NOT NULL, `lastActiveAt` INTEGER, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            execSQL("CREATE TABLE IF NOT EXISTS `business_tasks` (`id` TEXT NOT NULL, `businessId` TEXT, `assignedAgentId` TEXT, `title` TEXT NOT NULL, `notes` TEXT NOT NULL, `status` TEXT NOT NULL, `priority` TEXT NOT NULL, `dueAt` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            execSQL("CREATE TABLE IF NOT EXISTS `approval_requests` (`id` TEXT NOT NULL, `businessId` TEXT, `agentId` TEXT NOT NULL, `agentName` TEXT NOT NULL, `actionType` TEXT NOT NULL, `summary` TEXT NOT NULL, `payloadJson` TEXT NOT NULL, `status` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `resolvedAt` INTEGER, PRIMARY KEY(`id`))")
            execSQL("CREATE TABLE IF NOT EXISTS `financial_records` (`id` TEXT NOT NULL, `businessId` TEXT NOT NULL, `entryType` TEXT NOT NULL, `title` TEXT NOT NULL, `amountCents` INTEGER NOT NULL, `currency` TEXT NOT NULL, `verifiedSource` TEXT NOT NULL, `recordedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            execSQL("CREATE TABLE IF NOT EXISTS `notifications` (`id` TEXT NOT NULL, `businessId` TEXT, `title` TEXT NOT NULL, `body` TEXT NOT NULL, `severity` TEXT NOT NULL, `isRead` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            execSQL("CREATE TABLE IF NOT EXISTS `audit_events` (`id` TEXT NOT NULL, `actorId` TEXT NOT NULL, `actorRole` TEXT NOT NULL, `businessId` TEXT, `action` TEXT NOT NULL, `outcome` TEXT NOT NULL, `details` TEXT NOT NULL, `timestamp` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            execSQL("CREATE TABLE IF NOT EXISTS `automation_rules` (`id` TEXT NOT NULL, `businessId` TEXT, `name` TEXT NOT NULL, `trigger` TEXT NOT NULL, `conditionText` TEXT NOT NULL, `action` TEXT NOT NULL, `requireApproval` INTEGER NOT NULL, `enabled` INTEGER NOT NULL, `lastRunAt` INTEGER, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            execSQL("CREATE TABLE IF NOT EXISTS `automation_logs` (`id` TEXT NOT NULL, `ruleId` TEXT NOT NULL, `ruleName` TEXT NOT NULL, `businessId` TEXT, `succeeded` INTEGER NOT NULL, `message` TEXT NOT NULL, `timestamp` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            execSQL("CREATE TABLE IF NOT EXISTS `channel_configs` (`channelName` TEXT NOT NULL, `configuredAccount` TEXT NOT NULL, `connected` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`channelName`))")
            execSQL("CREATE TABLE IF NOT EXISTS `assistant_messages` (`id` TEXT NOT NULL, `conversationKey` TEXT NOT NULL, `sender` TEXT NOT NULL, `agentId` TEXT, `agentName` TEXT NOT NULL, `businessId` TEXT, `text` TEXT NOT NULL, `kind` TEXT NOT NULL, `proposedToolName` TEXT, `proposedToolPayload` TEXT, `approvalId` TEXT, `actionResolved` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
            execSQL("INSERT OR REPLACE INTO room_master_table (id, identity_hash) VALUES (42, 'acd482e3b9f1c29926aa0f5c2192bdc2')")
            version = 1
        }
    }


    private fun createPreviousV2Database(dbFile: File): SQLiteDatabase {
        dbFile.parentFile?.mkdirs()
        if (dbFile.exists()) dbFile.delete()
        val schemaFile = listOf(
            File("schemas/com.example.data.local.BizChefsDatabase/2.json"),
            File("app/schemas/com.example.data.local.BizChefsDatabase/2.json")
        ).first { it.exists() }
        val database = JSONObject(schemaFile.readText()).getJSONObject("database")
        val sqlite = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        val entities = database.getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val entity = entities.getJSONObject(i)
            val table = entity.getString("tableName")
            sqlite.execSQL(entity.getString("createSql").replace("${'
        db.query("SELECT COUNT(*) FROM `$table`").use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    private fun inspectSchemaStructure(db: SupportSQLiteDatabase): Map<String, TableStructure> {
        val tables = mutableListOf<String>()
        db.query(
            "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name != 'android_metadata' AND name != 'room_master_table' ORDER BY name"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                tables += cursor.getString(0)
            }
        }
        return tables.associateWith { table ->
            val columns = mutableListOf<ColumnDesc>()
            db.query("PRAGMA table_info(`$table`)").use { c ->
                while (c.moveToNext()) {
                    columns += ColumnDesc(
                        name = c.getString(c.getColumnIndexOrThrow("name")),
                        type = c.getString(c.getColumnIndexOrThrow("type")).uppercase(),
                        notNull = c.getInt(c.getColumnIndexOrThrow("notnull")) == 1,
                        pk = c.getInt(c.getColumnIndexOrThrow("pk"))
                    )
                }
            }
            val fks = mutableListOf<FkDesc>()
            db.query("PRAGMA foreign_key_list(`$table`)").use { c ->
                while (c.moveToNext()) {
                    fks += FkDesc(
                        table = c.getString(c.getColumnIndexOrThrow("table")),
                        from = c.getString(c.getColumnIndexOrThrow("from")),
                        to = c.getString(c.getColumnIndexOrThrow("to")),
                        onUpdate = c.getString(c.getColumnIndexOrThrow("on_update")).uppercase(),
                        onDelete = c.getString(c.getColumnIndexOrThrow("on_delete")).uppercase()
                    )
                }
            }
            val indexes = mutableListOf<IndexDesc>()
            db.query("PRAGMA index_list(`$table`)").use { c ->
                while (c.moveToNext()) {
                    val idxName = c.getString(c.getColumnIndexOrThrow("name"))
                    if (idxName.startsWith("sqlite_autoindex_")) continue
                    val unique = c.getInt(c.getColumnIndexOrThrow("unique")) == 1
                    val idxCols = mutableListOf<String>()
                    db.query("PRAGMA index_info(`$idxName`)").use { ic ->
                        while (ic.moveToNext()) {
                            idxCols += ic.getString(ic.getColumnIndexOrThrow("name"))
                        }
                    }
                    indexes += IndexDesc(idxName, unique, idxCols)
                }
            }
            TableStructure(
                columns = columns.sortedBy { it.name },
                foreignKeys = fks.sortedWith(compareBy({ it.table }, { it.from }, { it.to })),
                indexes = indexes.sortedBy { it.name }
            )
        }
    }

    @Test
    fun `migration 1 through 3 preserves valid rows across all 12 tables and invalidates legacy pending approvals`() = runTest {
        val dbName = "migration_test_valid_v1_to_v2.db"
        val dbFile: File = context.getDatabasePath(dbName)
        val sqliteV1 = createEmptyV1Database(dbFile)

        sqliteV1.execSQL("INSERT INTO businesses VALUES ('biz_1', 'owner_abc', 'Atlas Cargo', 'Logistics', 'EGP', 'Freight ops', 1, 1000)")
        sqliteV1.execSQL("INSERT INTO business_members VALUES ('mem_1', 'biz_1', 'Nadia', 'nadia@atlas.example', 'MANAGER', 1, 1001)")
        sqliteV1.execSQL("INSERT INTO ai_agents VALUES ('ag_1', 'owner_abc', 'biz_1', 'Atlas Ops', 'OPERATIONS_MANAGER', 'Ops', 'READ_TASKS,CREATE_TASKS', 1, 'ACTIVE', NULL, 1002)")
        sqliteV1.execSQL("INSERT INTO business_tasks VALUES ('tsk_1', 'biz_1', 'ag_1', 'Verify customs docs', 'Port A', 'PENDING', 'HIGH', 2000, 1003)")
        sqliteV1.execSQL("INSERT INTO approval_requests VALUES ('apr_1', 'biz_1', 'ag_1', 'Atlas Ops', 'CREATE_TASK', 'Create task: Verify invoice', '{}', 'PENDING', 1004, NULL)")
        sqliteV1.execSQL("INSERT INTO approval_requests VALUES ('apr_hist', 'biz_1', 'ag_1', 'Atlas Ops', 'CREATE_TASK', 'Create task: Old item', '{}', 'APPROVED', 900, 950)")
        sqliteV1.execSQL("INSERT INTO financial_records VALUES ('fin_1', 'biz_1', 'REVENUE', 'Q1 Shipment', 250050, 'EGP', 'Owner Manual Entry', 1005)")
        sqliteV1.execSQL("INSERT INTO notifications VALUES ('ntf_1', 'biz_1', 'Dock Ready', 'Berth 4 clear', 'INFO', 0, 1005)")
        sqliteV1.execSQL("INSERT INTO audit_events VALUES ('aud_1', 'owner_abc', 'OWNER', 'biz_1', 'BUSINESS_CREATED', 'SUCCESS', 'Legacy v1 audit', 1006)")
        sqliteV1.execSQL("INSERT INTO automation_rules VALUES ('auto_1', 'biz_1', 'Morning Alert', 'DAILY_BRIEFING', 'Always', 'NOTIFY_OWNER', 0, 1, NULL, 1007)")
        sqliteV1.execSQL("INSERT INTO automation_logs VALUES ('alog_1', 'auto_1', 'Morning Alert', 'biz_1', 1, 'Alert sent locally', 1008)")
        sqliteV1.execSQL("INSERT INTO channel_configs VALUES ('WHATSAPP', '+201000000000', 1, 1008)")
        sqliteV1.execSQL("INSERT INTO assistant_messages VALUES ('msg_1', 'biz_biz_1_ag_1', 'AI', 'ag_1', 'Atlas Ops', 'biz_1', 'Ready', 'ANSWER', NULL, NULL, NULL, 0, 1009)")
        sqliteV1.close()

        val migratedDb = Room.databaseBuilder(context, BizChefsDatabase::class.java, dbName)
            .addMigrations(BizChefsDatabase.MIGRATION_1_2, BizChefsDatabase.MIGRATION_2_3)
            .allowMainThreadQueries()
            .build()

        try {
            assertNotNull(migratedDb.ownerWorkspaceDao().getById("owner_abc"))
            assertEquals(1, migratedDb.businessDao().observeBusinesses().first().size)
            assertEquals(1, migratedDb.financialRecordDao().countForBusiness("biz_1"))
            assertEquals(0, migratedDb.legacyQuarantineDao().count())

            // Legacy PENDING approval must be marked EXPIRED & non-executable
            val pendingLegacy = migratedDb.approvalRequestDao().getById("apr_1")
            assertNotNull(pendingLegacy)
            assertEquals(ApprovalStatus.EXPIRED.name, pendingLegacy!!.status)
            assertEquals("MIGRATION_INVALIDATED_UNVERIFIED_LEGACY", pendingLegacy.executionOutcome)
            assertEquals("system_migration_1_2", pendingLegacy.resolvedBy)
            assertTrue(pendingLegacy.actionId.startsWith("legacy_act_"))
            assertTrue(pendingLegacy.payloadHash.startsWith("legacy_unhashed_"))

            // Historical APPROVED status is preserved
            val histLegacy = migratedDb.approvalRequestDao().getById("apr_hist")
            assertEquals(ApprovalStatus.APPROVED.name, histLegacy!!.status)
            assertEquals("LEGACY_HISTORICAL_APPROVED", histLegacy.executionOutcome)

            // Migration expiration audit event exists alongside original v1 audit
            val audits = migratedDb.auditEventDao().observeRecentEvents().first()
            assertTrue(audits.any { it.action == "BUSINESS_CREATED" })
            assertTrue(audits.any { it.action == "LEGACY_PENDING_APPROVAL_EXPIRED" && it.businessId == "biz_1" })

            // Verify integrity checks
            val wdb = migratedDb.openHelper.writableDatabase
            wdb.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
            wdb.query("PRAGMA integrity_check").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("ok", c.getString(0))
            }
        } finally {
            migratedDb.close()
            dbFile.delete()
        }
    }

    @Test
    fun `migration 1 through 3 quarantines orphaned rows without silent deletion or scope escalation`() = runTest {
        val dbName = "migration_test_orphans_v1_to_v2.db"
        val dbFile: File = context.getDatabasePath(dbName)
        val sqliteV1 = createEmptyV1Database(dbFile)

        // Valid parent workspace & business
        sqliteV1.execSQL("INSERT INTO businesses VALUES ('biz_ok', 'owner_1', 'Valid Co', 'Tech', 'USD', '', 1, 1000)")
        // Invalid business (blank ownerId) -> must be quarantined
        sqliteV1.execSQL("INSERT INTO businesses VALUES ('biz_no_owner', '', 'No Owner Co', 'Retail', 'USD', '', 1, 1001)")
        // Valid & orphaned business_members
        sqliteV1.execSQL("INSERT INTO business_members VALUES ('mem_ok', 'biz_ok', 'Ali', '', 'OPERATOR', 0, 1002)")
        sqliteV1.execSQL("INSERT INTO business_members VALUES ('mem_orphan', 'biz_missing', 'Ghost Member', 'g@x.com', 'VIEWER', 0, 1003)")
        // Valid agent + orphaned business-scoped agent (MUST NOT become businessId=NULL!) + agent with blank ownerId
        sqliteV1.execSQL("INSERT INTO ai_agents VALUES ('ag_ok', 'owner_1', 'biz_ok', 'Valid Agent', 'SALES_AGENT', 'Sales', 'CREATE_TASKS', 1, 'ACTIVE', NULL, 1004)")
        sqliteV1.execSQL("INSERT INTO ai_agents VALUES ('ag_orphan_biz', 'owner_1', 'biz_missing', 'Orphan Scoped Agent', 'FINANCE_ASSISTANT', 'Fin', 'LOG_FINANCE', 1, 'ACTIVE', NULL, 1005)")
        sqliteV1.execSQL("INSERT INTO ai_agents VALUES ('ag_no_owner', '', NULL, 'No Owner Agent', 'PERSONAL_ASSISTANT', 'None', 'READ_TASKS', 1, 'ACTIVE', NULL, 1006)")
        // Tasks: 1 valid, 1 orphaned businessId (quarantined), 1 valid businessId + missing assignedAgentId (repaired SET NULL)
        sqliteV1.execSQL("INSERT INTO business_tasks VALUES ('tsk_ok', 'biz_ok', 'ag_ok', 'Ok Task', '', 'PENDING', 'MEDIUM', 2000, 1007)")
        sqliteV1.execSQL("INSERT INTO business_tasks VALUES ('tsk_orphan_biz', 'biz_missing', NULL, 'Orphan Biz Task', '', 'PENDING', 'HIGH', 2000, 1008)")
        sqliteV1.execSQL("INSERT INTO business_tasks VALUES ('tsk_repaired_ag', 'biz_ok', 'ag_orphan_biz', 'Repaired Task', '', 'PENDING', 'LOW', 2000, 1009)")
        // Approvals: 1 valid pending (expired by migration), 1 orphaned missing agent (quarantined)
        sqliteV1.execSQL("INSERT INTO approval_requests VALUES ('apr_ok', 'biz_ok', 'ag_ok', 'Valid Agent', 'CREATE_TASK', 'Sum', '{}', 'PENDING', 1010, NULL)")
        sqliteV1.execSQL("INSERT INTO approval_requests VALUES ('apr_orphan', 'biz_ok', 'ag_missing', 'Missing Agent', 'CREATE_TASK', 'Orphan Sum', '{}', 'PENDING', 1011, NULL)")
        // Financial records: 1 valid, 1 orphaned missing business (MUST be quarantined verbatim, never dropped)
        sqliteV1.execSQL("INSERT INTO financial_records VALUES ('fin_ok', 'biz_ok', 'REVENUE', 'Ok Rev', 5000, 'USD', 'Owner', 1012)")
        sqliteV1.execSQL("INSERT INTO financial_records VALUES ('fin_orphan', 'biz_missing', 'EXPENSE', 'Lost Expense', 9950, 'EGP', 'Owner', 1013)")
        // Notifications: 1 orphaned businessId -> repaired SET NULL + logged in quarantine
        sqliteV1.execSQL("INSERT INTO notifications VALUES ('ntf_orphan', 'biz_missing', 'Legacy Alert', 'Body', 'WARNING', 0, 1014)")
        // Audit events: 1 orphaned businessId -> preserved with NULL businessId + annotated details + logged in quarantine
        sqliteV1.execSQL("INSERT INTO audit_events VALUES ('aud_orphan', 'owner_1', 'OWNER', 'biz_missing', 'LEGACY_ACT', 'SUCCESS', 'Original detail', 1015)")
        // Automation rules & logs
        sqliteV1.execSQL("INSERT INTO automation_rules VALUES ('auto_ok', 'biz_ok', 'Ok Rule', 'MANUAL_DISPATCH', 'Always', 'NOTIFY_OWNER', 0, 1, NULL, 1016)")
        sqliteV1.execSQL("INSERT INTO automation_rules VALUES ('auto_orphan', 'biz_missing', 'Orphan Rule', 'MANUAL_DISPATCH', 'Always', 'CREATE_TASK', 0, 1, NULL, 1017)")
        sqliteV1.execSQL("INSERT INTO automation_logs VALUES ('alog_ok', 'auto_ok', 'Ok Rule', 'biz_ok', 1, 'Ok', 1018)")
        sqliteV1.execSQL("INSERT INTO automation_logs VALUES ('alog_orphan_rule', 'auto_missing', 'Dead Rule', 'biz_ok', 1, 'Orphaned log', 1019)")
        // Assistant message with dangling agent & business
        sqliteV1.execSQL("INSERT INTO assistant_messages VALUES ('msg_orphan', 'k1', 'AI', 'ag_orphan_biz', 'Old', 'biz_missing', 'Hi', 'ANSWER', NULL, NULL, NULL, 0, 1020)")
        sqliteV1.close()

        val migratedDb = Room.databaseBuilder(context, BizChefsDatabase::class.java, dbName)
            .addMigrations(BizChefsDatabase.MIGRATION_1_2, BizChefsDatabase.MIGRATION_2_3)
            .allowMainThreadQueries()
            .build()

        try {
            val wdb = migratedDb.openHelper.writableDatabase
            val qDao = migratedDb.legacyQuarantineDao()

            // Verify zero silent drops: migrated + QUARANTINED == v1 rows for every quarantined table
            assertEquals(2, countRows(wdb, "businesses") + qDao.countQuarantinedForTable("businesses"))
            assertEquals(2, countRows(wdb, "business_members") + qDao.countQuarantinedForTable("business_members"))
            assertEquals(3, countRows(wdb, "ai_agents") + qDao.countQuarantinedForTable("ai_agents"))
            assertEquals(3, countRows(wdb, "business_tasks") + qDao.countQuarantinedForTable("business_tasks"))
            assertEquals(2, countRows(wdb, "approval_requests") + qDao.countQuarantinedForTable("approval_requests"))
            assertEquals(2, countRows(wdb, "financial_records") + qDao.countQuarantinedForTable("financial_records"))
            assertEquals(2, countRows(wdb, "automation_rules") + qDao.countQuarantinedForTable("automation_rules"))
            assertEquals(2, countRows(wdb, "automation_logs") + qDao.countQuarantinedForTable("automation_logs"))

            // Verify orphaned business-scoped agent was NOT escalated to global Personal Operator
            assertNull(migratedDb.aiAgentDao().getById("ag_orphan_biz"))
            val agQuarantine = qDao.getForTable("ai_agents")
            assertEquals(2, agQuarantine.size)
            assertTrue(agQuarantine.any { it.sourceRowId == "ag_orphan_biz" && it.missingParentId == "biz_missing" && it.rawRowPayload.contains("LOG_FINANCE") })

            // Verify orphaned financial record preserved verbatim in quarantine
            val finQuarantine = qDao.getForTable("financial_records")
            assertEquals(1, finQuarantine.size)
            assertEquals("fin_orphan", finQuarantine.first().sourceRowId)
            assertEquals(QuarantineResolution.QUARANTINED.name, finQuarantine.first().resolution)
            assertTrue(finQuarantine.first().rawRowPayload.contains("amountCents=9950"))

            // Verify REPAIRED_SET_NULL records preserved original refs
            val repairedTask = migratedDb.businessTaskDao().getById("tsk_repaired_ag")
            assertNotNull(repairedTask)
            assertNull(repairedTask!!.assignedAgentId)
            assertTrue(qDao.getForTable("business_tasks").any { it.sourceRowId == "tsk_repaired_ag" && it.resolution == QuarantineResolution.REPAIRED_SET_NULL.name && it.missingParentId == "ag_orphan_biz" })

            val repairedAudit = migratedDb.auditEventDao().observeRecentEvents().first().first { it.id == "aud_orphan" }
            assertNull(repairedAudit.businessId)
            assertTrue(repairedAudit.details.contains("biz_missing"))
            assertTrue(qDao.getForTable("audit_events").any { it.sourceRowId == "aud_orphan" && it.resolution == QuarantineResolution.REPAIRED_SET_NULL.name })

            val repairedMsg = migratedDb.assistantMessageDao().getById("msg_orphan")
            assertNotNull(repairedMsg)
            assertNull(repairedMsg!!.agentId)
            assertNull(repairedMsg.businessId)
            assertTrue(qDao.getForTable("assistant_messages").any { it.sourceRowId == "msg_orphan" && it.resolution == QuarantineResolution.REPAIRED_SET_NULL.name })

            wdb.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
            wdb.query("PRAGMA integrity_check").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("ok", c.getString(0))
            }
        } finally {
            migratedDb.close()
            dbFile.delete()
        }
    }

    @Test
    fun `legacy approval migrated from v1 cannot be executed even if status or expiry is altered`() = runTest {
        val dbName = "migration_legacy_approval_block.db"
        val dbFile: File = context.getDatabasePath(dbName)
        val sqliteV1 = createEmptyV1Database(dbFile)
        sqliteV1.execSQL("INSERT INTO businesses VALUES ('biz_1', 'owner_legacy', 'Atlas Cargo', 'Logistics', 'USD', '', 1, 1000)")
        sqliteV1.execSQL("INSERT INTO ai_agents VALUES ('ag_1', 'owner_legacy', 'biz_1', 'Atlas Ops', 'OPERATIONS_MANAGER', 'Ops', 'READ_TASKS,CREATE_TASKS', 1, 'ACTIVE', NULL, 1001)")
        sqliteV1.execSQL("INSERT INTO approval_requests VALUES ('apr_legacy_1', 'biz_1', 'ag_1', 'Atlas Ops', 'CREATE_TASK', 'Create task: Legacy transfer', '{\"x\":1}', 'PENDING', 1002, NULL)")
        sqliteV1.close()

        val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val migratedDb = Room.databaseBuilder(context, BizChefsDatabase::class.java, dbName)
            .addMigrations(BizChefsDatabase.MIGRATION_1_2, BizChefsDatabase.MIGRATION_2_3)
            .allowMainThreadQueries()
            .build()
        try {
            val runId = UUID.randomUUID().toString()
            val uiDs = PreferenceDataStoreFactory.create(scope = dsScope) { File(tempFolder.root, "ui_$runId.preferences_pb") }
            val vaultDs = PreferenceDataStoreFactory.create(scope = dsScope) { File(tempFolder.root, "vault_$runId.preferences_pb") }
            val uiPrefs = UiPreferences(context, uiDs)
            val vault = VaultPreferences(context, uiPrefs, InMemoryAesGcmCryptoBox(), pbkdf2Iterations = 12_000, dataStore = vaultDs)
            val repo = BizChefsRepository(migratedDb, vault, uiPrefs, AndroidCommunicationRegistry(context))

            // Initialize a workspace and bind a real approval test to that owner + test direct legacy tampering
            repo.initializeOwner("Tariq", "", "4821").getOrThrow()
            val ownerId = repo.sessionFlow.first().ownerId

            // Re-point migrated business/agent to active owner and simulate someone flipping status='PENDING' and future expiresAt
            migratedDb.openHelper.writableDatabase.execSQL(
                "UPDATE businesses SET ownerId = ? WHERE id = 'biz_1'",
                arrayOf<Any>(ownerId)
            )
            migratedDb.openHelper.writableDatabase.execSQL(
                "UPDATE ai_agents SET ownerId = ? WHERE id = 'ag_1'",
                arrayOf<Any>(ownerId)
            )
            migratedDb.openHelper.writableDatabase.execSQL(
                "UPDATE approval_requests SET status = 'PENDING', expiresAt = ? WHERE id = 'apr_legacy_1'",
                arrayOf<Any>(System.currentTimeMillis() + 3_600_000L)
            )

            val res = repo.resolveApproval("apr_legacy_1", approved = true)
            assertTrue(res.isFailure)
            assertTrue(res.exceptionOrNull() is SecurityException)

            val blockedApproval = migratedDb.approvalRequestDao().getById("apr_legacy_1")!!
            assertEquals(ApprovalStatus.EXPIRED.name, blockedApproval.status)
            assertEquals("BLOCKED_UNVERIFIED_LEGACY", blockedApproval.executionOutcome)
            assertEquals(0, repo.tasksFlow.first().size)
            assertTrue(repo.auditEventsFlow.first().any { it.action == "APPROVAL_LEGACY_UNVERIFIED_BLOCKED" })
        } finally {
            migratedDb.close()
            dsScope.cancel()
            dbFile.delete()
        }
    }


    @Test
    fun `previously released v2 upgrades directly to v3 without changing existing data`() {
        val dbName = "migration_previous_v2_to_v3.db"
        val dbFile = context.getDatabasePath(dbName)
        createPreviousV2Database(dbFile).close()

        val upgraded = Room.databaseBuilder(context, BizChefsDatabase::class.java, dbName)
            .addMigrations(BizChefsDatabase.MIGRATION_2_3)
            .allowMainThreadQueries()
            .build()
        try {
            val db = upgraded.openHelper.writableDatabase
            assertEquals(3, db.version)
            assertNotNull(upgraded.ownerWorkspaceDao().getById("owner_v2"))
            assertEquals(1, upgraded.financialRecordDao().countForBusiness("biz_v2"))
            db.query("SELECT COUNT(*) FROM audit_events WHERE id = 'audit_v2'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(1, cursor.getInt(0))
            }
            assertEquals(0, upgraded.legacyQuarantineDao().count())
            db.query("PRAGMA foreign_key_check").use { cursor -> assertFalse(cursor.moveToFirst()) }
            db.query("PRAGMA integrity_check").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("ok", cursor.getString(0))
            }
        } finally {
            upgraded.close()
            dbFile.delete()
        }
    }

    @Test
    fun `fresh v3 install schema and migrated v1 through v2 to v3 schema are structurally identical and match 3_json`() {
        val freshName = "schema_equiv_fresh.db"
        val migratedName = "schema_equiv_migrated.db"
        val freshFile = context.getDatabasePath(freshName)
        val migratedFile = context.getDatabasePath(migratedName)
        freshFile.delete()
        createEmptyV1Database(migratedFile).close()

        val freshDb = Room.databaseBuilder(context, BizChefsDatabase::class.java, freshName)
            .allowMainThreadQueries()
            .build()
        val migratedDb = Room.databaseBuilder(context, BizChefsDatabase::class.java, migratedName)
            .addMigrations(BizChefsDatabase.MIGRATION_1_2, BizChefsDatabase.MIGRATION_2_3)
            .allowMainThreadQueries()
            .build()

        try {
            val freshStructure = inspectSchemaStructure(freshDb.openHelper.writableDatabase)
            val migratedStructure = inspectSchemaStructure(migratedDb.openHelper.writableDatabase)
            assertEquals(freshStructure.keys, migratedStructure.keys)
            assertEquals(14, freshStructure.size)
            freshStructure.forEach { (table, expected) ->
                assertEquals("Column/FK/Index mismatch on table $table", expected, migratedStructure[table])
            }

            // Confirm Room generated the v3 schema export and includes the quarantine table.
            val schemaFile = listOf(
                File("schemas/com.example.data.local.BizChefsDatabase/3.json"),
                File("app/schemas/com.example.data.local.BizChefsDatabase/3.json")
            ).first { it.exists() }
            val schemaJson = schemaFile.readText()
            assertTrue(schemaJson.contains("\"version\": 3"))
            assertTrue(schemaJson.contains("\"tableName\": \"legacy_quarantine\""))
        } finally {
            freshDb.close()
            migratedDb.close()
            freshFile.delete()
            migratedFile.delete()
        }
    }

    @Test
    fun `runtime foreign key policies enforce RESTRICT, SET NULL, and CASCADE independently`() {
        val dbName = "fk_policies_runtime.db"
        val dbFile = context.getDatabasePath(dbName)
        dbFile.delete()
        val db = Room.databaseBuilder(context, BizChefsDatabase::class.java, dbName)
            .addCallback(object : androidx.room.RoomDatabase.Callback() {
                override fun onOpen(db: SupportSQLiteDatabase) {
                    super.onOpen(db)
                    db.execSQL("PRAGMA foreign_keys = ON")
                }
            })
            .allowMainThreadQueries()
            .build()

        try {
            val sdb = db.openHelper.writableDatabase
            sdb.execSQL("INSERT INTO owner_workspaces VALUES ('own_1', 'Owner', 1, 1)")
            sdb.execSQL("INSERT INTO businesses VALUES ('biz_1', 'own_1', 'Co', 'Tech', 'USD', '', 1, 1)")
            sdb.execSQL("INSERT INTO ai_agents VALUES ('ag_1', 'own_1', 'biz_1', 'Agent 1', 'OPERATIONS_MANAGER', '', 'CREATE_TASKS', 1, 'ACTIVE', NULL, 1)")
            sdb.execSQL("INSERT INTO business_tasks VALUES ('tsk_1', 'biz_1', 'ag_1', 'Task', '', 'PENDING', 'LOW', 2, 1)")
            sdb.execSQL("INSERT INTO notifications VALUES ('ntf_1', 'biz_1', 'Ntf', 'Body', 'INFO', 0, 1)")
            sdb.execSQL("INSERT INTO assistant_messages VALUES ('msg_1', 'k', 'AI', 'ag_1', 'Agent 1', 'biz_1', 'Hi', 'ANSWER', NULL, NULL, NULL, NULL, NULL, 0, 1)")
            sdb.execSQL("INSERT INTO automation_rules VALUES ('rule_1', 'biz_1', 'Rule', 'MANUAL_DISPATCH', '', 'NOTIFY_OWNER', 0, 1, 2, NULL, 1)")
            sdb.execSQL("INSERT INTO automation_logs VALUES ('alog_1', 'rule_1', 'Rule', 'biz_1', 'idem_1', 'EXECUTED', 1, 1, 'Done', 1)")

            // 1. RESTRICT blocks deleting business with child tasks/notifications/agents
            assertThrowsFkConstraint {
                sdb.execSQL("DELETE FROM businesses WHERE id = 'biz_1'")
            }

            // 2. CASCADE deletes automation_logs when deleting automation_rules
            sdb.execSQL("DELETE FROM automation_rules WHERE id = 'rule_1'")
            assertEquals(0, countRows(sdb, "automation_logs"))

            // 3. SET NULL clears assignedAgentId on business_tasks & agentId on assistant_messages when agent deleted
            sdb.execSQL("DELETE FROM ai_agents WHERE id = 'ag_1'")
            sdb.query("SELECT assignedAgentId FROM business_tasks WHERE id = 'tsk_1'").use { c ->
                assertTrue(c.moveToFirst())
                assertTrue(c.isNull(0))
            }
            sdb.query("SELECT agentId FROM assistant_messages WHERE id = 'msg_1'").use { c ->
                assertTrue(c.moveToFirst())
                assertTrue(c.isNull(0))
            }

            // 4. Delete task so remaining FK on business_1 is notifications & assistant_messages (both SET NULL)
            sdb.execSQL("DELETE FROM business_tasks WHERE id = 'tsk_1'")
            sdb.execSQL("DELETE FROM businesses WHERE id = 'biz_1'")
            sdb.query("SELECT businessId FROM notifications WHERE id = 'ntf_1'").use { c ->
                assertTrue(c.moveToFirst())
                assertTrue(c.isNull(0))
            }
        } finally {
            db.close()
            dbFile.delete()
        }
    }

    @Test
    fun `mid-migration failure rolls back completely leaving v1 schema and data intact`() {
        val dbName = "migration_rollback_test.db"
        val dbFile = context.getDatabasePath(dbName)
        val sqliteV1 = createEmptyV1Database(dbFile)
        sqliteV1.execSQL("INSERT INTO businesses VALUES ('biz_keep', 'owner_keep', 'Intact Co', 'Logistics', 'USD', '', 1, 1000)")
        sqliteV1.execSQL("INSERT INTO financial_records VALUES ('fin_keep', 'biz_keep', 'REVENUE', 'Keep Rev', 4200, 'USD', 'Owner', 1001)")
        sqliteV1.close()

        val failingMigration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                BizChefsDatabase.MIGRATION_1_2.migrate(db)
                throw IllegalStateException("Simulated disk/power failure before commit")
            }
        }

        val brokenDb = Room.databaseBuilder(context, BizChefsDatabase::class.java, dbName)
            .addMigrations(failingMigration)
            .allowMainThreadQueries()
            .build()

        var failedAsExpected = false
        try {
            brokenDb.openHelper.writableDatabase
        } catch (_: IllegalStateException) {
            failedAsExpected = true
        } finally {
            brokenDb.close()
        }
        assertTrue(failedAsExpected)

        // Inspect raw SQLite file directly: must still be at version 1 with original v1 rows untouched!
        val checkV1 = SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
        try {
            assertEquals(1, checkV1.version)
            checkV1.rawQuery("SELECT COUNT(*) FROM businesses WHERE id = 'biz_keep'", null).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(1, c.getInt(0))
            }
            checkV1.rawQuery("SELECT COUNT(*) FROM financial_records WHERE id = 'fin_keep'", null).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(1, c.getInt(0))
            }
            // legacy_quarantine must not exist because transaction rolled back
            checkV1.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'legacy_quarantine'", null).use { c ->
                assertFalse(c.moveToFirst())
            }
        } finally {
            checkV1.close()
            dbFile.delete()
        }
    }

    @Test
    fun `business with financial or audit records cannot be deleted and soft-deactivation keeps owner ledger visible`() = runTest {
        val db = Room.inMemoryDatabaseBuilder(context, BizChefsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            val runId = UUID.randomUUID().toString()
            val uiDs = PreferenceDataStoreFactory.create(scope = dsScope) {
                File(tempFolder.root, "ui_$runId.preferences_pb")
            }
            val vaultDs = PreferenceDataStoreFactory.create(scope = dsScope) {
                File(tempFolder.root, "vault_$runId.preferences_pb")
            }
            val uiPrefs = UiPreferences(context, uiDs)
            val repo = BizChefsRepository(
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
            repo.initializeOwner("Tariq", "", "4821").getOrThrow()
            val biz = repo.createBusiness("Momento Cafe", "Hospitality", "EGP", "Flagship").getOrThrow()
            repo.logFinancialRecord(biz.id, LedgerEntryType.REVENUE, "Espresso Sales", "1250.75", "EGP").getOrThrow()

            val deleteAttempt = repo.deleteBusinessIfEmpty(biz.id)
            assertTrue("Business with ledger/audit history must not be deletable", deleteAttempt.isFailure)

            // Soft deactivation hides active business while preserving owner-visible immutable records
            assertTrue(repo.deactivateBusiness(biz.id).isSuccess)
            assertTrue(repo.businessesFlow.first().isEmpty())
            assertEquals(1, db.financialRecordDao().countForBusiness(biz.id))
            assertEquals(1, repo.financialRecordsFlow.first().size)
            assertTrue(db.auditEventDao().countForBusiness(biz.id) >= 2)
        } finally {
            db.close()
            dsScope.cancel()
        }
    }

    @Test
    fun `audit scrubber redacts sensitive tokens and PIN patterns`() {
        val raw = "Unlock error pin=4821 token:secret_xyz_123 password=qwerty"
        val scrubbed = AuthorizationGuard.scrubForAudit(raw)
        assertFalse(scrubbed.contains("4821"))
        assertFalse(scrubbed.contains("secret_xyz_123"))
        assertFalse(scrubbed.contains("qwerty"))
        assertTrue(scrubbed.contains("[REDACTED]"))
    }

    private fun assertThrowsFkConstraint(block: () -> Unit) {
        var blocked = false
        try {
            block()
        } catch (_: SQLiteConstraintException) {
            blocked = true
        } catch (_: android.database.SQLException) {
            blocked = true
        }
        assertTrue("Expected SQLite foreign key constraint exception", blocked)
    }

    private data class ColumnDesc(val name: String, val type: String, val notNull: Boolean, val pk: Int)
    private data class FkDesc(val table: String, val from: String, val to: String, val onUpdate: String, val onDelete: String)
    private data class IndexDesc(val name: String, val unique: Boolean, val columns: List<String>)
    private data class TableStructure(
        val columns: List<ColumnDesc>,
        val foreignKeys: List<FkDesc>,
        val indexes: List<IndexDesc>
    )
}
}{TABLE_NAME}", table))
            val indices = entity.optJSONArray("indices") ?: continue
            for (j in 0 until indices.length()) {
                sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("${'
        db.query("SELECT COUNT(*) FROM `$table`").use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    private fun inspectSchemaStructure(db: SupportSQLiteDatabase): Map<String, TableStructure> {
        val tables = mutableListOf<String>()
        db.query(
            "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name != 'android_metadata' AND name != 'room_master_table' ORDER BY name"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                tables += cursor.getString(0)
            }
        }
        return tables.associateWith { table ->
            val columns = mutableListOf<ColumnDesc>()
            db.query("PRAGMA table_info(`$table`)").use { c ->
                while (c.moveToNext()) {
                    columns += ColumnDesc(
                        name = c.getString(c.getColumnIndexOrThrow("name")),
                        type = c.getString(c.getColumnIndexOrThrow("type")).uppercase(),
                        notNull = c.getInt(c.getColumnIndexOrThrow("notnull")) == 1,
                        pk = c.getInt(c.getColumnIndexOrThrow("pk"))
                    )
                }
            }
            val fks = mutableListOf<FkDesc>()
            db.query("PRAGMA foreign_key_list(`$table`)").use { c ->
                while (c.moveToNext()) {
                    fks += FkDesc(
                        table = c.getString(c.getColumnIndexOrThrow("table")),
                        from = c.getString(c.getColumnIndexOrThrow("from")),
                        to = c.getString(c.getColumnIndexOrThrow("to")),
                        onUpdate = c.getString(c.getColumnIndexOrThrow("on_update")).uppercase(),
                        onDelete = c.getString(c.getColumnIndexOrThrow("on_delete")).uppercase()
                    )
                }
            }
            val indexes = mutableListOf<IndexDesc>()
            db.query("PRAGMA index_list(`$table`)").use { c ->
                while (c.moveToNext()) {
                    val idxName = c.getString(c.getColumnIndexOrThrow("name"))
                    if (idxName.startsWith("sqlite_autoindex_")) continue
                    val unique = c.getInt(c.getColumnIndexOrThrow("unique")) == 1
                    val idxCols = mutableListOf<String>()
                    db.query("PRAGMA index_info(`$idxName`)").use { ic ->
                        while (ic.moveToNext()) {
                            idxCols += ic.getString(ic.getColumnIndexOrThrow("name"))
                        }
                    }
                    indexes += IndexDesc(idxName, unique, idxCols)
                }
            }
            TableStructure(
                columns = columns.sortedBy { it.name },
                foreignKeys = fks.sortedWith(compareBy({ it.table }, { it.from }, { it.to })),
                indexes = indexes.sortedBy { it.name }
            )
        }
    }

    @Test
    fun `migration 1 through 3 preserves valid rows across all 12 tables and invalidates legacy pending approvals`() = runTest {
        val dbName = "migration_test_valid_v1_to_v2.db"
        val dbFile: File = context.getDatabasePath(dbName)
        val sqliteV1 = createEmptyV1Database(dbFile)

        sqliteV1.execSQL("INSERT INTO businesses VALUES ('biz_1', 'owner_abc', 'Atlas Cargo', 'Logistics', 'EGP', 'Freight ops', 1, 1000)")
        sqliteV1.execSQL("INSERT INTO business_members VALUES ('mem_1', 'biz_1', 'Nadia', 'nadia@atlas.example', 'MANAGER', 1, 1001)")
        sqliteV1.execSQL("INSERT INTO ai_agents VALUES ('ag_1', 'owner_abc', 'biz_1', 'Atlas Ops', 'OPERATIONS_MANAGER', 'Ops', 'READ_TASKS,CREATE_TASKS', 1, 'ACTIVE', NULL, 1002)")
        sqliteV1.execSQL("INSERT INTO business_tasks VALUES ('tsk_1', 'biz_1', 'ag_1', 'Verify customs docs', 'Port A', 'PENDING', 'HIGH', 2000, 1003)")
        sqliteV1.execSQL("INSERT INTO approval_requests VALUES ('apr_1', 'biz_1', 'ag_1', 'Atlas Ops', 'CREATE_TASK', 'Create task: Verify invoice', '{}', 'PENDING', 1004, NULL)")
        sqliteV1.execSQL("INSERT INTO approval_requests VALUES ('apr_hist', 'biz_1', 'ag_1', 'Atlas Ops', 'CREATE_TASK', 'Create task: Old item', '{}', 'APPROVED', 900, 950)")
        sqliteV1.execSQL("INSERT INTO financial_records VALUES ('fin_1', 'biz_1', 'REVENUE', 'Q1 Shipment', 250050, 'EGP', 'Owner Manual Entry', 1005)")
        sqliteV1.execSQL("INSERT INTO notifications VALUES ('ntf_1', 'biz_1', 'Dock Ready', 'Berth 4 clear', 'INFO', 0, 1005)")
        sqliteV1.execSQL("INSERT INTO audit_events VALUES ('aud_1', 'owner_abc', 'OWNER', 'biz_1', 'BUSINESS_CREATED', 'SUCCESS', 'Legacy v1 audit', 1006)")
        sqliteV1.execSQL("INSERT INTO automation_rules VALUES ('auto_1', 'biz_1', 'Morning Alert', 'DAILY_BRIEFING', 'Always', 'NOTIFY_OWNER', 0, 1, NULL, 1007)")
        sqliteV1.execSQL("INSERT INTO automation_logs VALUES ('alog_1', 'auto_1', 'Morning Alert', 'biz_1', 1, 'Alert sent locally', 1008)")
        sqliteV1.execSQL("INSERT INTO channel_configs VALUES ('WHATSAPP', '+201000000000', 1, 1008)")
        sqliteV1.execSQL("INSERT INTO assistant_messages VALUES ('msg_1', 'biz_biz_1_ag_1', 'AI', 'ag_1', 'Atlas Ops', 'biz_1', 'Ready', 'ANSWER', NULL, NULL, NULL, 0, 1009)")
        sqliteV1.close()

        val migratedDb = Room.databaseBuilder(context, BizChefsDatabase::class.java, dbName)
            .addMigrations(BizChefsDatabase.MIGRATION_1_2, BizChefsDatabase.MIGRATION_2_3)
            .allowMainThreadQueries()
            .build()

        try {
            assertNotNull(migratedDb.ownerWorkspaceDao().getById("owner_abc"))
            assertEquals(1, migratedDb.businessDao().observeBusinesses().first().size)
            assertEquals(1, migratedDb.financialRecordDao().countForBusiness("biz_1"))
            assertEquals(0, migratedDb.legacyQuarantineDao().count())

            // Legacy PENDING approval must be marked EXPIRED & non-executable
            val pendingLegacy = migratedDb.approvalRequestDao().getById("apr_1")
            assertNotNull(pendingLegacy)
            assertEquals(ApprovalStatus.EXPIRED.name, pendingLegacy!!.status)
            assertEquals("MIGRATION_INVALIDATED_UNVERIFIED_LEGACY", pendingLegacy.executionOutcome)
            assertEquals("system_migration_1_2", pendingLegacy.resolvedBy)
            assertTrue(pendingLegacy.actionId.startsWith("legacy_act_"))
            assertTrue(pendingLegacy.payloadHash.startsWith("legacy_unhashed_"))

            // Historical APPROVED status is preserved
            val histLegacy = migratedDb.approvalRequestDao().getById("apr_hist")
            assertEquals(ApprovalStatus.APPROVED.name, histLegacy!!.status)
            assertEquals("LEGACY_HISTORICAL_APPROVED", histLegacy.executionOutcome)

            // Migration expiration audit event exists alongside original v1 audit
            val audits = migratedDb.auditEventDao().observeRecentEvents().first()
            assertTrue(audits.any { it.action == "BUSINESS_CREATED" })
            assertTrue(audits.any { it.action == "LEGACY_PENDING_APPROVAL_EXPIRED" && it.businessId == "biz_1" })

            // Verify integrity checks
            val wdb = migratedDb.openHelper.writableDatabase
            wdb.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
            wdb.query("PRAGMA integrity_check").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("ok", c.getString(0))
            }
        } finally {
            migratedDb.close()
            dbFile.delete()
        }
    }

    @Test
    fun `migration 1 through 3 quarantines orphaned rows without silent deletion or scope escalation`() = runTest {
        val dbName = "migration_test_orphans_v1_to_v2.db"
        val dbFile: File = context.getDatabasePath(dbName)
        val sqliteV1 = createEmptyV1Database(dbFile)

        // Valid parent workspace & business
        sqliteV1.execSQL("INSERT INTO businesses VALUES ('biz_ok', 'owner_1', 'Valid Co', 'Tech', 'USD', '', 1, 1000)")
        // Invalid business (blank ownerId) -> must be quarantined
        sqliteV1.execSQL("INSERT INTO businesses VALUES ('biz_no_owner', '', 'No Owner Co', 'Retail', 'USD', '', 1, 1001)")
        // Valid & orphaned business_members
        sqliteV1.execSQL("INSERT INTO business_members VALUES ('mem_ok', 'biz_ok', 'Ali', '', 'OPERATOR', 0, 1002)")
        sqliteV1.execSQL("INSERT INTO business_members VALUES ('mem_orphan', 'biz_missing', 'Ghost Member', 'g@x.com', 'VIEWER', 0, 1003)")
        // Valid agent + orphaned business-scoped agent (MUST NOT become businessId=NULL!) + agent with blank ownerId
        sqliteV1.execSQL("INSERT INTO ai_agents VALUES ('ag_ok', 'owner_1', 'biz_ok', 'Valid Agent', 'SALES_AGENT', 'Sales', 'CREATE_TASKS', 1, 'ACTIVE', NULL, 1004)")
        sqliteV1.execSQL("INSERT INTO ai_agents VALUES ('ag_orphan_biz', 'owner_1', 'biz_missing', 'Orphan Scoped Agent', 'FINANCE_ASSISTANT', 'Fin', 'LOG_FINANCE', 1, 'ACTIVE', NULL, 1005)")
        sqliteV1.execSQL("INSERT INTO ai_agents VALUES ('ag_no_owner', '', NULL, 'No Owner Agent', 'PERSONAL_ASSISTANT', 'None', 'READ_TASKS', 1, 'ACTIVE', NULL, 1006)")
        // Tasks: 1 valid, 1 orphaned businessId (quarantined), 1 valid businessId + missing assignedAgentId (repaired SET NULL)
        sqliteV1.execSQL("INSERT INTO business_tasks VALUES ('tsk_ok', 'biz_ok', 'ag_ok', 'Ok Task', '', 'PENDING', 'MEDIUM', 2000, 1007)")
        sqliteV1.execSQL("INSERT INTO business_tasks VALUES ('tsk_orphan_biz', 'biz_missing', NULL, 'Orphan Biz Task', '', 'PENDING', 'HIGH', 2000, 1008)")
        sqliteV1.execSQL("INSERT INTO business_tasks VALUES ('tsk_repaired_ag', 'biz_ok', 'ag_orphan_biz', 'Repaired Task', '', 'PENDING', 'LOW', 2000, 1009)")
        // Approvals: 1 valid pending (expired by migration), 1 orphaned missing agent (quarantined)
        sqliteV1.execSQL("INSERT INTO approval_requests VALUES ('apr_ok', 'biz_ok', 'ag_ok', 'Valid Agent', 'CREATE_TASK', 'Sum', '{}', 'PENDING', 1010, NULL)")
        sqliteV1.execSQL("INSERT INTO approval_requests VALUES ('apr_orphan', 'biz_ok', 'ag_missing', 'Missing Agent', 'CREATE_TASK', 'Orphan Sum', '{}', 'PENDING', 1011, NULL)")
        // Financial records: 1 valid, 1 orphaned missing business (MUST be quarantined verbatim, never dropped)
        sqliteV1.execSQL("INSERT INTO financial_records VALUES ('fin_ok', 'biz_ok', 'REVENUE', 'Ok Rev', 5000, 'USD', 'Owner', 1012)")
        sqliteV1.execSQL("INSERT INTO financial_records VALUES ('fin_orphan', 'biz_missing', 'EXPENSE', 'Lost Expense', 9950, 'EGP', 'Owner', 1013)")
        // Notifications: 1 orphaned businessId -> repaired SET NULL + logged in quarantine
        sqliteV1.execSQL("INSERT INTO notifications VALUES ('ntf_orphan', 'biz_missing', 'Legacy Alert', 'Body', 'WARNING', 0, 1014)")
        // Audit events: 1 orphaned businessId -> preserved with NULL businessId + annotated details + logged in quarantine
        sqliteV1.execSQL("INSERT INTO audit_events VALUES ('aud_orphan', 'owner_1', 'OWNER', 'biz_missing', 'LEGACY_ACT', 'SUCCESS', 'Original detail', 1015)")
        // Automation rules & logs
        sqliteV1.execSQL("INSERT INTO automation_rules VALUES ('auto_ok', 'biz_ok', 'Ok Rule', 'MANUAL_DISPATCH', 'Always', 'NOTIFY_OWNER', 0, 1, NULL, 1016)")
        sqliteV1.execSQL("INSERT INTO automation_rules VALUES ('auto_orphan', 'biz_missing', 'Orphan Rule', 'MANUAL_DISPATCH', 'Always', 'CREATE_TASK', 0, 1, NULL, 1017)")
        sqliteV1.execSQL("INSERT INTO automation_logs VALUES ('alog_ok', 'auto_ok', 'Ok Rule', 'biz_ok', 1, 'Ok', 1018)")
        sqliteV1.execSQL("INSERT INTO automation_logs VALUES ('alog_orphan_rule', 'auto_missing', 'Dead Rule', 'biz_ok', 1, 'Orphaned log', 1019)")
        // Assistant message with dangling agent & business
        sqliteV1.execSQL("INSERT INTO assistant_messages VALUES ('msg_orphan', 'k1', 'AI', 'ag_orphan_biz', 'Old', 'biz_missing', 'Hi', 'ANSWER', NULL, NULL, NULL, 0, 1020)")
        sqliteV1.close()

        val migratedDb = Room.databaseBuilder(context, BizChefsDatabase::class.java, dbName)
            .addMigrations(BizChefsDatabase.MIGRATION_1_2, BizChefsDatabase.MIGRATION_2_3)
            .allowMainThreadQueries()
            .build()

        try {
            val wdb = migratedDb.openHelper.writableDatabase
            val qDao = migratedDb.legacyQuarantineDao()

            // Verify zero silent drops: migrated + QUARANTINED == v1 rows for every quarantined table
            assertEquals(2, countRows(wdb, "businesses") + qDao.countQuarantinedForTable("businesses"))
            assertEquals(2, countRows(wdb, "business_members") + qDao.countQuarantinedForTable("business_members"))
            assertEquals(3, countRows(wdb, "ai_agents") + qDao.countQuarantinedForTable("ai_agents"))
            assertEquals(3, countRows(wdb, "business_tasks") + qDao.countQuarantinedForTable("business_tasks"))
            assertEquals(2, countRows(wdb, "approval_requests") + qDao.countQuarantinedForTable("approval_requests"))
            assertEquals(2, countRows(wdb, "financial_records") + qDao.countQuarantinedForTable("financial_records"))
            assertEquals(2, countRows(wdb, "automation_rules") + qDao.countQuarantinedForTable("automation_rules"))
            assertEquals(2, countRows(wdb, "automation_logs") + qDao.countQuarantinedForTable("automation_logs"))

            // Verify orphaned business-scoped agent was NOT escalated to global Personal Operator
            assertNull(migratedDb.aiAgentDao().getById("ag_orphan_biz"))
            val agQuarantine = qDao.getForTable("ai_agents")
            assertEquals(2, agQuarantine.size)
            assertTrue(agQuarantine.any { it.sourceRowId == "ag_orphan_biz" && it.missingParentId == "biz_missing" && it.rawRowPayload.contains("LOG_FINANCE") })

            // Verify orphaned financial record preserved verbatim in quarantine
            val finQuarantine = qDao.getForTable("financial_records")
            assertEquals(1, finQuarantine.size)
            assertEquals("fin_orphan", finQuarantine.first().sourceRowId)
            assertEquals(QuarantineResolution.QUARANTINED.name, finQuarantine.first().resolution)
            assertTrue(finQuarantine.first().rawRowPayload.contains("amountCents=9950"))

            // Verify REPAIRED_SET_NULL records preserved original refs
            val repairedTask = migratedDb.businessTaskDao().getById("tsk_repaired_ag")
            assertNotNull(repairedTask)
            assertNull(repairedTask!!.assignedAgentId)
            assertTrue(qDao.getForTable("business_tasks").any { it.sourceRowId == "tsk_repaired_ag" && it.resolution == QuarantineResolution.REPAIRED_SET_NULL.name && it.missingParentId == "ag_orphan_biz" })

            val repairedAudit = migratedDb.auditEventDao().observeRecentEvents().first().first { it.id == "aud_orphan" }
            assertNull(repairedAudit.businessId)
            assertTrue(repairedAudit.details.contains("biz_missing"))
            assertTrue(qDao.getForTable("audit_events").any { it.sourceRowId == "aud_orphan" && it.resolution == QuarantineResolution.REPAIRED_SET_NULL.name })

            val repairedMsg = migratedDb.assistantMessageDao().getById("msg_orphan")
            assertNotNull(repairedMsg)
            assertNull(repairedMsg!!.agentId)
            assertNull(repairedMsg.businessId)
            assertTrue(qDao.getForTable("assistant_messages").any { it.sourceRowId == "msg_orphan" && it.resolution == QuarantineResolution.REPAIRED_SET_NULL.name })

            wdb.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
            wdb.query("PRAGMA integrity_check").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("ok", c.getString(0))
            }
        } finally {
            migratedDb.close()
            dbFile.delete()
        }
    }

    @Test
    fun `legacy approval migrated from v1 cannot be executed even if status or expiry is altered`() = runTest {
        val dbName = "migration_legacy_approval_block.db"
        val dbFile: File = context.getDatabasePath(dbName)
        val sqliteV1 = createEmptyV1Database(dbFile)
        sqliteV1.execSQL("INSERT INTO businesses VALUES ('biz_1', 'owner_legacy', 'Atlas Cargo', 'Logistics', 'USD', '', 1, 1000)")
        sqliteV1.execSQL("INSERT INTO ai_agents VALUES ('ag_1', 'owner_legacy', 'biz_1', 'Atlas Ops', 'OPERATIONS_MANAGER', 'Ops', 'READ_TASKS,CREATE_TASKS', 1, 'ACTIVE', NULL, 1001)")
        sqliteV1.execSQL("INSERT INTO approval_requests VALUES ('apr_legacy_1', 'biz_1', 'ag_1', 'Atlas Ops', 'CREATE_TASK', 'Create task: Legacy transfer', '{\"x\":1}', 'PENDING', 1002, NULL)")
        sqliteV1.close()

        val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val migratedDb = Room.databaseBuilder(context, BizChefsDatabase::class.java, dbName)
            .addMigrations(BizChefsDatabase.MIGRATION_1_2, BizChefsDatabase.MIGRATION_2_3)
            .allowMainThreadQueries()
            .build()
        try {
            val runId = UUID.randomUUID().toString()
            val uiDs = PreferenceDataStoreFactory.create(scope = dsScope) { File(tempFolder.root, "ui_$runId.preferences_pb") }
            val vaultDs = PreferenceDataStoreFactory.create(scope = dsScope) { File(tempFolder.root, "vault_$runId.preferences_pb") }
            val uiPrefs = UiPreferences(context, uiDs)
            val vault = VaultPreferences(context, uiPrefs, InMemoryAesGcmCryptoBox(), pbkdf2Iterations = 12_000, dataStore = vaultDs)
            val repo = BizChefsRepository(migratedDb, vault, uiPrefs, AndroidCommunicationRegistry(context))

            // Initialize a workspace and bind a real approval test to that owner + test direct legacy tampering
            repo.initializeOwner("Tariq", "", "4821").getOrThrow()
            val ownerId = repo.sessionFlow.first().ownerId

            // Re-point migrated business/agent to active owner and simulate someone flipping status='PENDING' and future expiresAt
            migratedDb.openHelper.writableDatabase.execSQL(
                "UPDATE businesses SET ownerId = ? WHERE id = 'biz_1'",
                arrayOf<Any>(ownerId)
            )
            migratedDb.openHelper.writableDatabase.execSQL(
                "UPDATE ai_agents SET ownerId = ? WHERE id = 'ag_1'",
                arrayOf<Any>(ownerId)
            )
            migratedDb.openHelper.writableDatabase.execSQL(
                "UPDATE approval_requests SET status = 'PENDING', expiresAt = ? WHERE id = 'apr_legacy_1'",
                arrayOf<Any>(System.currentTimeMillis() + 3_600_000L)
            )

            val res = repo.resolveApproval("apr_legacy_1", approved = true)
            assertTrue(res.isFailure)
            assertTrue(res.exceptionOrNull() is SecurityException)

            val blockedApproval = migratedDb.approvalRequestDao().getById("apr_legacy_1")!!
            assertEquals(ApprovalStatus.EXPIRED.name, blockedApproval.status)
            assertEquals("BLOCKED_UNVERIFIED_LEGACY", blockedApproval.executionOutcome)
            assertEquals(0, repo.tasksFlow.first().size)
            assertTrue(repo.auditEventsFlow.first().any { it.action == "APPROVAL_LEGACY_UNVERIFIED_BLOCKED" })
        } finally {
            migratedDb.close()
            dsScope.cancel()
            dbFile.delete()
        }
    }

    @Test
    fun `fresh v3 install schema and migrated v1 through v2 to v3 schema are structurally identical and match 3_json`() {
        val freshName = "schema_equiv_fresh.db"
        val migratedName = "schema_equiv_migrated.db"
        val freshFile = context.getDatabasePath(freshName)
        val migratedFile = context.getDatabasePath(migratedName)
        freshFile.delete()
        createEmptyV1Database(migratedFile).close()

        val freshDb = Room.databaseBuilder(context, BizChefsDatabase::class.java, freshName)
            .allowMainThreadQueries()
            .build()
        val migratedDb = Room.databaseBuilder(context, BizChefsDatabase::class.java, migratedName)
            .addMigrations(BizChefsDatabase.MIGRATION_1_2, BizChefsDatabase.MIGRATION_2_3)
            .allowMainThreadQueries()
            .build()

        try {
            val freshStructure = inspectSchemaStructure(freshDb.openHelper.writableDatabase)
            val migratedStructure = inspectSchemaStructure(migratedDb.openHelper.writableDatabase)
            assertEquals(freshStructure.keys, migratedStructure.keys)
            assertEquals(14, freshStructure.size)
            freshStructure.forEach { (table, expected) ->
                assertEquals("Column/FK/Index mismatch on table $table", expected, migratedStructure[table])
            }

            // Confirm Room generated the v3 schema export and includes the quarantine table.
            val schemaFile = listOf(
                File("schemas/com.example.data.local.BizChefsDatabase/3.json"),
                File("app/schemas/com.example.data.local.BizChefsDatabase/3.json")
            ).first { it.exists() }
            val schemaJson = schemaFile.readText()
            assertTrue(schemaJson.contains("\"version\": 3"))
            assertTrue(schemaJson.contains("\"tableName\": \"legacy_quarantine\""))
        } finally {
            freshDb.close()
            migratedDb.close()
            freshFile.delete()
            migratedFile.delete()
        }
    }

    @Test
    fun `runtime foreign key policies enforce RESTRICT, SET NULL, and CASCADE independently`() {
        val dbName = "fk_policies_runtime.db"
        val dbFile = context.getDatabasePath(dbName)
        dbFile.delete()
        val db = Room.databaseBuilder(context, BizChefsDatabase::class.java, dbName)
            .addCallback(object : androidx.room.RoomDatabase.Callback() {
                override fun onOpen(db: SupportSQLiteDatabase) {
                    super.onOpen(db)
                    db.execSQL("PRAGMA foreign_keys = ON")
                }
            })
            .allowMainThreadQueries()
            .build()

        try {
            val sdb = db.openHelper.writableDatabase
            sdb.execSQL("INSERT INTO owner_workspaces VALUES ('own_1', 'Owner', 1, 1)")
            sdb.execSQL("INSERT INTO businesses VALUES ('biz_1', 'own_1', 'Co', 'Tech', 'USD', '', 1, 1)")
            sdb.execSQL("INSERT INTO ai_agents VALUES ('ag_1', 'own_1', 'biz_1', 'Agent 1', 'OPERATIONS_MANAGER', '', 'CREATE_TASKS', 1, 'ACTIVE', NULL, 1)")
            sdb.execSQL("INSERT INTO business_tasks VALUES ('tsk_1', 'biz_1', 'ag_1', 'Task', '', 'PENDING', 'LOW', 2, 1)")
            sdb.execSQL("INSERT INTO notifications VALUES ('ntf_1', 'biz_1', 'Ntf', 'Body', 'INFO', 0, 1)")
            sdb.execSQL("INSERT INTO assistant_messages VALUES ('msg_1', 'k', 'AI', 'ag_1', 'Agent 1', 'biz_1', 'Hi', 'ANSWER', NULL, NULL, NULL, NULL, NULL, 0, 1)")
            sdb.execSQL("INSERT INTO automation_rules VALUES ('rule_1', 'biz_1', 'Rule', 'MANUAL_DISPATCH', '', 'NOTIFY_OWNER', 0, 1, 2, NULL, 1)")
            sdb.execSQL("INSERT INTO automation_logs VALUES ('alog_1', 'rule_1', 'Rule', 'biz_1', 'idem_1', 'EXECUTED', 1, 1, 'Done', 1)")

            // 1. RESTRICT blocks deleting business with child tasks/notifications/agents
            assertThrowsFkConstraint {
                sdb.execSQL("DELETE FROM businesses WHERE id = 'biz_1'")
            }

            // 2. CASCADE deletes automation_logs when deleting automation_rules
            sdb.execSQL("DELETE FROM automation_rules WHERE id = 'rule_1'")
            assertEquals(0, countRows(sdb, "automation_logs"))

            // 3. SET NULL clears assignedAgentId on business_tasks & agentId on assistant_messages when agent deleted
            sdb.execSQL("DELETE FROM ai_agents WHERE id = 'ag_1'")
            sdb.query("SELECT assignedAgentId FROM business_tasks WHERE id = 'tsk_1'").use { c ->
                assertTrue(c.moveToFirst())
                assertTrue(c.isNull(0))
            }
            sdb.query("SELECT agentId FROM assistant_messages WHERE id = 'msg_1'").use { c ->
                assertTrue(c.moveToFirst())
                assertTrue(c.isNull(0))
            }

            // 4. Delete task so remaining FK on business_1 is notifications & assistant_messages (both SET NULL)
            sdb.execSQL("DELETE FROM business_tasks WHERE id = 'tsk_1'")
            sdb.execSQL("DELETE FROM businesses WHERE id = 'biz_1'")
            sdb.query("SELECT businessId FROM notifications WHERE id = 'ntf_1'").use { c ->
                assertTrue(c.moveToFirst())
                assertTrue(c.isNull(0))
            }
        } finally {
            db.close()
            dbFile.delete()
        }
    }

    @Test
    fun `mid-migration failure rolls back completely leaving v1 schema and data intact`() {
        val dbName = "migration_rollback_test.db"
        val dbFile = context.getDatabasePath(dbName)
        val sqliteV1 = createEmptyV1Database(dbFile)
        sqliteV1.execSQL("INSERT INTO businesses VALUES ('biz_keep', 'owner_keep', 'Intact Co', 'Logistics', 'USD', '', 1, 1000)")
        sqliteV1.execSQL("INSERT INTO financial_records VALUES ('fin_keep', 'biz_keep', 'REVENUE', 'Keep Rev', 4200, 'USD', 'Owner', 1001)")
        sqliteV1.close()

        val failingMigration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                BizChefsDatabase.MIGRATION_1_2.migrate(db)
                throw IllegalStateException("Simulated disk/power failure before commit")
            }
        }

        val brokenDb = Room.databaseBuilder(context, BizChefsDatabase::class.java, dbName)
            .addMigrations(failingMigration)
            .allowMainThreadQueries()
            .build()

        var failedAsExpected = false
        try {
            brokenDb.openHelper.writableDatabase
        } catch (_: IllegalStateException) {
            failedAsExpected = true
        } finally {
            brokenDb.close()
        }
        assertTrue(failedAsExpected)

        // Inspect raw SQLite file directly: must still be at version 1 with original v1 rows untouched!
        val checkV1 = SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
        try {
            assertEquals(1, checkV1.version)
            checkV1.rawQuery("SELECT COUNT(*) FROM businesses WHERE id = 'biz_keep'", null).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(1, c.getInt(0))
            }
            checkV1.rawQuery("SELECT COUNT(*) FROM financial_records WHERE id = 'fin_keep'", null).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(1, c.getInt(0))
            }
            // legacy_quarantine must not exist because transaction rolled back
            checkV1.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'legacy_quarantine'", null).use { c ->
                assertFalse(c.moveToFirst())
            }
        } finally {
            checkV1.close()
            dbFile.delete()
        }
    }

    @Test
    fun `business with financial or audit records cannot be deleted and soft-deactivation keeps owner ledger visible`() = runTest {
        val db = Room.inMemoryDatabaseBuilder(context, BizChefsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            val runId = UUID.randomUUID().toString()
            val uiDs = PreferenceDataStoreFactory.create(scope = dsScope) {
                File(tempFolder.root, "ui_$runId.preferences_pb")
            }
            val vaultDs = PreferenceDataStoreFactory.create(scope = dsScope) {
                File(tempFolder.root, "vault_$runId.preferences_pb")
            }
            val uiPrefs = UiPreferences(context, uiDs)
            val repo = BizChefsRepository(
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
            repo.initializeOwner("Tariq", "", "4821").getOrThrow()
            val biz = repo.createBusiness("Momento Cafe", "Hospitality", "EGP", "Flagship").getOrThrow()
            repo.logFinancialRecord(biz.id, LedgerEntryType.REVENUE, "Espresso Sales", "1250.75", "EGP").getOrThrow()

            val deleteAttempt = repo.deleteBusinessIfEmpty(biz.id)
            assertTrue("Business with ledger/audit history must not be deletable", deleteAttempt.isFailure)

            // Soft deactivation hides active business while preserving owner-visible immutable records
            assertTrue(repo.deactivateBusiness(biz.id).isSuccess)
            assertTrue(repo.businessesFlow.first().isEmpty())
            assertEquals(1, db.financialRecordDao().countForBusiness(biz.id))
            assertEquals(1, repo.financialRecordsFlow.first().size)
            assertTrue(db.auditEventDao().countForBusiness(biz.id) >= 2)
        } finally {
            db.close()
            dsScope.cancel()
        }
    }

    @Test
    fun `audit scrubber redacts sensitive tokens and PIN patterns`() {
        val raw = "Unlock error pin=4821 token:secret_xyz_123 password=qwerty"
        val scrubbed = AuthorizationGuard.scrubForAudit(raw)
        assertFalse(scrubbed.contains("4821"))
        assertFalse(scrubbed.contains("secret_xyz_123"))
        assertFalse(scrubbed.contains("qwerty"))
        assertTrue(scrubbed.contains("[REDACTED]"))
    }

    private fun assertThrowsFkConstraint(block: () -> Unit) {
        var blocked = false
        try {
            block()
        } catch (_: SQLiteConstraintException) {
            blocked = true
        } catch (_: android.database.SQLException) {
            blocked = true
        }
        assertTrue("Expected SQLite foreign key constraint exception", blocked)
    }

    private data class ColumnDesc(val name: String, val type: String, val notNull: Boolean, val pk: Int)
    private data class FkDesc(val table: String, val from: String, val to: String, val onUpdate: String, val onDelete: String)
    private data class IndexDesc(val name: String, val unique: Boolean, val columns: List<String>)
    private data class TableStructure(
        val columns: List<ColumnDesc>,
        val foreignKeys: List<FkDesc>,
        val indexes: List<IndexDesc>
    )
}
}{TABLE_NAME}", table))
            }
        }
        val setup = database.getJSONArray("setupQueries")
        for (i in 0 until setup.length()) sqlite.execSQL(setup.getString(i))
        sqlite.execSQL("INSERT INTO owner_workspaces(ownerId, ownerName, createdAt, updatedAt) VALUES('owner_v2', 'Owner', 1, 1)")
        sqlite.execSQL("INSERT INTO businesses(id, ownerId, name, industry, currency, description, active, createdAt) VALUES('biz_v2', 'owner_v2', 'Existing business', 'cafe', 'EGP', '', 1, 1)")
        sqlite.execSQL("INSERT INTO financial_records(id, businessId, entryType, title, amountCents, currency, verifiedSource, recordedAt) VALUES('fin_v2', 'biz_v2', 'INCOME', 'Existing ledger row', 12345, 'EGP', 'manual', 2)")
        sqlite.execSQL("INSERT INTO audit_events(id, actorId, actorRole, businessId, action, outcome, details, timestamp) VALUES('audit_v2', 'owner_v2', 'OWNER', 'biz_v2', 'V2_SEED', 'SUCCESS', 'preserve me', 3)")
        sqlite.version = 2
        return sqlite
    }

    private fun countRows(db: SupportSQLiteDatabase, table: String): Int {
        db.query("SELECT COUNT(*) FROM `$table`").use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    private fun inspectSchemaStructure(db: SupportSQLiteDatabase): Map<String, TableStructure> {
        val tables = mutableListOf<String>()
        db.query(
            "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name != 'android_metadata' AND name != 'room_master_table' ORDER BY name"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                tables += cursor.getString(0)
            }
        }
        return tables.associateWith { table ->
            val columns = mutableListOf<ColumnDesc>()
            db.query("PRAGMA table_info(`$table`)").use { c ->
                while (c.moveToNext()) {
                    columns += ColumnDesc(
                        name = c.getString(c.getColumnIndexOrThrow("name")),
                        type = c.getString(c.getColumnIndexOrThrow("type")).uppercase(),
                        notNull = c.getInt(c.getColumnIndexOrThrow("notnull")) == 1,
                        pk = c.getInt(c.getColumnIndexOrThrow("pk"))
                    )
                }
            }
            val fks = mutableListOf<FkDesc>()
            db.query("PRAGMA foreign_key_list(`$table`)").use { c ->
                while (c.moveToNext()) {
                    fks += FkDesc(
                        table = c.getString(c.getColumnIndexOrThrow("table")),
                        from = c.getString(c.getColumnIndexOrThrow("from")),
                        to = c.getString(c.getColumnIndexOrThrow("to")),
                        onUpdate = c.getString(c.getColumnIndexOrThrow("on_update")).uppercase(),
                        onDelete = c.getString(c.getColumnIndexOrThrow("on_delete")).uppercase()
                    )
                }
            }
            val indexes = mutableListOf<IndexDesc>()
            db.query("PRAGMA index_list(`$table`)").use { c ->
                while (c.moveToNext()) {
                    val idxName = c.getString(c.getColumnIndexOrThrow("name"))
                    if (idxName.startsWith("sqlite_autoindex_")) continue
                    val unique = c.getInt(c.getColumnIndexOrThrow("unique")) == 1
                    val idxCols = mutableListOf<String>()
                    db.query("PRAGMA index_info(`$idxName`)").use { ic ->
                        while (ic.moveToNext()) {
                            idxCols += ic.getString(ic.getColumnIndexOrThrow("name"))
                        }
                    }
                    indexes += IndexDesc(idxName, unique, idxCols)
                }
            }
            TableStructure(
                columns = columns.sortedBy { it.name },
                foreignKeys = fks.sortedWith(compareBy({ it.table }, { it.from }, { it.to })),
                indexes = indexes.sortedBy { it.name }
            )
        }
    }

    @Test
    fun `migration 1 through 3 preserves valid rows across all 12 tables and invalidates legacy pending approvals`() = runTest {
        val dbName = "migration_test_valid_v1_to_v2.db"
        val dbFile: File = context.getDatabasePath(dbName)
        val sqliteV1 = createEmptyV1Database(dbFile)

        sqliteV1.execSQL("INSERT INTO businesses VALUES ('biz_1', 'owner_abc', 'Atlas Cargo', 'Logistics', 'EGP', 'Freight ops', 1, 1000)")
        sqliteV1.execSQL("INSERT INTO business_members VALUES ('mem_1', 'biz_1', 'Nadia', 'nadia@atlas.example', 'MANAGER', 1, 1001)")
        sqliteV1.execSQL("INSERT INTO ai_agents VALUES ('ag_1', 'owner_abc', 'biz_1', 'Atlas Ops', 'OPERATIONS_MANAGER', 'Ops', 'READ_TASKS,CREATE_TASKS', 1, 'ACTIVE', NULL, 1002)")
        sqliteV1.execSQL("INSERT INTO business_tasks VALUES ('tsk_1', 'biz_1', 'ag_1', 'Verify customs docs', 'Port A', 'PENDING', 'HIGH', 2000, 1003)")
        sqliteV1.execSQL("INSERT INTO approval_requests VALUES ('apr_1', 'biz_1', 'ag_1', 'Atlas Ops', 'CREATE_TASK', 'Create task: Verify invoice', '{}', 'PENDING', 1004, NULL)")
        sqliteV1.execSQL("INSERT INTO approval_requests VALUES ('apr_hist', 'biz_1', 'ag_1', 'Atlas Ops', 'CREATE_TASK', 'Create task: Old item', '{}', 'APPROVED', 900, 950)")
        sqliteV1.execSQL("INSERT INTO financial_records VALUES ('fin_1', 'biz_1', 'REVENUE', 'Q1 Shipment', 250050, 'EGP', 'Owner Manual Entry', 1005)")
        sqliteV1.execSQL("INSERT INTO notifications VALUES ('ntf_1', 'biz_1', 'Dock Ready', 'Berth 4 clear', 'INFO', 0, 1005)")
        sqliteV1.execSQL("INSERT INTO audit_events VALUES ('aud_1', 'owner_abc', 'OWNER', 'biz_1', 'BUSINESS_CREATED', 'SUCCESS', 'Legacy v1 audit', 1006)")
        sqliteV1.execSQL("INSERT INTO automation_rules VALUES ('auto_1', 'biz_1', 'Morning Alert', 'DAILY_BRIEFING', 'Always', 'NOTIFY_OWNER', 0, 1, NULL, 1007)")
        sqliteV1.execSQL("INSERT INTO automation_logs VALUES ('alog_1', 'auto_1', 'Morning Alert', 'biz_1', 1, 'Alert sent locally', 1008)")
        sqliteV1.execSQL("INSERT INTO channel_configs VALUES ('WHATSAPP', '+201000000000', 1, 1008)")
        sqliteV1.execSQL("INSERT INTO assistant_messages VALUES ('msg_1', 'biz_biz_1_ag_1', 'AI', 'ag_1', 'Atlas Ops', 'biz_1', 'Ready', 'ANSWER', NULL, NULL, NULL, 0, 1009)")
        sqliteV1.close()

        val migratedDb = Room.databaseBuilder(context, BizChefsDatabase::class.java, dbName)
            .addMigrations(BizChefsDatabase.MIGRATION_1_2, BizChefsDatabase.MIGRATION_2_3)
            .allowMainThreadQueries()
            .build()

        try {
            assertNotNull(migratedDb.ownerWorkspaceDao().getById("owner_abc"))
            assertEquals(1, migratedDb.businessDao().observeBusinesses().first().size)
            assertEquals(1, migratedDb.financialRecordDao().countForBusiness("biz_1"))
            assertEquals(0, migratedDb.legacyQuarantineDao().count())

            // Legacy PENDING approval must be marked EXPIRED & non-executable
            val pendingLegacy = migratedDb.approvalRequestDao().getById("apr_1")
            assertNotNull(pendingLegacy)
            assertEquals(ApprovalStatus.EXPIRED.name, pendingLegacy!!.status)
            assertEquals("MIGRATION_INVALIDATED_UNVERIFIED_LEGACY", pendingLegacy.executionOutcome)
            assertEquals("system_migration_1_2", pendingLegacy.resolvedBy)
            assertTrue(pendingLegacy.actionId.startsWith("legacy_act_"))
            assertTrue(pendingLegacy.payloadHash.startsWith("legacy_unhashed_"))

            // Historical APPROVED status is preserved
            val histLegacy = migratedDb.approvalRequestDao().getById("apr_hist")
            assertEquals(ApprovalStatus.APPROVED.name, histLegacy!!.status)
            assertEquals("LEGACY_HISTORICAL_APPROVED", histLegacy.executionOutcome)

            // Migration expiration audit event exists alongside original v1 audit
            val audits = migratedDb.auditEventDao().observeRecentEvents().first()
            assertTrue(audits.any { it.action == "BUSINESS_CREATED" })
            assertTrue(audits.any { it.action == "LEGACY_PENDING_APPROVAL_EXPIRED" && it.businessId == "biz_1" })

            // Verify integrity checks
            val wdb = migratedDb.openHelper.writableDatabase
            wdb.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
            wdb.query("PRAGMA integrity_check").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("ok", c.getString(0))
            }
        } finally {
            migratedDb.close()
            dbFile.delete()
        }
    }

    @Test
    fun `migration 1 through 3 quarantines orphaned rows without silent deletion or scope escalation`() = runTest {
        val dbName = "migration_test_orphans_v1_to_v2.db"
        val dbFile: File = context.getDatabasePath(dbName)
        val sqliteV1 = createEmptyV1Database(dbFile)

        // Valid parent workspace & business
        sqliteV1.execSQL("INSERT INTO businesses VALUES ('biz_ok', 'owner_1', 'Valid Co', 'Tech', 'USD', '', 1, 1000)")
        // Invalid business (blank ownerId) -> must be quarantined
        sqliteV1.execSQL("INSERT INTO businesses VALUES ('biz_no_owner', '', 'No Owner Co', 'Retail', 'USD', '', 1, 1001)")
        // Valid & orphaned business_members
        sqliteV1.execSQL("INSERT INTO business_members VALUES ('mem_ok', 'biz_ok', 'Ali', '', 'OPERATOR', 0, 1002)")
        sqliteV1.execSQL("INSERT INTO business_members VALUES ('mem_orphan', 'biz_missing', 'Ghost Member', 'g@x.com', 'VIEWER', 0, 1003)")
        // Valid agent + orphaned business-scoped agent (MUST NOT become businessId=NULL!) + agent with blank ownerId
        sqliteV1.execSQL("INSERT INTO ai_agents VALUES ('ag_ok', 'owner_1', 'biz_ok', 'Valid Agent', 'SALES_AGENT', 'Sales', 'CREATE_TASKS', 1, 'ACTIVE', NULL, 1004)")
        sqliteV1.execSQL("INSERT INTO ai_agents VALUES ('ag_orphan_biz', 'owner_1', 'biz_missing', 'Orphan Scoped Agent', 'FINANCE_ASSISTANT', 'Fin', 'LOG_FINANCE', 1, 'ACTIVE', NULL, 1005)")
        sqliteV1.execSQL("INSERT INTO ai_agents VALUES ('ag_no_owner', '', NULL, 'No Owner Agent', 'PERSONAL_ASSISTANT', 'None', 'READ_TASKS', 1, 'ACTIVE', NULL, 1006)")
        // Tasks: 1 valid, 1 orphaned businessId (quarantined), 1 valid businessId + missing assignedAgentId (repaired SET NULL)
        sqliteV1.execSQL("INSERT INTO business_tasks VALUES ('tsk_ok', 'biz_ok', 'ag_ok', 'Ok Task', '', 'PENDING', 'MEDIUM', 2000, 1007)")
        sqliteV1.execSQL("INSERT INTO business_tasks VALUES ('tsk_orphan_biz', 'biz_missing', NULL, 'Orphan Biz Task', '', 'PENDING', 'HIGH', 2000, 1008)")
        sqliteV1.execSQL("INSERT INTO business_tasks VALUES ('tsk_repaired_ag', 'biz_ok', 'ag_orphan_biz', 'Repaired Task', '', 'PENDING', 'LOW', 2000, 1009)")
        // Approvals: 1 valid pending (expired by migration), 1 orphaned missing agent (quarantined)
        sqliteV1.execSQL("INSERT INTO approval_requests VALUES ('apr_ok', 'biz_ok', 'ag_ok', 'Valid Agent', 'CREATE_TASK', 'Sum', '{}', 'PENDING', 1010, NULL)")
        sqliteV1.execSQL("INSERT INTO approval_requests VALUES ('apr_orphan', 'biz_ok', 'ag_missing', 'Missing Agent', 'CREATE_TASK', 'Orphan Sum', '{}', 'PENDING', 1011, NULL)")
        // Financial records: 1 valid, 1 orphaned missing business (MUST be quarantined verbatim, never dropped)
        sqliteV1.execSQL("INSERT INTO financial_records VALUES ('fin_ok', 'biz_ok', 'REVENUE', 'Ok Rev', 5000, 'USD', 'Owner', 1012)")
        sqliteV1.execSQL("INSERT INTO financial_records VALUES ('fin_orphan', 'biz_missing', 'EXPENSE', 'Lost Expense', 9950, 'EGP', 'Owner', 1013)")
        // Notifications: 1 orphaned businessId -> repaired SET NULL + logged in quarantine
        sqliteV1.execSQL("INSERT INTO notifications VALUES ('ntf_orphan', 'biz_missing', 'Legacy Alert', 'Body', 'WARNING', 0, 1014)")
        // Audit events: 1 orphaned businessId -> preserved with NULL businessId + annotated details + logged in quarantine
        sqliteV1.execSQL("INSERT INTO audit_events VALUES ('aud_orphan', 'owner_1', 'OWNER', 'biz_missing', 'LEGACY_ACT', 'SUCCESS', 'Original detail', 1015)")
        // Automation rules & logs
        sqliteV1.execSQL("INSERT INTO automation_rules VALUES ('auto_ok', 'biz_ok', 'Ok Rule', 'MANUAL_DISPATCH', 'Always', 'NOTIFY_OWNER', 0, 1, NULL, 1016)")
        sqliteV1.execSQL("INSERT INTO automation_rules VALUES ('auto_orphan', 'biz_missing', 'Orphan Rule', 'MANUAL_DISPATCH', 'Always', 'CREATE_TASK', 0, 1, NULL, 1017)")
        sqliteV1.execSQL("INSERT INTO automation_logs VALUES ('alog_ok', 'auto_ok', 'Ok Rule', 'biz_ok', 1, 'Ok', 1018)")
        sqliteV1.execSQL("INSERT INTO automation_logs VALUES ('alog_orphan_rule', 'auto_missing', 'Dead Rule', 'biz_ok', 1, 'Orphaned log', 1019)")
        // Assistant message with dangling agent & business
        sqliteV1.execSQL("INSERT INTO assistant_messages VALUES ('msg_orphan', 'k1', 'AI', 'ag_orphan_biz', 'Old', 'biz_missing', 'Hi', 'ANSWER', NULL, NULL, NULL, 0, 1020)")
        sqliteV1.close()

        val migratedDb = Room.databaseBuilder(context, BizChefsDatabase::class.java, dbName)
            .addMigrations(BizChefsDatabase.MIGRATION_1_2, BizChefsDatabase.MIGRATION_2_3)
            .allowMainThreadQueries()
            .build()

        try {
            val wdb = migratedDb.openHelper.writableDatabase
            val qDao = migratedDb.legacyQuarantineDao()

            // Verify zero silent drops: migrated + QUARANTINED == v1 rows for every quarantined table
            assertEquals(2, countRows(wdb, "businesses") + qDao.countQuarantinedForTable("businesses"))
            assertEquals(2, countRows(wdb, "business_members") + qDao.countQuarantinedForTable("business_members"))
            assertEquals(3, countRows(wdb, "ai_agents") + qDao.countQuarantinedForTable("ai_agents"))
            assertEquals(3, countRows(wdb, "business_tasks") + qDao.countQuarantinedForTable("business_tasks"))
            assertEquals(2, countRows(wdb, "approval_requests") + qDao.countQuarantinedForTable("approval_requests"))
            assertEquals(2, countRows(wdb, "financial_records") + qDao.countQuarantinedForTable("financial_records"))
            assertEquals(2, countRows(wdb, "automation_rules") + qDao.countQuarantinedForTable("automation_rules"))
            assertEquals(2, countRows(wdb, "automation_logs") + qDao.countQuarantinedForTable("automation_logs"))

            // Verify orphaned business-scoped agent was NOT escalated to global Personal Operator
            assertNull(migratedDb.aiAgentDao().getById("ag_orphan_biz"))
            val agQuarantine = qDao.getForTable("ai_agents")
            assertEquals(2, agQuarantine.size)
            assertTrue(agQuarantine.any { it.sourceRowId == "ag_orphan_biz" && it.missingParentId == "biz_missing" && it.rawRowPayload.contains("LOG_FINANCE") })

            // Verify orphaned financial record preserved verbatim in quarantine
            val finQuarantine = qDao.getForTable("financial_records")
            assertEquals(1, finQuarantine.size)
            assertEquals("fin_orphan", finQuarantine.first().sourceRowId)
            assertEquals(QuarantineResolution.QUARANTINED.name, finQuarantine.first().resolution)
            assertTrue(finQuarantine.first().rawRowPayload.contains("amountCents=9950"))

            // Verify REPAIRED_SET_NULL records preserved original refs
            val repairedTask = migratedDb.businessTaskDao().getById("tsk_repaired_ag")
            assertNotNull(repairedTask)
            assertNull(repairedTask!!.assignedAgentId)
            assertTrue(qDao.getForTable("business_tasks").any { it.sourceRowId == "tsk_repaired_ag" && it.resolution == QuarantineResolution.REPAIRED_SET_NULL.name && it.missingParentId == "ag_orphan_biz" })

            val repairedAudit = migratedDb.auditEventDao().observeRecentEvents().first().first { it.id == "aud_orphan" }
            assertNull(repairedAudit.businessId)
            assertTrue(repairedAudit.details.contains("biz_missing"))
            assertTrue(qDao.getForTable("audit_events").any { it.sourceRowId == "aud_orphan" && it.resolution == QuarantineResolution.REPAIRED_SET_NULL.name })

            val repairedMsg = migratedDb.assistantMessageDao().getById("msg_orphan")
            assertNotNull(repairedMsg)
            assertNull(repairedMsg!!.agentId)
            assertNull(repairedMsg.businessId)
            assertTrue(qDao.getForTable("assistant_messages").any { it.sourceRowId == "msg_orphan" && it.resolution == QuarantineResolution.REPAIRED_SET_NULL.name })

            wdb.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
            wdb.query("PRAGMA integrity_check").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("ok", c.getString(0))
            }
        } finally {
            migratedDb.close()
            dbFile.delete()
        }
    }

    @Test
    fun `legacy approval migrated from v1 cannot be executed even if status or expiry is altered`() = runTest {
        val dbName = "migration_legacy_approval_block.db"
        val dbFile: File = context.getDatabasePath(dbName)
        val sqliteV1 = createEmptyV1Database(dbFile)
        sqliteV1.execSQL("INSERT INTO businesses VALUES ('biz_1', 'owner_legacy', 'Atlas Cargo', 'Logistics', 'USD', '', 1, 1000)")
        sqliteV1.execSQL("INSERT INTO ai_agents VALUES ('ag_1', 'owner_legacy', 'biz_1', 'Atlas Ops', 'OPERATIONS_MANAGER', 'Ops', 'READ_TASKS,CREATE_TASKS', 1, 'ACTIVE', NULL, 1001)")
        sqliteV1.execSQL("INSERT INTO approval_requests VALUES ('apr_legacy_1', 'biz_1', 'ag_1', 'Atlas Ops', 'CREATE_TASK', 'Create task: Legacy transfer', '{\"x\":1}', 'PENDING', 1002, NULL)")
        sqliteV1.close()

        val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val migratedDb = Room.databaseBuilder(context, BizChefsDatabase::class.java, dbName)
            .addMigrations(BizChefsDatabase.MIGRATION_1_2, BizChefsDatabase.MIGRATION_2_3)
            .allowMainThreadQueries()
            .build()
        try {
            val runId = UUID.randomUUID().toString()
            val uiDs = PreferenceDataStoreFactory.create(scope = dsScope) { File(tempFolder.root, "ui_$runId.preferences_pb") }
            val vaultDs = PreferenceDataStoreFactory.create(scope = dsScope) { File(tempFolder.root, "vault_$runId.preferences_pb") }
            val uiPrefs = UiPreferences(context, uiDs)
            val vault = VaultPreferences(context, uiPrefs, InMemoryAesGcmCryptoBox(), pbkdf2Iterations = 12_000, dataStore = vaultDs)
            val repo = BizChefsRepository(migratedDb, vault, uiPrefs, AndroidCommunicationRegistry(context))

            // Initialize a workspace and bind a real approval test to that owner + test direct legacy tampering
            repo.initializeOwner("Tariq", "", "4821").getOrThrow()
            val ownerId = repo.sessionFlow.first().ownerId

            // Re-point migrated business/agent to active owner and simulate someone flipping status='PENDING' and future expiresAt
            migratedDb.openHelper.writableDatabase.execSQL(
                "UPDATE businesses SET ownerId = ? WHERE id = 'biz_1'",
                arrayOf<Any>(ownerId)
            )
            migratedDb.openHelper.writableDatabase.execSQL(
                "UPDATE ai_agents SET ownerId = ? WHERE id = 'ag_1'",
                arrayOf<Any>(ownerId)
            )
            migratedDb.openHelper.writableDatabase.execSQL(
                "UPDATE approval_requests SET status = 'PENDING', expiresAt = ? WHERE id = 'apr_legacy_1'",
                arrayOf<Any>(System.currentTimeMillis() + 3_600_000L)
            )

            val res = repo.resolveApproval("apr_legacy_1", approved = true)
            assertTrue(res.isFailure)
            assertTrue(res.exceptionOrNull() is SecurityException)

            val blockedApproval = migratedDb.approvalRequestDao().getById("apr_legacy_1")!!
            assertEquals(ApprovalStatus.EXPIRED.name, blockedApproval.status)
            assertEquals("BLOCKED_UNVERIFIED_LEGACY", blockedApproval.executionOutcome)
            assertEquals(0, repo.tasksFlow.first().size)
            assertTrue(repo.auditEventsFlow.first().any { it.action == "APPROVAL_LEGACY_UNVERIFIED_BLOCKED" })
        } finally {
            migratedDb.close()
            dsScope.cancel()
            dbFile.delete()
        }
    }

    @Test
    fun `fresh v3 install schema and migrated v1 through v2 to v3 schema are structurally identical and match 3_json`() {
        val freshName = "schema_equiv_fresh.db"
        val migratedName = "schema_equiv_migrated.db"
        val freshFile = context.getDatabasePath(freshName)
        val migratedFile = context.getDatabasePath(migratedName)
        freshFile.delete()
        createEmptyV1Database(migratedFile).close()

        val freshDb = Room.databaseBuilder(context, BizChefsDatabase::class.java, freshName)
            .allowMainThreadQueries()
            .build()
        val migratedDb = Room.databaseBuilder(context, BizChefsDatabase::class.java, migratedName)
            .addMigrations(BizChefsDatabase.MIGRATION_1_2, BizChefsDatabase.MIGRATION_2_3)
            .allowMainThreadQueries()
            .build()

        try {
            val freshStructure = inspectSchemaStructure(freshDb.openHelper.writableDatabase)
            val migratedStructure = inspectSchemaStructure(migratedDb.openHelper.writableDatabase)
            assertEquals(freshStructure.keys, migratedStructure.keys)
            assertEquals(14, freshStructure.size)
            freshStructure.forEach { (table, expected) ->
                assertEquals("Column/FK/Index mismatch on table $table", expected, migratedStructure[table])
            }

            // Confirm Room generated the v3 schema export and includes the quarantine table.
            val schemaFile = listOf(
                File("schemas/com.example.data.local.BizChefsDatabase/3.json"),
                File("app/schemas/com.example.data.local.BizChefsDatabase/3.json")
            ).first { it.exists() }
            val schemaJson = schemaFile.readText()
            assertTrue(schemaJson.contains("\"version\": 3"))
            assertTrue(schemaJson.contains("\"tableName\": \"legacy_quarantine\""))
        } finally {
            freshDb.close()
            migratedDb.close()
            freshFile.delete()
            migratedFile.delete()
        }
    }

    @Test
    fun `runtime foreign key policies enforce RESTRICT, SET NULL, and CASCADE independently`() {
        val dbName = "fk_policies_runtime.db"
        val dbFile = context.getDatabasePath(dbName)
        dbFile.delete()
        val db = Room.databaseBuilder(context, BizChefsDatabase::class.java, dbName)
            .addCallback(object : androidx.room.RoomDatabase.Callback() {
                override fun onOpen(db: SupportSQLiteDatabase) {
                    super.onOpen(db)
                    db.execSQL("PRAGMA foreign_keys = ON")
                }
            })
            .allowMainThreadQueries()
            .build()

        try {
            val sdb = db.openHelper.writableDatabase
            sdb.execSQL("INSERT INTO owner_workspaces VALUES ('own_1', 'Owner', 1, 1)")
            sdb.execSQL("INSERT INTO businesses VALUES ('biz_1', 'own_1', 'Co', 'Tech', 'USD', '', 1, 1)")
            sdb.execSQL("INSERT INTO ai_agents VALUES ('ag_1', 'own_1', 'biz_1', 'Agent 1', 'OPERATIONS_MANAGER', '', 'CREATE_TASKS', 1, 'ACTIVE', NULL, 1)")
            sdb.execSQL("INSERT INTO business_tasks VALUES ('tsk_1', 'biz_1', 'ag_1', 'Task', '', 'PENDING', 'LOW', 2, 1)")
            sdb.execSQL("INSERT INTO notifications VALUES ('ntf_1', 'biz_1', 'Ntf', 'Body', 'INFO', 0, 1)")
            sdb.execSQL("INSERT INTO assistant_messages VALUES ('msg_1', 'k', 'AI', 'ag_1', 'Agent 1', 'biz_1', 'Hi', 'ANSWER', NULL, NULL, NULL, NULL, NULL, 0, 1)")
            sdb.execSQL("INSERT INTO automation_rules VALUES ('rule_1', 'biz_1', 'Rule', 'MANUAL_DISPATCH', '', 'NOTIFY_OWNER', 0, 1, 2, NULL, 1)")
            sdb.execSQL("INSERT INTO automation_logs VALUES ('alog_1', 'rule_1', 'Rule', 'biz_1', 'idem_1', 'EXECUTED', 1, 1, 'Done', 1)")

            // 1. RESTRICT blocks deleting business with child tasks/notifications/agents
            assertThrowsFkConstraint {
                sdb.execSQL("DELETE FROM businesses WHERE id = 'biz_1'")
            }

            // 2. CASCADE deletes automation_logs when deleting automation_rules
            sdb.execSQL("DELETE FROM automation_rules WHERE id = 'rule_1'")
            assertEquals(0, countRows(sdb, "automation_logs"))

            // 3. SET NULL clears assignedAgentId on business_tasks & agentId on assistant_messages when agent deleted
            sdb.execSQL("DELETE FROM ai_agents WHERE id = 'ag_1'")
            sdb.query("SELECT assignedAgentId FROM business_tasks WHERE id = 'tsk_1'").use { c ->
                assertTrue(c.moveToFirst())
                assertTrue(c.isNull(0))
            }
            sdb.query("SELECT agentId FROM assistant_messages WHERE id = 'msg_1'").use { c ->
                assertTrue(c.moveToFirst())
                assertTrue(c.isNull(0))
            }

            // 4. Delete task so remaining FK on business_1 is notifications & assistant_messages (both SET NULL)
            sdb.execSQL("DELETE FROM business_tasks WHERE id = 'tsk_1'")
            sdb.execSQL("DELETE FROM businesses WHERE id = 'biz_1'")
            sdb.query("SELECT businessId FROM notifications WHERE id = 'ntf_1'").use { c ->
                assertTrue(c.moveToFirst())
                assertTrue(c.isNull(0))
            }
        } finally {
            db.close()
            dbFile.delete()
        }
    }

    @Test
    fun `mid-migration failure rolls back completely leaving v1 schema and data intact`() {
        val dbName = "migration_rollback_test.db"
        val dbFile = context.getDatabasePath(dbName)
        val sqliteV1 = createEmptyV1Database(dbFile)
        sqliteV1.execSQL("INSERT INTO businesses VALUES ('biz_keep', 'owner_keep', 'Intact Co', 'Logistics', 'USD', '', 1, 1000)")
        sqliteV1.execSQL("INSERT INTO financial_records VALUES ('fin_keep', 'biz_keep', 'REVENUE', 'Keep Rev', 4200, 'USD', 'Owner', 1001)")
        sqliteV1.close()

        val failingMigration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                BizChefsDatabase.MIGRATION_1_2.migrate(db)
                throw IllegalStateException("Simulated disk/power failure before commit")
            }
        }

        val brokenDb = Room.databaseBuilder(context, BizChefsDatabase::class.java, dbName)
            .addMigrations(failingMigration)
            .allowMainThreadQueries()
            .build()

        var failedAsExpected = false
        try {
            brokenDb.openHelper.writableDatabase
        } catch (_: IllegalStateException) {
            failedAsExpected = true
        } finally {
            brokenDb.close()
        }
        assertTrue(failedAsExpected)

        // Inspect raw SQLite file directly: must still be at version 1 with original v1 rows untouched!
        val checkV1 = SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
        try {
            assertEquals(1, checkV1.version)
            checkV1.rawQuery("SELECT COUNT(*) FROM businesses WHERE id = 'biz_keep'", null).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(1, c.getInt(0))
            }
            checkV1.rawQuery("SELECT COUNT(*) FROM financial_records WHERE id = 'fin_keep'", null).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(1, c.getInt(0))
            }
            // legacy_quarantine must not exist because transaction rolled back
            checkV1.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'legacy_quarantine'", null).use { c ->
                assertFalse(c.moveToFirst())
            }
        } finally {
            checkV1.close()
            dbFile.delete()
        }
    }

    @Test
    fun `business with financial or audit records cannot be deleted and soft-deactivation keeps owner ledger visible`() = runTest {
        val db = Room.inMemoryDatabaseBuilder(context, BizChefsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            val runId = UUID.randomUUID().toString()
            val uiDs = PreferenceDataStoreFactory.create(scope = dsScope) {
                File(tempFolder.root, "ui_$runId.preferences_pb")
            }
            val vaultDs = PreferenceDataStoreFactory.create(scope = dsScope) {
                File(tempFolder.root, "vault_$runId.preferences_pb")
            }
            val uiPrefs = UiPreferences(context, uiDs)
            val repo = BizChefsRepository(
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
            repo.initializeOwner("Tariq", "", "4821").getOrThrow()
            val biz = repo.createBusiness("Momento Cafe", "Hospitality", "EGP", "Flagship").getOrThrow()
            repo.logFinancialRecord(biz.id, LedgerEntryType.REVENUE, "Espresso Sales", "1250.75", "EGP").getOrThrow()

            val deleteAttempt = repo.deleteBusinessIfEmpty(biz.id)
            assertTrue("Business with ledger/audit history must not be deletable", deleteAttempt.isFailure)

            // Soft deactivation hides active business while preserving owner-visible immutable records
            assertTrue(repo.deactivateBusiness(biz.id).isSuccess)
            assertTrue(repo.businessesFlow.first().isEmpty())
            assertEquals(1, db.financialRecordDao().countForBusiness(biz.id))
            assertEquals(1, repo.financialRecordsFlow.first().size)
            assertTrue(db.auditEventDao().countForBusiness(biz.id) >= 2)
        } finally {
            db.close()
            dsScope.cancel()
        }
    }

    @Test
    fun `audit scrubber redacts sensitive tokens and PIN patterns`() {
        val raw = "Unlock error pin=4821 token:secret_xyz_123 password=qwerty"
        val scrubbed = AuthorizationGuard.scrubForAudit(raw)
        assertFalse(scrubbed.contains("4821"))
        assertFalse(scrubbed.contains("secret_xyz_123"))
        assertFalse(scrubbed.contains("qwerty"))
        assertTrue(scrubbed.contains("[REDACTED]"))
    }

    private fun assertThrowsFkConstraint(block: () -> Unit) {
        var blocked = false
        try {
            block()
        } catch (_: SQLiteConstraintException) {
            blocked = true
        } catch (_: android.database.SQLException) {
            blocked = true
        }
        assertTrue("Expected SQLite foreign key constraint exception", blocked)
    }

    private data class ColumnDesc(val name: String, val type: String, val notNull: Boolean, val pk: Int)
    private data class FkDesc(val table: String, val from: String, val to: String, val onUpdate: String, val onDelete: String)
    private data class IndexDesc(val name: String, val unique: Boolean, val columns: List<String>)
    private data class TableStructure(
        val columns: List<ColumnDesc>,
        val foreignKeys: List<FkDesc>,
        val indexes: List<IndexDesc>
    )
}
