package com.example.ui.navigation

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.R
import com.example.di.AppContainer
import com.example.domain.model.AppLanguage
import com.example.domain.model.ThemeMode
import com.example.ui.screens.*
import com.example.ui.theme.BizChefsOneTheme
import com.example.ui.theme.bizChefs
import com.example.ui.viewmodel.AssistantViewModel
import com.example.ui.viewmodel.MainViewModel
import kotlinx.coroutines.delay
import java.util.Locale

object AppRoutes {
    const val HOME = "home"
    const val TASKS = "tasks"
    const val REPORTS = "reports"
    const val SETTINGS = "settings"
    const val MORE = "more"

    // Secondary Executive Modules
    const val ASSISTANT = "assistant"
    const val BUSINESSES = "businesses"
    const val COMMS = "communications"
    const val AUTOMATION = "automation"
    const val AGENTS = "agents"
    const val SUPPORT = "support"
    const val BACKUP = "backup"
}

private data class TopNavItem(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

private val TOP_NAV_ITEMS = listOf(
    TopNavItem(AppRoutes.HOME, R.string.nav_home, Icons.Filled.Home, Icons.Outlined.Home),
    TopNavItem(AppRoutes.TASKS, R.string.nav_tasks, Icons.Filled.DateRange, Icons.Outlined.DateRange),
    TopNavItem(AppRoutes.REPORTS, R.string.nav_reports, Icons.Filled.BarChart, Icons.Outlined.BarChart),
    TopNavItem(AppRoutes.SETTINGS, R.string.nav_settings, Icons.Filled.Settings, Icons.Outlined.Settings),
    TopNavItem(AppRoutes.MORE, R.string.nav_more, Icons.Filled.MoreHoriz, Icons.Outlined.MoreHoriz)
)

private val SECONDARY_MORE_ROUTES = setOf(
    AppRoutes.ASSISTANT,
    AppRoutes.BUSINESSES,
    AppRoutes.COMMS,
    AppRoutes.AUTOMATION,
    AppRoutes.AGENTS,
    AppRoutes.SUPPORT,
    AppRoutes.BACKUP
)

@Composable
fun BizChefsApp(
    container: AppContainer,
    initialThemeMode: ThemeMode = ThemeMode.SYSTEM,
    onDarkThemeResolved: (Boolean) -> Unit = {}
) {
    val mainViewModel: MainViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                MainViewModel(
                    repository = container.repository,
                    commsRegistry = container.communicationRegistry,
                    initialThemeMode = initialThemeMode,
                    backupManager = container.encryptedBackupManager,
                    backupHistoryStore = container.backupHistoryStore,
                    edgeAiConfigStore = container.edgeAiConfigStore,
                    hybridAiRepository = container.hybridAiRepository,
                    channelSecretStore = container.channelSecretStore,
                    telegramBotClient = container.telegramBotClient,
                    unifiedInboxStore = container.unifiedInboxStore,
                    cloudSyncCoordinator = container.cloudSyncCoordinator,
                    supabaseAuthClient = container.supabaseAuthClient,
                    cloudBackupStorageClient = container.cloudBackupStorageClient,
                    database = container.database,
                    appContext = container.appContext
                )
            }
        }
    )
    val state by mainViewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(state.session.isUnlocked) {
        while (state.session.isUnlocked) {
            delay(15_000L)
            mainViewModel.checkInactivityTimeout()
        }
    }

    val isSystemDark = isSystemInDarkTheme()
    val resolvedDark = when (state.session.themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemDark
    }
    LaunchedEffect(resolvedDark) {
        onDarkThemeResolved(resolvedDark)
    }

    val isArabic = state.session.language == AppLanguage.ARABIC
    val baseContext = LocalContext.current
    val baseConfiguration = LocalConfiguration.current
    val activityResultRegistryOwner = androidx.activity.compose.LocalActivityResultRegistryOwner.current
    val backPressedDispatcherOwner = androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current
    val locale = remember(state.session.language) { Locale.forLanguageTag(state.session.language.code) }
    val localizedContext = remember(baseContext, baseConfiguration, locale) {
        val config = Configuration(baseConfiguration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        baseContext.createConfigurationContext(config)
    }

    val providedLocals = buildList {
        add(LocalContext provides localizedContext)
        add(LocalConfiguration provides localizedContext.resources.configuration)
        add(LocalLayoutDirection provides if (isArabic) LayoutDirection.Rtl else LayoutDirection.Ltr)
        if (activityResultRegistryOwner != null) {
            add(androidx.activity.compose.LocalActivityResultRegistryOwner provides activityResultRegistryOwner)
        }
        if (backPressedDispatcherOwner != null) {
            add(androidx.activity.compose.LocalOnBackPressedDispatcherOwner provides backPressedDispatcherOwner)
        }
    }.toTypedArray()

    CompositionLocalProvider(*providedLocals) {
        BizChefsOneTheme(
            themeMode = state.session.themeMode,
            isArabic = isArabic
        ) {
            if (!state.session.isConfigured || !state.session.isUnlocked) {
                AuthScreen(
                    session = state.session,
                    authError = state.authError,
                    onInitializeOwner = mainViewModel::initializeOwner,
                    onUnlock = mainViewModel::unlockWorkspace,
                    onToggleLanguage = mainViewModel::setLanguage,
                    onSelectThemeMode = mainViewModel::setThemeMode,
                    onClearError = mainViewModel::clearAuthError,
                    onBeforeSystemIntent = mainViewModel::suppressNextBackgroundLockForSystemIntent,
                    onInspectBackup = mainViewModel::inspectBackupArchive,
                    onRestoreCleanBackup = { bytes, pass, file, pin ->
                        mainViewModel.restoreBackupArchive(bytes, pass, file, pin)
                    }
                )
            } else {
                key(state.session.ownerId) {
                    val assistantViewModel: AssistantViewModel = viewModel(
                        key = state.session.ownerId,
                        factory = viewModelFactory {
                            initializer {
                                AssistantViewModel(
                                    repository = container.repository,
                                    aiRepository = container.aiRepository,
                                    voiceController = container.voiceController,
                                    cloudSyncCoordinator = container.cloudSyncCoordinator,
                                    database = container.database
                                )
                            }
                        }
                    )
                    AuthenticatedShell(
                        mainViewModel = mainViewModel,
                        assistantViewModel = assistantViewModel
                    )
                }
            }
        }
    }
}

@Composable
private fun AuthenticatedShell(
    mainViewModel: MainViewModel,
    assistantViewModel: AssistantViewModel
) {
    val palette = MaterialTheme.bizChefs
    val state by mainViewModel.uiState.collectAsStateWithLifecycle()
    val assistantState by assistantViewModel.uiState.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: AppRoutes.HOME
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state.statusMessage) {
        state.statusMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            mainViewModel.clearStatusMessage()
        }
    }

    fun navigateTop(route: String) {
        mainViewModel.recordUserActivity()
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    fun navigateSecondary(route: String) {
        mainViewModel.recordUserActivity()
        navController.navigate(route) {
            launchSingleTop = true
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent()
                        mainViewModel.recordUserActivity()
                    }
                }
            }
    ) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            containerColor = palette.background,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (!useRail) {
                    Column {
                        HorizontalDivider(color = palette.border, thickness = 1.dp)
                        NavigationBar(
                            containerColor = palette.navBarBackground,
                            tonalElevation = 0.dp
                        ) {
                            TOP_NAV_ITEMS.forEach { item ->
                                val selected = currentRoute == item.route ||
                                    (item.route == AppRoutes.MORE && currentRoute in SECONDARY_MORE_ROUTES)
                                val label = stringResource(item.labelRes)
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { navigateTop(item.route) },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                            contentDescription = label
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = label,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = palette.gold,
                                        selectedTextColor = palette.gold,
                                        indicatorColor = palette.goldContainer,
                                        unselectedIconColor = palette.textMuted,
                                        unselectedTextColor = palette.textMuted
                                    ),
                                    modifier = Modifier.testTag("nav_${item.route}")
                                )
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail(containerColor = palette.navBarBackground) {
                        TOP_NAV_ITEMS.forEach { item ->
                            val selected = currentRoute == item.route ||
                                (item.route == AppRoutes.MORE && currentRoute in SECONDARY_MORE_ROUTES)
                            val label = stringResource(item.labelRes)
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTop(item.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                        contentDescription = label
                                    )
                                },
                                label = { Text(label, maxLines = 1) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = palette.gold,
                                    selectedTextColor = palette.gold,
                                    indicatorColor = palette.goldContainer,
                                    unselectedIconColor = palette.textMuted,
                                    unselectedTextColor = palette.textMuted
                                )
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = AppRoutes.HOME,
                    modifier = Modifier.weight(1f)
                ) {
                    composable(AppRoutes.HOME) {
                        HomeScreen(
                            state = state,
                            onSelectBusiness = mainViewModel::selectBusiness,
                            onSelectThemeMode = mainViewModel::setThemeMode,
                            onSelectLanguage = mainViewModel::setLanguage,
                            onOpenAssistant = { navigateSecondary(AppRoutes.ASSISTANT) },
                            onOpenTasks = { navigateTop(AppRoutes.TASKS) },
                            onOpenReports = { navigateTop(AppRoutes.REPORTS) },
                            onOpenBusinesses = { navigateSecondary(AppRoutes.BUSINESSES) },
                            onOpenSettings = { navigateTop(AppRoutes.SETTINGS) },
                            onOpenSupport = { navigateSecondary(AppRoutes.SUPPORT) },
                            onLockSession = mainViewModel::lockSession,
                            onCreateBusiness = mainViewModel::createBusiness,
                            onCreateTask = mainViewModel::createTask,
                            onLogFinancialRecord = mainViewModel::logFinancialRecord,
                            onCycleTaskStatus = mainViewModel::cycleTaskStatus,
                            onResolveApproval = mainViewModel::resolveApproval,
                            onDismissNotification = mainViewModel::markNotificationRead
                        )
                    }
                    composable(AppRoutes.TASKS) {
                        TasksScreen(
                            state = state,
                            onSelectBusiness = mainViewModel::selectBusiness,
                            onCreateTask = mainViewModel::createTask,
                            onCycleTaskStatus = mainViewModel::cycleTaskStatus,
                            onResolveApproval = mainViewModel::resolveApproval,
                            onOpenBusinesses = { navigateSecondary(AppRoutes.BUSINESSES) }
                        )
                    }
                    composable(AppRoutes.REPORTS) {
                        ReportsScreen(
                            state = state,
                            onSelectBusiness = mainViewModel::selectBusiness,
                            onLogFinancialRecord = mainViewModel::logFinancialRecord,
                            onCreateBusiness = mainViewModel::createBusiness
                        )
                    }
                    composable(AppRoutes.SETTINGS) {
                        SettingsScreen(
                            state = state,
                            onSetThemeMode = mainViewModel::setThemeMode,
                            onSetLanguage = mainViewModel::setLanguage,
                            onSetInactivityTimeout = mainViewModel::setInactivityTimeoutMs,
                            onSetLockOnBackground = mainViewModel::setLockOnBackground,
                            onLockSession = mainViewModel::lockSession,
                            onOpenBackup = { navigateSecondary(AppRoutes.BACKUP) },
                            onSaveEdgeAiConfig = mainViewModel::saveEdgeAiConfig,
                            onSaveSyncConfig = mainViewModel::saveSyncConfig,
                            onFlushSyncOutbox = mainViewModel::flushSyncOutbox,
                            onSignInSupabase = mainViewModel::signInSupabase,
                            onSignUpSupabase = mainViewModel::signUpSupabase,
                            onRefreshSupabaseSession = mainViewModel::refreshSupabaseSession,
                            onSignOutSupabase = mainViewModel::signOutSupabase
                        )
                    }
                    composable(AppRoutes.MORE) {
                        MoreScreen(
                            state = state,
                            onOpenAssistant = { navigateSecondary(AppRoutes.ASSISTANT) },
                            onOpenBusinesses = { navigateSecondary(AppRoutes.BUSINESSES) },
                            onOpenAgents = { navigateSecondary(AppRoutes.AGENTS) },
                            onOpenComms = { navigateSecondary(AppRoutes.COMMS) },
                            onOpenAutomation = { navigateSecondary(AppRoutes.AUTOMATION) },
                            onOpenBackup = { navigateSecondary(AppRoutes.BACKUP) },
                            onOpenSupport = { navigateSecondary(AppRoutes.SUPPORT) },
                            onLockSession = mainViewModel::lockSession
                        )
                    }
                    composable(AppRoutes.BACKUP) {
                        BackupScreen(
                            state = state,
                            onBeforeSystemIntent = mainViewModel::suppressNextBackgroundLockForSystemIntent,
                            onExportArchive = mainViewModel::exportEncryptedArchiveBytes,
                            onInspectArchive = mainViewModel::inspectBackupArchive,
                            onRestoreArchive = { bytes, pass, file ->
                                mainViewModel.restoreBackupArchive(bytes, pass, file, null)
                            },
                            onNotify = mainViewModel::notifyStatus,
                            onBack = { navController.popBackStack() },
                            onUploadCloudBackup = mainViewModel::uploadEncryptedBackupToCloud,
                            onRefreshCloudBackups = mainViewModel::refreshCloudBackups,
                            onDownloadCloudBackup = mainViewModel::downloadCloudBackupArchive
                        )
                    }
                    composable(AppRoutes.ASSISTANT) {
                        AssistantScreen(
                            state = assistantState,
                            businesses = state.businesses,
                            onSelectAgent = assistantViewModel::selectAgent,
                            onSendDirective = assistantViewModel::sendDirective,
                            onConfirmAction = assistantViewModel::confirmPreparedAction,
                            onDeclineAction = assistantViewModel::declinePreparedAction,
                            onStartVoice = assistantViewModel::startVoiceInput,
                            onStopVoice = assistantViewModel::stopVoiceInput,
                            onToggleTts = assistantViewModel::toggleTts,
                            onSpeakText = assistantViewModel::speakMessage,
                            onClearConversation = assistantViewModel::clearConversation,
                            onDismissError = assistantViewModel::clearError,
                            onBack = { navController.popBackStack() }
                        )
                    }
                    composable(AppRoutes.BUSINESSES) {
                        BusinessesScreen(
                            state = state,
                            viewModel = mainViewModel,
                            onOpenAgentsHub = { navigateSecondary(AppRoutes.AGENTS) },
                            onBack = { navController.popBackStack() }
                        )
                    }
                    composable(AppRoutes.COMMS) {
                        CommunicationsScreen(
                            integrations = state.communications,
                            language = state.session.language,
                            commsRegistry = mainViewModel.commsRegistry,
                            onSaveChannelConfig = mainViewModel::saveChannelConfig,
                            onBeforeNativeHandoff = mainViewModel::suppressNextBackgroundLockForSystemIntent,
                            onNativeHandoffLaunched = mainViewModel::recordNativeHandoffLaunched,
                            telegramConfig = state.telegramConfig,
                            inboxMessages = state.inboxMessages,
                            selectedBusinessId = state.session.selectedBusinessId,
                            onSaveVerifyTelegram = { token, chat ->
                                mainViewModel.saveAndVerifyTelegramBot(token, chat)
                            },
                            onSaveVerifyTelegramWithEdge = { token, chat, allowed, edgeUrl, useEdge ->
                                mainViewModel.saveAndVerifyTelegramBot(token, chat, allowed, edgeUrl, useEdge)
                            },
                            onSendTelegramMessage = mainViewModel::sendTelegramMessage,
                            onPollTelegramUpdates = mainViewModel::pollTelegramUpdates,
                            onRetryInboxMessage = mainViewModel::retryInboxMessage,
                            onBack = { navController.popBackStack() }
                        )
                    }
                    composable(AppRoutes.AUTOMATION) {
                        AutomationScreen(
                            state = state,
                            onCreateRule = mainViewModel::createAutomationRule,
                            onToggleRule = mainViewModel::toggleAutomationRule,
                            onExecuteRule = mainViewModel::executeAutomationNow,
                            onBack = { navController.popBackStack() }
                        )
                    }
                    composable(AppRoutes.AGENTS) {
                        AgentsScreen(
                            state = state,
                            onCreateAgent = mainViewModel::createAiAgent,
                            onToggleStatus = mainViewModel::toggleAgentStatus,
                            onBack = { navController.popBackStack() }
                        )
                    }
                    composable(AppRoutes.SUPPORT) {
                        SupportScreen(
                            state = state,
                            onOpenAssistant = { navigateSecondary(AppRoutes.ASSISTANT) },
                            onOpenSettings = { navigateTop(AppRoutes.SETTINGS) },
                            onBack = { navController.popBackStack() }
                        )
                    }
                }
            }
        }
    }
}
