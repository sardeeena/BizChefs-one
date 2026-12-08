package com.example

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.ai.*
import com.example.data.comms.AndroidCommunicationRegistry
import com.example.data.local.BizChefsDatabase
import com.example.data.local.UiPreferences
import com.example.data.local.VaultPreferences
import com.example.data.repository.BizChefsRepository
import com.example.domain.model.*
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
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EdgeAiRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var dsScope: CoroutineScope
    private lateinit var db: BizChefsDatabase
    private lateinit var repository: BizChefsRepository
    private lateinit var configStore: EdgeAiConfigStore

    private fun newDs(prefix: String): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(scope = dsScope) {
            File(tempFolder.root, "${prefix}_${UUID.randomUUID()}.preferences_pb")
        }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        db = Room.inMemoryDatabaseBuilder(context, BizChefsDatabase::class.java)
            .addCallback(BizChefsDatabase.INTEGRITY_CALLBACK)
            .allowMainThreadQueries()
            .build()
        val crypto = InMemoryAesGcmCryptoBox()
        val ui = UiPreferences(context, newDs("ui"))
        val vault = VaultPreferences(context, ui, crypto, pbkdf2Iterations = 12_000, dataStore = newDs("vault"))
        repository = BizChefsRepository(db, vault, ui, AndroidCommunicationRegistry(context))
        configStore = EdgeAiConfigStore(context, crypto, newDs("edge_ai"))
    }

    @After
    fun tearDown() {
        db.close()
        dsScope.cancel()
    }

    @Test
    fun `cloud tool proposals still enforce permission and owner approval gate and reject non-HTTPS`() = runTest {
        assertTrue(configStore.saveEndpoint("http://insecure.example.com", "", 50).isFailure)

        repository.initializeOwner("Tariq", "", "4821").getOrThrow()
        val bizA = repository.createBusiness("Alpha", "Tech", "USD", "Ops").getOrThrow()
        val bizB = repository.createBusiness("Beta", "Food", "USD", "Catering").getOrThrow()

        val readonlyAgent = repository.createAiAgent(
            bizA.id, "Observer", AgentRole.FINANCE_ASSISTANT, "Read only",
            setOf(AgentPermission.READ_TASKS, AgentPermission.VIEW_FINANCE), requireApproval = true
        ).getOrThrow()

        val taskAgent = repository.createAiAgent(
            bizA.id, "OpsAgent", AgentRole.OPERATIONS_MANAGER, "Tasks",
            setOf(AgentPermission.CREATE_TASKS, AgentPermission.READ_TASKS), requireApproval = true
        ).getOrThrow()

        var edgeResponse = """{"replyText":"Prepared","proposedTool":{"name":"create_task","title":"Audit vendors","targetBusinessId":"${bizA.id}"}}"""
        val hybrid = HybridAiRepository(
            repository = repository,
            configStore = configStore,
            transport = object : EdgeHttpTransport {
                override suspend fun postJson(url: String, bearerJwt: String, bodyJson: String): EdgeHttpResponse =
                    EdgeHttpResponse(200, edgeResponse)
            }
        )

        configStore.saveEndpoint("https://proj.supabase.co/functions/v1/gemini-assistant", "jwt_123", 10).getOrThrow()

        // 1. Agent without CREATE_TASKS must have cloud tool proposal blocked
        val blockedPerm = hybrid.processDirective(
            AiRequestContext("Create task audit", readonlyAgent, bizA, listOf(bizA, bizB), 0, 0, AppLanguage.ENGLISH)
        )
        assertEquals(AssistantResponseKind.ACTION_FAILED, blockedPerm.kind)

        // 2. Agent with requireOwnerApproval=true must queue approval rather than direct execution
        val queued = hybrid.processDirective(
            AiRequestContext("Create task audit", taskAgent, bizA, listOf(bizA, bizB), 0, 0, AppLanguage.ENGLISH)
        )
        assertEquals(AssistantResponseKind.APPROVAL_REQUIRED, queued.kind)
        assertEquals(1, repository.approvalsFlow.first().size)
        assertEquals(0, repository.tasksFlow.first().size)

        // 3. Cross-business target in LLM payload is blocked
        edgeResponse = """{"replyText":"Cross","proposedTool":{"name":"create_task","title":"Steal beta","targetBusinessId":"${bizB.id}"}}"""
        val crossBiz = hybrid.processDirective(
            AiRequestContext("Do work", taskAgent, bizA, listOf(bizA, bizB), 0, 0, AppLanguage.ENGLISH)
        )
        assertEquals(AssistantResponseKind.ACTION_FAILED, crossBiz.kind)
    }

    @Test
    fun `http 429 quota exhaustion fails gracefully without crashing`() = runTest {
        repository.initializeOwner("Tariq", "", "4821").getOrThrow()
        val personal = repository.agentsFlow.first().first { it.isPersonalOperator }
        configStore.saveEndpoint("https://proj.supabase.co/functions/v1/gemini-assistant", "jwt", 50).getOrThrow()

        val hybrid = HybridAiRepository(
            repository = repository,
            configStore = configStore,
            transport = object : EdgeHttpTransport {
                override suspend fun postJson(url: String, bearerJwt: String, bodyJson: String): EdgeHttpResponse =
                    EdgeHttpResponse(429, """{"error":"Daily cap"}""")
            }
        )

        val reply = hybrid.processDirective(
            AiRequestContext("Brief me", personal, null, emptyList(), 0, 0, AppLanguage.ENGLISH)
        )
        assertEquals(AssistantResponseKind.ACTION_FAILED, reply.kind)
        assertTrue(reply.text.contains("429"))
    }
}
