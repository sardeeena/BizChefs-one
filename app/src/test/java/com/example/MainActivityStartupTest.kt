package com.example

import android.content.Context
import android.graphics.drawable.ColorDrawable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.BizChefsDatabase
import com.example.data.local.UiPreferences
import com.example.data.local.VaultPreferences
import com.example.di.AppContainer
import com.example.domain.model.ThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
class MainActivityStartupTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private lateinit var dsScope: CoroutineScope
    private val dbsToClose = mutableListOf<BizChefsDatabase>()

    @Before
    fun setUp() {
        dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    }

    @After
    fun tearDown() {
        MainActivity.containerFactory = { AppContainer(it) }
        dbsToClose.forEach { it.close() }
        dbsToClose.clear()
        dsScope.cancel()
    }

    private fun createIsolatedContainer(
        context: Context,
        persistedThemeMode: ThemeMode,
        configureOwner: Boolean = false
    ): AppContainer {
        val runId = UUID.randomUUID().toString()
        val uiDs = PreferenceDataStoreFactory.create(scope = dsScope) {
            File(tempFolder.root, "startup_ui_$runId.preferences_pb")
        }
        val vaultDs = PreferenceDataStoreFactory.create(scope = dsScope) {
            File(tempFolder.root, "startup_vault_$runId.preferences_pb")
        }
        val db = Room.inMemoryDatabaseBuilder(context, BizChefsDatabase::class.java)
            .addCallback(BizChefsDatabase.INTEGRITY_CALLBACK)
            .allowMainThreadQueries()
            .build()
        dbsToClose += db

        val uiPrefs = UiPreferences(context, uiDs)
        val vaultPrefs = VaultPreferences(
            context = context,
            uiPreferences = uiPrefs,
            cryptoBox = InMemoryAesGcmCryptoBox(),
            pbkdf2Iterations = 12_000,
            dataStore = vaultDs
        )
        runBlocking {
            uiPrefs.setThemeMode(persistedThemeMode)
            if (configureOwner) {
                val initResult = vaultPrefs.initializeOwner("Tariq", "tariq@bizchefs.example", "4821".toCharArray())
                assertTrue(initResult.isSuccess)
                vaultPrefs.lockSession()
            }
        }
        return AppContainer(
            context = context,
            databaseOverride = db,
            uiPreferencesOverride = uiPrefs,
            cryptoBoxOverride = InMemoryAesGcmCryptoBox(),
            vaultPreferencesOverride = vaultPrefs
        )
    }

    @Test
    fun `cold start applies persisted Dark theme asynchronously without blocking or flashing`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = createIsolatedContainer(context, ThemeMode.DARK)
        MainActivity.containerFactory = { container }

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                try {
                    composeRule.onNodeWithTag("auth_theme_toggle").fetchSemanticsNode()
                    true
                } catch (_: Throwable) {
                    false
                }
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("auth_theme_toggle")
                .assertIsDisplayed()
                .assertTextContains("Dark")

            scenario.onActivity { activity ->
                val bg = activity.window.decorView.background as? ColorDrawable
                assertEquals(0xFF10131A.toInt(), bg?.color)
            }
        }
    }

    @Test
    fun `cold start applies persisted Light theme and keeps configured vault locked until PIN`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = createIsolatedContainer(
            context = context,
            persistedThemeMode = ThemeMode.LIGHT,
            configureOwner = true
        )
        MainActivity.containerFactory = { container }

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                try {
                    composeRule.onNodeWithTag("auth_theme_toggle").fetchSemanticsNode()
                    true
                } catch (_: Throwable) {
                    false
                }
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("auth_theme_toggle")
                .assertIsDisplayed()
                .assertTextContains("Light")
            composeRule.onNodeWithTag("auth_submit_button")
                .performScrollTo()
                .assertIsDisplayed()

            val session = runBlocking { container.vaultPreferences.sessionFlow.first() }
            assertTrue(session.isConfigured)
            assertFalse("Cold start must keep configured owner vault locked", session.isUnlocked)

            scenario.onActivity { activity ->
                val bg = activity.window.decorView.background as? ColorDrawable
                assertEquals(0xFFF7F8FA.toInt(), bg?.color)
            }
        }
    }
}
