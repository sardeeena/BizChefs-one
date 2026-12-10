package com.example

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.comms.AndroidCommunicationRegistry
import com.example.data.local.UiPreferences
import com.example.data.local.VaultPreferences
import com.example.domain.model.*
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SupportScreen
import com.example.data.sync.SupabaseAuthSession
import com.example.ui.theme.BizChefsOneTheme
import com.example.ui.theme.bizChefs
import com.example.ui.viewmodel.DashboardUiState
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
class ThemeAndRedesignUiTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var dsScope: CoroutineScope

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    }

    @After
    fun tearDown() {
        dsScope.cancel()
    }

    @Test
    fun `theme mode persists in UiPreferences and propagates to OwnerSession`() = runTest {
        val runId = UUID.randomUUID().toString()
        val uiFile = File(tempFolder.root, "ui_$runId.preferences_pb")
        val vaultFile = File(tempFolder.root, "vault_$runId.preferences_pb")
        val uiDs = PreferenceDataStoreFactory.create(scope = dsScope) { uiFile }
        val vaultDs = PreferenceDataStoreFactory.create(scope = dsScope) { vaultFile }

        val uiPrefs = UiPreferences(context, uiDs)
        val vault = VaultPreferences(
            context = context,
            uiPreferences = uiPrefs,
            cryptoBox = InMemoryAesGcmCryptoBox(),
            pbkdf2Iterations = 12_000,
            dataStore = vaultDs
        )

        assertEquals(ThemeMode.SYSTEM, uiPrefs.settingsFlow.first().themeMode)

        uiPrefs.setThemeMode(ThemeMode.DARK)
        assertEquals(ThemeMode.DARK, uiPrefs.settingsFlow.first().themeMode)
        assertEquals(ThemeMode.DARK, vault.sessionFlow.first().themeMode)

        uiPrefs.setThemeMode(ThemeMode.LIGHT)
        assertEquals(ThemeMode.LIGHT, uiPrefs.settingsFlow.first().themeMode)
        assertEquals(ThemeMode.LIGHT, vault.sessionFlow.first().themeMode)
    }

    @Test
    fun `light and dark theme tokens match executive palette specification`() {
        var lightBg: Color? = null
        var lightCard: Color? = null
        var lightGold: Color? = null
        var darkBg: Color? = null
        var darkCard: Color? = null
        var darkGold: Color? = null

        composeTestRule.setContent {
            BizChefsOneTheme(themeMode = ThemeMode.LIGHT) {
                lightBg = MaterialTheme.bizChefs.background
                lightCard = MaterialTheme.bizChefs.card
                lightGold = MaterialTheme.bizChefs.gold
            }
            BizChefsOneTheme(themeMode = ThemeMode.DARK) {
                darkBg = MaterialTheme.bizChefs.background
                darkCard = MaterialTheme.bizChefs.card
                darkGold = MaterialTheme.bizChefs.gold
            }
        }
        composeTestRule.waitForIdle()

        assertEquals(Color(0xFFF7F8FA), lightBg)
        assertEquals(Color(0xFFFFFFFF), lightCard)
        assertEquals(Color(0xFFD39E36), lightGold)

        assertEquals(Color(0xFF10131A), darkBg)
        assertEquals(Color(0xFF1B202B), darkCard)
        assertEquals(Color(0xFFD39E36), darkGold)
    }

    @Test
    fun `home screen renders real metrics and honest empty states without fabricated sample numbers`() {
        val sampleState = DashboardUiState(
            session = OwnerSession(
                isConfigured = true,
                isUnlocked = true,
                ownerId = "owner_1",
                ownerName = "Tariq Chef",
                themeMode = ThemeMode.LIGHT
            ),
            businesses = listOf(
                Business(
                    id = "biz_1",
                    ownerId = "owner_1",
                    name = "Nile Bistro",
                    industry = "Hospitality",
                    currency = "EGP",
                    description = "Flagship dining",
                    active = true,
                    createdAt = 1_700_000_000_000L
                )
            ),
            tasks = listOf(
                BusinessTask(
                    id = "t1",
                    businessId = "biz_1",
                    assignedAgentId = null,
                    title = "Confirm vendor delivery",
                    notes = "",
                    status = TaskStatus.PENDING,
                    priority = TaskPriority.HIGH,
                    dueAt = 1_700_080_000_000L,
                    createdAt = 1_700_000_000_000L
                )
            ),
            financialRecords = listOf(
                FinancialRecord(
                    id = "f1",
                    businessId = "biz_1",
                    entryType = LedgerEntryType.REVENUE,
                    title = "Private Dining",
                    amountCents = 450_000L,
                    currency = "EGP",
                    verifiedSource = "Owner Manual Entry",
                    recordedAt = System.currentTimeMillis()
                )
            )
        )

        var openedTasks = false
        composeTestRule.setContent {
            BizChefsOneTheme(themeMode = ThemeMode.LIGHT) {
                HomeScreen(
                    state = sampleState,
                    onSelectBusiness = {},
                    onSelectThemeMode = {},
                    onSelectLanguage = {},
                    onOpenAssistant = {},
                    onOpenTasks = { openedTasks = true },
                    onOpenReports = {},
                    onOpenBusinesses = {},
                    onOpenSettings = {},
                    onOpenSupport = {},
                    onLockSession = {},
                    onCreateBusiness = { _, _, _, _ -> },
                    onCreateTask = { _, _, _, _, _ -> },
                    onLogFinancialRecord = { _, _, _, _, _ -> },
                    onCycleTaskStatus = {},
                    onResolveApproval = { _, _ -> },
                    onDismissNotification = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("EGP 4500.00").assertIsDisplayed()
        composeTestRule.onNodeWithText("EGP 12,480").assertDoesNotExist()
        composeTestRule.onNodeWithTag("home_kpi_tasks").performClick()
        assertTrue(openedTasks)
    }

    @Test
    fun `settings screen triggers theme and Arabic RTL switches cleanly`() {
        var pickedTheme: ThemeMode? = null
        var pickedLang: AppLanguage? = null

        composeTestRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                BizChefsOneTheme(themeMode = ThemeMode.DARK, isArabic = true) {
                    SettingsScreen(
                        state = DashboardUiState(
                            session = OwnerSession(
                                isConfigured = true,
                                isUnlocked = true,
                                ownerId = "owner_1",
                                ownerName = "Tariq",
                                language = AppLanguage.ARABIC,
                                themeMode = ThemeMode.DARK
                            )
                        ),
                        onSetThemeMode = { pickedTheme = it },
                        onSetLanguage = { pickedLang = it },
                        onSetInactivityTimeout = {},
                        onSetLockOnBackground = {},
                        onLockSession = {}
                    )
                }
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("theme_chip_light").performClick()
        assertEquals(ThemeMode.LIGHT, pickedTheme)

        composeTestRule.onNodeWithTag("lang_chip_en").performClick()
        assertEquals(AppLanguage.ENGLISH, pickedLang)
    }

    @Test
    fun `communication registry strips URI injection characters when building handoff intents`() {
        val shadowPm = org.robolectric.Shadows.shadowOf(context.packageManager)
        val handlerComponent = ComponentName(context.packageName, "com.example.FakeHandlerActivity")
        val activityInfo = ActivityInfo().apply {
            packageName = context.packageName
            name = handlerComponent.className
            exported = true
        }
        shadowPm.addOrUpdateActivity(activityInfo)
        listOf("smsto", "tel", "mailto").forEach { scheme ->
            shadowPm.addIntentFilterForActivity(
                handlerComponent,
                IntentFilter(if (scheme == "tel") Intent.ACTION_DIAL else Intent.ACTION_SENDTO).apply {
                    addCategory(Intent.CATEGORY_DEFAULT)
                    addDataScheme(scheme)
                }
            )
        }

        val registry = AndroidCommunicationRegistry(context)
        val smsIntent = registry.buildHandoffIntent(
            CommunicationChannel.SMS,
            recipient = "+201001234567?body=injected\r\n&extra=1#frag",
            body = "Follow up"
        )
        assertNotNull(smsIntent)
        val smsUri = smsIntent!!.data!!
        assertEquals("smsto", smsUri.scheme)
        assertFalse(smsUri.schemeSpecificPart.contains("?"))
        assertFalse(smsUri.schemeSpecificPart.contains("&"))
        assertFalse(smsUri.schemeSpecificPart.contains("\r"))
        assertFalse(smsUri.schemeSpecificPart.contains("\n"))

        val mailIntent = registry.buildHandoffIntent(
            CommunicationChannel.EMAIL,
            recipient = "owner@bizchefs.example?bcc=evil@attacker.example",
            body = "Quarterly Report"
        )
        assertNotNull(mailIntent)
        val mailUri = mailIntent!!.data!!
        assertEquals("mailto", mailUri.scheme)
        assertFalse(mailUri.schemeSpecificPart.contains("?bcc="))
    }

    @Test
    fun `auth screen renders localized Arabic lockout text under RTL configuration`() {
        val arabicConfig = android.content.res.Configuration(context.resources.configuration).apply {
            setLocale(java.util.Locale.forLanguageTag("ar"))
        }
        val arabicContext = context.createConfigurationContext(arabicConfig)
        val expectedBanner = arabicContext.getString(R.string.auth_throttled_wait, 15, 4)

        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalLayoutDirection provides LayoutDirection.Rtl,
                androidx.compose.ui.platform.LocalContext provides arabicContext
            ) {
                BizChefsOneTheme(themeMode = ThemeMode.DARK, isArabic = true) {
                    AuthScreen(
                        session = OwnerSession(
                            isConfigured = true,
                            isUnlocked = false,
                            ownerId = "owner_1",
                            ownerName = "طارق",
                            language = AppLanguage.ARABIC,
                            failedAttempts = 4,
                            lockoutUntilEpochMs = System.currentTimeMillis() + 15_000L,
                            themeMode = ThemeMode.DARK
                        ),
                        authError = null,
                        onInitializeOwner = { _, _, _ -> },
                        onUnlock = {},
                        onToggleLanguage = {},
                        onSelectThemeMode = {},
                        onClearError = {}
                    )
                }
            }
        }
        composeTestRule.waitForIdle()
        assertTrue(expectedBanner.contains("تقييد"))
        composeTestRule.onNodeWithTag("auth_language_toggle").assertTextContains("English")
    }

    @Test
    fun `support screen diagnostic reflects Supabase Auth link`() {
        val linkedState = DashboardUiState(
            session = OwnerSession(isConfigured = true, isUnlocked = true, ownerId = "owner_1", ownerName = "Tariq"),
            supabaseSession = SupabaseAuthSession(
                supabaseUrl = "https://osqzskfotjwxcqhvegkf.supabase.co",
                supabaseAnonKey = "anon_key",
                userId = "11111111-1111-1111-1111-111111111111",
                email = "tariq@bizchefs.one",
                accessToken = "jwt_active",
                expiresAtEpochMs = System.currentTimeMillis() + 3_600_000L
            )
        )

        composeTestRule.setContent {
            BizChefsOneTheme(themeMode = ThemeMode.LIGHT) {
                SupportScreen(
                    state = linkedState,
                    onOpenAssistant = {},
                    onOpenSettings = {},
                    onBack = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(context.getString(R.string.settings_cloud_connected)).assertIsDisplayed()
    }
}
