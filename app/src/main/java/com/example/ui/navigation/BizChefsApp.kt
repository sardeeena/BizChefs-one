package com.example.ui.navigation

import android.content.res.Configuration
import androidx.compose.foundation.background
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
import com.example.ui.screens.*
import com.example.ui.theme.BizChefsOneTheme
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.CharcoalDeep
import com.example.ui.theme.GoldContainerDark
import com.example.ui.theme.MutedSlate
import com.example.ui.viewmodel.AssistantViewModel
import com.example.ui.viewmodel.MainViewModel
import kotlinx.coroutines.delay
import java.util.Locale

object AppRoutes {
    const val HOME = "home"
    const val ASSISTANT = "assistant"
    const val BUSINESSES = "businesses"
    const val COMMS = "communications"
    const val AUTOMATION = "automation"
    const val MORE = "more"
    const val AGENTS = "agents"
}

private data class TopNavItem(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

private val TOP_NAV_ITEMS = listOf(
    TopNavItem(AppRoutes.HOME, R.string.nav_home, Icons.Filled.Home, Icons.Outlined.Home),
    TopNavItem(AppRoutes.ASSISTANT, R.string.nav_assistant, Icons.Filled.AutoAwesome, Icons.Outlined.AutoAwesome),
    TopNavItem(AppRoutes.BUSINESSES, R.string.nav_businesses, Icons.Filled.BusinessCenter, Icons.Outlined.BusinessCenter),
    TopNavItem(AppRoutes.COMMS, R.string.nav_comms, Icons.Filled.Forum, Icons.Outlined.Forum),
    TopNavItem(AppRoutes.AUTOMATION, R.string.nav_automation, Icons.Filled.Bolt, Icons.Outlined.Bolt),
    TopNavItem(AppRoutes.MORE, R.string.nav_more, Icons.Filled.Tune, Icons.Outlined.Tune)
)

@Composable
fun BizChefsApp(container: AppContainer) {
    val mainViewModel: MainViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                MainViewModel(
                    repository = container.repository,
                    commsRegistry = container.communicationRegistry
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

    val isArabic = state.session.language == AppLanguage.ARABIC
    val baseContext = LocalContext.current
    val locale = remember(state.session.language) { Locale(state.session.language.code) }
    val localizedContext = remember(baseContext, locale) {
        val config = Configuration(baseContext.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        baseContext.createConfigurationContext(config)
    }

    CompositionLocalProvider(
        LocalContext provides localizedContext,
        LocalConfiguration provides localizedContext.resources.configuration,
        LocalLayoutDirection provides if (isArabic) LayoutDirection.Rtl else LayoutDirection.Ltr
    ) {
        BizChefsOneTheme(isArabic = isArabic) {
            if (!state.session.isConfigured || !state.session.isUnlocked) {
                AuthScreen(
                    session = state.session,
                    authError = state.authError,
                    onInitializeOwner = mainViewModel::initializeOwner,
                    onUnlock = mainViewModel::unlockWorkspace,
                    onToggleLanguage = mainViewModel::setLanguage,
                    onClearError = mainViewModel::clearAuthError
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
                                    voiceController = container.voiceController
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

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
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
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (!useRail) {
                    NavigationBar(
                        containerColor = CharcoalDeep,
                        tonalElevation = 0.dp
                    ) {
                        TOP_NAV_ITEMS.forEach { item ->
                            val selected = currentRoute == item.route ||
                                (item.route == AppRoutes.MORE && currentRoute == AppRoutes.AGENTS)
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
                                    selectedIconColor = ChampagneGold,
                                    selectedTextColor = ChampagneGold,
                                    indicatorColor = GoldContainerDark,
                                    unselectedIconColor = MutedSlate,
                                    unselectedTextColor = MutedSlate
                                ),
                                modifier = Modifier.testTag("nav_${item.route}")
                            )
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
                    NavigationRail(containerColor = CharcoalDeep) {
                        TOP_NAV_ITEMS.forEach { item ->
                            val selected = currentRoute == item.route ||
                                (item.route == AppRoutes.MORE && currentRoute == AppRoutes.AGENTS)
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
                                    selectedIconColor = ChampagneGold,
                                    selectedTextColor = ChampagneGold,
                                    indicatorColor = GoldContainerDark,
                                    unselectedIconColor = MutedSlate,
                                    unselectedTextColor = MutedSlate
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
                            onOpenAssistant = { navigateTop(AppRoutes.ASSISTANT) },
                            onOpenBusinesses = { navigateTop(AppRoutes.BUSINESSES) },
                            onOpenAgents = { navController.navigate(AppRoutes.AGENTS) },
                            onOpenAutomation = { navigateTop(AppRoutes.AUTOMATION) },
                            onCreateBusiness = mainViewModel::createBusiness,
                            onCreateTask = mainViewModel::createTask,
                            onCycleTaskStatus = mainViewModel::cycleTaskStatus,
                            onResolveApproval = mainViewModel::resolveApproval,
                            onDismissNotification = mainViewModel::markNotificationRead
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
                            onDismissError = assistantViewModel::clearError
                        )
                    }
                    composable(AppRoutes.BUSINESSES) {
                        BusinessesScreen(
                            state = state,
                            viewModel = mainViewModel,
                            onOpenAgentsHub = { navController.navigate(AppRoutes.AGENTS) }
                        )
                    }
                    composable(AppRoutes.COMMS) {
                        CommunicationsScreen(
                            integrations = state.communications,
                            language = state.session.language,
                            commsRegistry = mainViewModel.commsRegistry,
                            onSaveChannelConfig = mainViewModel::saveChannelConfig,
                            onBeforeNativeHandoff = mainViewModel::suppressNextBackgroundLockForSystemIntent,
                            onNativeHandoffLaunched = mainViewModel::recordNativeHandoffLaunched
                        )
                    }
                    composable(AppRoutes.AUTOMATION) {
                        AutomationScreen(
                            state = state,
                            onCreateRule = mainViewModel::createAutomationRule,
                            onToggleRule = mainViewModel::toggleAutomationRule,
                            onExecuteRule = mainViewModel::executeAutomationNow
                        )
                    }
                    composable(AppRoutes.MORE) {
                        MoreScreen(
                            state = state,
                            onOpenAgents = { navController.navigate(AppRoutes.AGENTS) },
                            onSetLanguage = mainViewModel::setLanguage,
                            onSetInactivityTimeout = mainViewModel::setInactivityTimeoutMs,
                            onSetLockOnBackground = mainViewModel::setLockOnBackground,
                            onLockSession = mainViewModel::lockSession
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
                }
            }
        }
    }
}
