package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.comms.AndroidCommunicationRegistry
import com.example.data.local.BizChefsDatabase
import com.example.data.local.UiPreferences
import com.example.data.local.VaultPreferences
import com.example.data.repository.BizChefsRepository
import com.example.domain.model.UserRole
import com.example.security.AuthorizationGuard
import android.database.sqlite.SQLiteConstraintException
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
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

    @Test
    fun `migration 1 to 2 preserves all user records and enforces foreign key integrity`() = runTest {
        val dbName = "migration_test_v1_to_v2.db"
        val dbFile: File = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()
        if (dbFile.exists()) dbFile.delete()

        // Build exact Room v1 database schema matching schemas/1.json and populate realistic v1 rows
        val sqliteV1 = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        sqliteV1.execSQL("CREATE TABLE IF NOT EXISTS `businesses` (`id` TEXT NOT NULL, `ownerId` TEXT NOT NULL, `name` TEXT NOT NULL, `industry` TEXT NOT NULL, `currency` TEXT NOT NULL, `description` TEXT NOT NULL, `active` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        sqliteV1.execSQL("CREATE TABLE IF NOT EXISTS `business_members` (`id` TEXT NOT NULL, `businessId` TEXT NOT NULL, `fullName` TEXT NOT NULL, `email` TEXT NOT NULL, `role` TEXT NOT NULL, `canApproveAgentActions` INTEGER NOT NULL, `addedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        sqliteV1.execSQL("CREATE TABLE IF NOT EXISTS `ai_agents` (`id` TEXT NOT NULL, `ownerId` TEXT NOT NULL, `businessId` TEXT, `name` TEXT NOT NULL, `role` TEXT NOT NULL, `responsibilities` TEXT NOT NULL, `permissionsCsv` TEXT NOT NULL, `requireOwnerApproval` INTEGER NOT NULL, `status` TEXT NOT NULL, `lastActiveAt` INTEGER, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        sqliteV1.execSQL("CREATE TABLE IF NOT EXISTS `business_tasks` (`id` TEXT NOT NULL, `businessId` TEXT, `assignedAgentId` TEXT, `title` TEXT NOT NULL, `notes` TEXT NOT NULL, `status` TEXT NOT NULL, `priority` TEXT NOT NULL, `dueAt` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        sqliteV1.execSQL("CREATE TABLE IF NOT EXISTS `approval_requests` (`id` TEXT NOT NULL, `businessId` TEXT, `agentId` TEXT NOT NULL, `agentName` TEXT NOT NULL, `actionType` TEXT NOT NULL, `summary` TEXT NOT NULL, `payloadJson` TEXT NOT NULL, `status` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `resolvedAt` INTEGER, PRIMARY KEY(`id`))")
        sqliteV1.execSQL("CREATE TABLE IF NOT EXISTS `financial_records` (`id` TEXT NOT NULL, `businessId` TEXT NOT NULL, `entryType` TEXT NOT NULL, `title` TEXT NOT NULL, `amountCents` INTEGER NOT NULL, `currency` TEXT NOT NULL, `verifiedSource` TEXT NOT NULL, `recordedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        sqliteV1.execSQL("CREATE TABLE IF NOT EXISTS `notifications` (`id` TEXT NOT NULL, `businessId` TEXT, `title` TEXT NOT NULL, `body` TEXT NOT NULL, `severity` TEXT NOT NULL, `isRead` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        sqliteV1.execSQL("CREATE TABLE IF NOT EXISTS `audit_events` (`id` TEXT NOT NULL, `actorId` TEXT NOT NULL, `actorRole` TEXT NOT NULL, `businessId` TEXT, `action` TEXT NOT NULL, `outcome` TEXT NOT NULL, `details` TEXT NOT NULL, `timestamp` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        sqliteV1.execSQL("CREATE TABLE IF NOT EXISTS `automation_rules` (`id` TEXT NOT NULL, `businessId` TEXT, `name` TEXT NOT NULL, `trigger` TEXT NOT NULL, `conditionText` TEXT NOT NULL, `action` TEXT NOT NULL, `requireApproval` INTEGER NOT NULL, `enabled` INTEGER NOT NULL, `lastRunAt` INTEGER, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        sqliteV1.execSQL("CREATE TABLE IF NOT EXISTS `automation_logs` (`id` TEXT NOT NULL, `ruleId` TEXT NOT NULL, `ruleName` TEXT NOT NULL, `businessId` TEXT, `succeeded` INTEGER NOT NULL, `message` TEXT NOT NULL, `timestamp` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        sqliteV1.execSQL("CREATE TABLE IF NOT EXISTS `channel_configs` (`channelName` TEXT NOT NULL, `configuredAccount` TEXT NOT NULL, `connected` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`channelName`))")
        sqliteV1.execSQL("CREATE TABLE IF NOT EXISTS `assistant_messages` (`id` TEXT NOT NULL, `conversationKey` TEXT NOT NULL, `sender` TEXT NOT NULL, `agentId` TEXT, `agentName` TEXT NOT NULL, `businessId` TEXT, `text` TEXT NOT NULL, `kind` TEXT NOT NULL, `proposedToolName` TEXT, `proposedToolPayload` TEXT, `approvalId` TEXT, `actionResolved` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        sqliteV1.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
        sqliteV1.execSQL("INSERT OR REPLACE INTO room_master_table (id, identity_hash) VALUES (42, 'acd482e3b9f1c29926aa0f5c2192bdc2')")

        sqliteV1.execSQL("INSERT INTO businesses VALUES ('biz_1', 'owner_abc', 'Atlas Cargo', 'Logistics', 'EGP', 'Freight ops', 1, 1000)")
        sqliteV1.execSQL("INSERT INTO business_members VALUES ('mem_1', 'biz_1', 'Nadia', 'nadia@atlas.example', 'MANAGER', 1, 1001)")
        sqliteV1.execSQL("INSERT INTO ai_agents VALUES ('ag_1', 'owner_abc', 'biz_1', 'Atlas Ops', 'OPERATIONS_MANAGER', 'Ops', 'READ_TASKS,CREATE_TASKS', 1, 'ACTIVE', NULL, 1002)")
        sqliteV1.execSQL("INSERT INTO business_tasks VALUES ('tsk_1', 'biz_1', 'ag_1', 'Verify customs docs', 'Port A', 'PENDING', 'HIGH', 2000, 1003)")
        sqliteV1.execSQL("INSERT INTO approval_requests VALUES ('apr_1', 'biz_1', 'ag_1', 'Atlas Ops', 'CREATE_TASK', 'Create task: Verify invoice', '{}', 'PENDING', 1004, NULL)")
        sqliteV1.execSQL("INSERT INTO financial_records VALUES ('fin_1', 'biz_1', 'REVENUE', 'Q1 Shipment', 250050, 'EGP', 'Owner Manual Entry', 1005)")
        sqliteV1.execSQL("INSERT INTO audit_events VALUES ('aud_1', 'owner_abc', 'OWNER', 'biz_1', 'BUSINESS_CREATED', 'SUCCESS', 'Legacy v1 audit', 1006)")
        sqliteV1.execSQL("INSERT INTO automation_rules VALUES ('auto_1', 'biz_1', 'Morning Alert', 'DAILY_BRIEFING', 'Always', 'NOTIFY_OWNER', 0, 1, NULL, 1007)")
        sqliteV1.execSQL("INSERT INTO automation_logs VALUES ('alog_1', 'auto_1', 'Morning Alert', 'biz_1', 1, 'Alert sent locally', 1008)")
        sqliteV1.execSQL("INSERT INTO assistant_messages VALUES ('msg_1', 'biz_biz_1_ag_1', 'AI', 'ag_1', 'Atlas Ops', 'biz_1', 'Ready', 'ANSWER', NULL, NULL, NULL, 0, 1009)")
        sqliteV1.version = 1
        sqliteV1.close()

        // Open with Room v2 + MIGRATION_1_2 (Room validates migrated schema against v2 entities automatically!)
        val migratedDb = Room.databaseBuilder(context, BizChefsDatabase::class.java, dbName)
            .addMigrations(BizChefsDatabase.MIGRATION_1_2)
            .allowMainThreadQueries()
            .build()

        try {
            val ownerRow = migratedDb.ownerWorkspaceDao().getById("owner_abc")
            assertNotNull("Migration must backfill owner_workspaces", ownerRow)

            val businesses = migratedDb.businessDao().observeBusinesses().first()
            assertEquals(1, businesses.size)
            assertEquals("Atlas Cargo", businesses.first().name)
            assertEquals("EGP", businesses.first().currency)

            val finCount = migratedDb.financialRecordDao().countForBusiness("biz_1")
            assertEquals(1, finCount)

            val approval = migratedDb.approvalRequestDao().getById("apr_1")
            assertNotNull(approval)
            assertTrue(approval!!.actionId.startsWith("legacy_act_"))

            val rule = migratedDb.automationDao().getRuleById("auto_1")
            assertNotNull(rule)
            assertEquals(2, rule!!.maxRetries)

            val logs = migratedDb.automationDao().observeLogs().first()
            assertEquals(1, logs.size)
            assertEquals("EXECUTED", logs.first().outcome)

            // Verify PRAGMA foreign_key_check is clean and ON DELETE RESTRICT blocks raw parent deletion
            migratedDb.openHelper.writableDatabase.query("PRAGMA foreign_key_check").use { cursor ->
                assertEquals(0, cursor.count)
            }
            var fkBlocked = false
            try {
                migratedDb.openHelper.writableDatabase.execSQL("DELETE FROM businesses WHERE id = 'biz_1'")
            } catch (_: SQLiteConstraintException) {
                fkBlocked = true
            } catch (_: android.database.SQLException) {
                fkBlocked = true
            }
            assertTrue("ON DELETE RESTRICT must reject deleting business with financial/audit children", fkBlocked)
        } finally {
            migratedDb.close()
            dbFile.delete()
        }
    }

    @Test
    fun `business with financial or audit records cannot be deleted and must be soft deactivated`() = runTest {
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
            repo.logFinancialRecord(biz.id, com.example.domain.model.LedgerEntryType.REVENUE, "Espresso Sales", "1250.75", "EGP").getOrThrow()

            val deleteAttempt = repo.deleteBusinessIfEmpty(biz.id)
            assertTrue("Business with ledger/audit history must not be deletable", deleteAttempt.isFailure)

            // Soft deactivation hides active business while preserving immutable records
            assertTrue(repo.deactivateBusiness(biz.id).isSuccess)
            assertTrue(repo.businessesFlow.first().isEmpty())
            assertEquals(1, db.financialRecordDao().countForBusiness(biz.id))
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
}
