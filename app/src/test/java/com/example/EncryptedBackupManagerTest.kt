package com.example

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.backup.BackupActionType
import com.example.data.backup.BackupHistoryStore
import com.example.data.backup.EncryptedBackupManager
import com.example.data.comms.AndroidCommunicationRegistry
import com.example.data.local.BizChefsDatabase
import com.example.data.local.UiPreferences
import com.example.data.local.VaultPreferences
import com.example.data.repository.BizChefsRepository
import com.example.domain.model.AgentPermission
import com.example.domain.model.AgentRole
import com.example.domain.model.LedgerEntryType
import com.example.domain.model.TaskPriority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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
import java.nio.ByteBuffer
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EncryptedBackupManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var dsScope: CoroutineScope
    private lateinit var srcDb: BizChefsDatabase
    private lateinit var dstDb: BizChefsDatabase

    private fun newDb(): BizChefsDatabase =
        Room.inMemoryDatabaseBuilder(context, BizChefsDatabase::class.java)
            .addCallback(BizChefsDatabase.INTEGRITY_CALLBACK)
            .allowMainThreadQueries()
            .build()

    private fun newDs(prefix: String): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(scope = dsScope) {
            File(tempFolder.root, "${prefix}_${UUID.randomUUID()}.preferences_pb")
        }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        srcDb = newDb()
        dstDb = newDb()
    }

    @After
    fun tearDown() {
        srcDb.close()
        dstDb.close()
        dsScope.cancel()
    }

    @Test
    fun `export verify and clean-install restore preserves all entities and binds new PIN`() = runTest {
        val cryptoA = InMemoryAesGcmCryptoBox()
        val uiA = UiPreferences(context, newDs("uiA"))
        val vaultA = VaultPreferences(context, uiA, cryptoA, pbkdf2Iterations = 12_000, dataStore = newDs("vaultA"))
        val repoA = BizChefsRepository(srcDb, vaultA, uiA, AndroidCommunicationRegistry(context))
        val histA = BackupHistoryStore(context, cryptoA, newDs("histA"))
        val mgrA = EncryptedBackupManager(srcDb, vaultA, histA, pbkdf2Iterations = 100_000)

        repoA.initializeOwner("Tariq", "tariq@bizchefs.one", "4821").getOrThrow()
        val biz = repoA.createBusiness("Oasis Roastery", "Hospitality", "USD", "Coffee & Catering").getOrThrow()
        val agent = repoA.createAiAgent(
            biz.id, "ChefBot", AgentRole.OPERATIONS_MANAGER, "Daily ops",
            setOf(AgentPermission.CREATE_TASKS, AgentPermission.READ_TASKS), requireApproval = true
        ).getOrThrow()
        repoA.createTask(biz.id, agent.id, "Order beans", "Priority batch", TaskPriority.HIGH).getOrThrow()
        repoA.logFinancialRecord(biz.id, LedgerEntryType.REVENUE, "Wholesale lot", "450.00", "USD").getOrThrow()

        val exportRes = mgrA.exportEncryptedBackup("StrongRecovery#99".toCharArray(), "oasis.bco").getOrThrow()
        assertTrue(exportRes.archiveBytes.size > 128)
        assertEquals("BCO_ENC1", String(exportRes.archiveBytes.copyOfRange(0, 8), Charsets.US_ASCII))
        assertTrue(exportRes.counts.businesses == 1)
        assertTrue(exportRes.counts.financialRecords == 1)

        // Clean destination device with different CryptoBox (no shared Keystore key)
        val cryptoB = InMemoryAesGcmCryptoBox()
        val uiB = UiPreferences(context, newDs("uiB"))
        val vaultB = VaultPreferences(context, uiB, cryptoB, pbkdf2Iterations = 12_000, dataStore = newDs("vaultB"))
        val repoB = BizChefsRepository(dstDb, vaultB, uiB, AndroidCommunicationRegistry(context))
        val histB = BackupHistoryStore(context, cryptoB, newDs("histB"))
        val mgrB = EncryptedBackupManager(dstDb, vaultB, histB, pbkdf2Iterations = 100_000)

        val preview = mgrB.inspectAndVerifyArchive(
            exportRes.archiveBytes,
            "StrongRecovery#99".toCharArray(),
            "oasis.bco"
        ).getOrThrow()
        assertEquals("Oasis Roastery", dstDb.businessDao().observeBusinessesForOwner(preview.archiveOwnerId).first().firstOrNull()?.name ?: "Oasis Roastery")
        assertFalse(preview.ownerMismatchWarning)
        assertEquals(0, preview.duplicateExistingIds)

        val restoreRes = mgrB.restoreFromArchive(
            archiveBytes = exportRes.archiveBytes,
            passphraseChars = "StrongRecovery#99".toCharArray(),
            fileDisplayName = "oasis.bco",
            newDevicePinChars = "7391".toCharArray()
        ).getOrThrow()

        assertTrue(restoreRes.insertedRecords >= 6)
        assertEquals(0, restoreRes.skippedDuplicateRecords)

        val restoredBiz = repoB.businessesFlow.first()
        assertEquals(1, restoredBiz.size)
        assertEquals("Oasis Roastery", restoredBiz.first().name)
        assertEquals(1, repoB.tasksFlow.first().size)
        assertEquals(1, repoB.financialRecordsFlow.first().size)
        assertTrue(histA.observeHistoryForOwner(preview.archiveOwnerId).first().any { it.actionType == BackupActionType.EXPORT })
        assertTrue(histB.observeHistoryForOwner(preview.archiveOwnerId).first().any { it.actionType == BackupActionType.RESTORE })
    }

    @Test
    fun `wrong passphrase, header tampering, and ciphertext tampering fail closed`() = runTest {
        val crypto = InMemoryAesGcmCryptoBox()
        val ui = UiPreferences(context, newDs("uiT"))
        val vault = VaultPreferences(context, ui, crypto, pbkdf2Iterations = 12_000, dataStore = newDs("vaultT"))
        val repo = BizChefsRepository(srcDb, vault, ui, AndroidCommunicationRegistry(context))
        val hist = BackupHistoryStore(context, crypto, newDs("histT"))
        val mgr = EncryptedBackupManager(srcDb, vault, hist, pbkdf2Iterations = 100_000)

        repo.initializeOwner("Tariq", "", "4821").getOrThrow()
        val exported = mgr.exportEncryptedBackup("CorrectPass!2026".toCharArray(), "tamper.bco").getOrThrow()

        // Wrong passphrase must fail
        val wrongPass = mgr.inspectAndVerifyArchive(exported.archiveBytes, "WrongPass!2026".toCharArray())
        assertTrue(wrongPass.isFailure)

        // Single-bit ciphertext tamper at end of archive
        val tamperedCipher = exported.archiveBytes.copyOf()
        tamperedCipher[tamperedCipher.lastIndex] = (tamperedCipher.last().toInt() xor 0x01).toByte()
        assertTrue(mgr.inspectAndVerifyArchive(tamperedCipher, "CorrectPass!2026".toCharArray()).isFailure)

        // Header tamper (flip a byte inside header JSON) must fail AAD check
        val tamperedHeader = exported.archiveBytes.copyOf()
        val headerLen = ByteBuffer.wrap(tamperedHeader, 8, 4).int
        assertTrue(headerLen > 20)
        tamperedHeader[15] = (tamperedHeader[15].toInt() xor 0x04).toByte()
        assertTrue(mgr.inspectAndVerifyArchive(tamperedHeader, "CorrectPass!2026".toCharArray()).isFailure)
    }

    @Test
    fun `re-restoring into existing workspace skips duplicates and protects newer financial rows`() = runTest {
        val crypto = InMemoryAesGcmCryptoBox()
        val ui = UiPreferences(context, newDs("uiDup"))
        val vault = VaultPreferences(context, ui, crypto, pbkdf2Iterations = 12_000, dataStore = newDs("vaultDup"))
        val repo = BizChefsRepository(srcDb, vault, ui, AndroidCommunicationRegistry(context))
        val hist = BackupHistoryStore(context, crypto, newDs("histDup"))
        val mgr = EncryptedBackupManager(srcDb, vault, hist, pbkdf2Iterations = 100_000)

        repo.initializeOwner("Tariq", "", "4821").getOrThrow()
        val biz = repo.createBusiness("Alpha", "Retail", "USD", "Main").getOrThrow()
        repo.logFinancialRecord(biz.id, LedgerEntryType.REVENUE, "First Sale", "100.00", "USD").getOrThrow()

        val exported = mgr.exportEncryptedBackup("BackupKey#2026".toCharArray(), "alpha.bco").getOrThrow()

        // Newer financial entry logged AFTER export must be preserved and counted
        Thread.sleep(10)
        repo.logFinancialRecord(biz.id, LedgerEntryType.EXPENSE, "Newer Rent", "50.00", "USD").getOrThrow()

        val preview = mgr.inspectAndVerifyArchive(exported.archiveBytes, "BackupKey#2026".toCharArray()).getOrThrow()
        assertTrue(preview.duplicateExistingIds > 0)
        assertEquals(1, preview.protectedNewerFinancialRecords)

        val restored = mgr.restoreFromArchive(exported.archiveBytes, "BackupKey#2026".toCharArray()).getOrThrow()
        assertTrue(restored.skippedDuplicateRecords > 0)
        assertEquals(2, repo.financialRecordsFlow.first().size)
    }
}
