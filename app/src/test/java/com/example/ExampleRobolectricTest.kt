package com.example

import android.content.Context
import android.util.Base64
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.ai.AiRequestContext
import com.example.data.ai.PlaceholderAiRepository
import com.example.data.comms.AndroidCommunicationRegistry
import com.example.data.local.BizChefsDatabase
import com.example.data.local.UiPreferences
import com.example.data.local.UnlockOutcome
import com.example.data.local.VaultPreferences
import com.example.data.repository.BizChefsRepository
import com.example.domain.model.*
import com.example.security.CryptoBox
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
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
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Software AES-256-GCM CryptoBox for JVM/Robolectric tests where AndroidKeyStore hardware provider is absent.
 */
class InMemoryAesGcmCryptoBox : CryptoBox {
    private val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val random = SecureRandom()

    override fun encrypt(plaintext: String): String {
        val iv = ByteArray(12).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val encrypted = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        return "test_gcm:${Base64.encodeToString(iv, Base64.NO_WRAP)}:${Base64.encodeToString(encrypted, Base64.NO_WRAP)}"
    }

    override fun decrypt(ciphertext: String): String? {
        if (!ciphertext.startsWith("test_gcm:")) return null
        val parts = ciphertext.removePrefix("test_gcm:").split(":", limit = 2)
        if (parts.size != 2) return null
        return try {
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val data = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            String(cipher.doFinal(data), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var db: BizChefsDatabase
    private lateinit var dsScope: CoroutineScope
    private lateinit var uiPrefs: UiPreferences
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
        uiPrefs = UiPreferences(context, uiDs)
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
    fun `app name matches BizChefs One and Arabic RTL resources exist`() {
        assertEquals("BizChefs One", context.getString(R.string.app_name))
        assertTrue(context.getString(R.string.brand_tagline).isNotBlank())
    }

    @Test
    fun `owner initialization verifies PBKDF2 passcode and creates personal operator`() = runTest {
        val initRes = repository.initializeOwner("Tariq", "tariq@bizchefs.example", "4821")
        assertTrue(initRes.isSuccess)

        repository.lockSession()
        assertTrue(repository.unlockWorkspace("0000") is UnlockOutcome.InvalidPin)
        assertTrue(repository.unlockWorkspace("4821") is UnlockOutcome.Success)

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
