package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.*
import com.example.ui.components.*
import com.example.ui.theme.bizChefs
import com.example.ui.viewmodel.DashboardUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    state: DashboardUiState,
    onSelectBusiness: (String?) -> Unit,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onSelectLanguage: (AppLanguage) -> Unit,
    onOpenAssistant: () -> Unit,
    onOpenTasks: () -> Unit,
    onOpenReports: () -> Unit,
    onOpenBusinesses: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSupport: () -> Unit,
    onLockSession: () -> Unit,
    onCreateBusiness: (String, String, String, String) -> Unit,
    onCreateTask: (String?, String?, String, String, TaskPriority) -> Unit,
    onLogFinancialRecord: (String, LedgerEntryType, String, String, String) -> Unit,
    onCycleTaskStatus: (BusinessTask) -> Unit,
    onResolveApproval: (String, Boolean) -> Unit,
    onDismissNotification: (String) -> Unit
) {
    val palette = MaterialTheme.bizChefs
    var selectedPeriod by rememberSaveable { mutableStateOf(PerformancePeriod.THIS_MONTH) }
    var showCreateBusiness by remember { mutableStateOf(false) }
    var showCreateTask by remember { mutableStateOf(false) }
    var showLogLedger by remember { mutableStateOf(false) }
    var showNotificationsSheet by remember { mutableStateOf(false) }

    val openTasksCount = remember(state.scopedTasks) {
        state.scopedTasks.count { it.status != TaskStatus.COMPLETED }
    }
    val completedTasksCount = remember(state.scopedTasks) {
        state.scopedTasks.count { it.status == TaskStatus.COMPLETED }
    }
    val activeBusinessesCount = remember(state.businesses) {
        state.businesses.count { it.active }
    }
    val activeAgentsCount = remember(state.scopedAgents) {
        state.scopedAgents.count { it.status == AgentStatus.ACTIVE }
    }
    val revenueSummary = remember(state.scopedRecords, state.selectedBusiness) {
        val preferredCurrency = state.selectedBusiness?.currency
            ?: state.scopedRecords.firstOrNull()?.currency
            ?: "USD"
        val matchingEntries = state.scopedRecords.filter {
            it.currency == preferredCurrency &&
                (it.entryType == LedgerEntryType.REVENUE || it.entryType == LedgerEntryType.INVOICE)
        }
        val totalMinor = matchingEntries.sumOf { it.amountCents }
        if (matchingEntries.isEmpty()) {
            "—" to 0
        } else {
            formatCurrencyCents(totalMinor, preferredCurrency) to matchingEntries.size
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Brand Header with Notification Bell & Profile Menu
        item {
            HomeTopBar(
                ownerName = state.session.ownerName,
                unreadNotificationCount = state.scopedNotifications.size,
                currentThemeMode = state.session.themeMode,
                currentLanguage = state.session.language,
                onOpenNotifications = { showNotificationsSheet = true },
                onSelectThemeMode = onSelectThemeMode,
                onSelectLanguage = onSelectLanguage,
                onOpenSettings = onOpenSettings,
                onLockSession = onLockSession
            )
        }

        // Executive Welcome Hero Banner
        item {
            WelcomeHeroBanner(
                ownerName = state.session.ownerName,
                onOpenAssistant = onOpenAssistant
            )
        }

        // Multi-Business Scope Filter Chips (shown cleanly)
        if (state.businesses.isNotEmpty()) {
            item {
                BusinessScopeSelector(
                    businesses = state.businesses,
                    selectedBusinessId = state.session.selectedBusinessId,
                    allBusinessesLabel = stringResource(R.string.home_all_businesses),
                    onSelect = onSelectBusiness
                )
            }
        }

        // 2x2 Summary KPI Grid matching Reference Visual Rhythm
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SummaryMetricCard(
                        title = stringResource(R.string.home_kpi_tasks),
                        value = openTasksCount.toString(),
                        subLabel = if (completedTasksCount > 0) {
                            pluralStringResource(R.plurals.home_kpi_tasks_done, completedTasksCount, completedTasksCount)
                        } else {
                            pluralStringResource(R.plurals.home_kpi_tasks_total, state.scopedTasks.size, state.scopedTasks.size)
                        },
                        icon = Icons.Outlined.DateRange,
                        iconTint = palette.cobalt,
                        iconBackground = palette.cobaltContainer,
                        subLabelColor = if (openTasksCount > 0) palette.cobalt else palette.emerald,
                        onClick = onOpenTasks,
                        modifier = Modifier.weight(1f),
                        testTag = "home_kpi_tasks"
                    )
                    SummaryMetricCard(
                        title = stringResource(R.string.home_kpi_revenue),
                        value = revenueSummary.first,
                        subLabel = if (revenueSummary.second > 0) {
                            pluralStringResource(R.plurals.home_kpi_entries_count, revenueSummary.second, revenueSummary.second)
                        } else {
                            stringResource(R.string.home_kpi_no_entries)
                        },
                        icon = Icons.Outlined.AccountBalanceWallet,
                        iconTint = palette.emerald,
                        iconBackground = palette.emeraldContainer,
                        subLabelColor = if (revenueSummary.second > 0) palette.emerald else palette.textMuted,
                        onClick = onOpenReports,
                        modifier = Modifier.weight(1f),
                        testTag = "home_kpi_revenue"
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SummaryMetricCard(
                        title = stringResource(R.string.home_kpi_businesses),
                        value = activeBusinessesCount.toString(),
                        subLabel = pluralStringResource(R.plurals.home_kpi_agents_count, activeAgentsCount, activeAgentsCount),
                        icon = Icons.Outlined.Group,
                        iconTint = palette.amber,
                        iconBackground = palette.amberContainer,
                        subLabelColor = palette.amber,
                        onClick = onOpenBusinesses,
                        modifier = Modifier.weight(1f),
                        testTag = "home_kpi_businesses"
                    )
                    SummaryMetricCard(
                        title = stringResource(R.string.home_kpi_approvals),
                        value = state.scopedApprovals.size.toString(),
                        subLabel = if (state.scopedApprovals.isNotEmpty()) {
                            stringResource(R.string.home_kpi_approvals_pending)
                        } else {
                            stringResource(R.string.home_kpi_approvals_clear)
                        },
                        icon = Icons.Outlined.VerifiedUser,
                        iconTint = palette.violet,
                        iconBackground = palette.violetContainer,
                        subLabelColor = if (state.scopedApprovals.isNotEmpty()) palette.violet else palette.emerald,
                        onClick = onOpenTasks,
                        modifier = Modifier.weight(1f),
                        testTag = "home_kpi_approvals"
                    )
                }
            }
        }

        // Business Performance Smooth Gold Area Chart
        item {
            BusinessPerformanceChartCard(
                records = state.scopedRecords,
                selectedPeriod = selectedPeriod,
                onSelectPeriod = { selectedPeriod = it },
                onLogEntryClick = {
                    if (state.businesses.isEmpty()) showCreateBusiness = true else showLogLedger = true
                }
            )
        }

        // Full-Width Prominent Gold CTA Button
        item {
            GoldPrimaryButton(
                text = stringResource(R.string.action_new_task),
                icon = Icons.Outlined.EventAvailable,
                onClick = { showCreateTask = true },
                modifier = Modifier.testTag("home_primary_new_task_btn")
            )
        }

        // Quick Actions (4-tile row matching Reference)
        item {
            SectionHeader(title = stringResource(R.string.home_section_quick_actions))
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                QuickActionTile(
                    label = stringResource(R.string.quick_view_tasks),
                    icon = Icons.Outlined.DateRange,
                    iconTint = palette.cobalt,
                    iconBackground = palette.cobaltContainer,
                    onClick = onOpenTasks,
                    modifier = Modifier.weight(1f),
                    testTag = "quick_view_tasks"
                )
                QuickActionTile(
                    label = stringResource(R.string.quick_view_reports),
                    icon = Icons.Outlined.BarChart,
                    iconTint = palette.emerald,
                    iconBackground = palette.emeraldContainer,
                    onClick = onOpenReports,
                    modifier = Modifier.weight(1f),
                    testTag = "quick_view_reports"
                )
                QuickActionTile(
                    label = stringResource(R.string.nav_settings),
                    icon = Icons.Outlined.Settings,
                    iconTint = palette.violet,
                    iconBackground = palette.violetContainer,
                    onClick = onOpenSettings,
                    modifier = Modifier.weight(1f),
                    testTag = "quick_settings"
                )
                QuickActionTile(
                    label = stringResource(R.string.quick_support),
                    icon = Icons.Outlined.HeadsetMic,
                    iconTint = palette.amber,
                    iconBackground = palette.amberContainer,
                    onClick = onOpenSupport,
                    modifier = Modifier.weight(1f),
                    testTag = "quick_support"
                )
            }
        }

        // Pending Approvals Action Queue (only expanded prominently when pending, else crisp status)
        if (state.scopedApprovals.isNotEmpty()) {
            item {
                SectionHeader(
                    title = stringResource(R.string.home_section_approvals),
                    actionLabel = stringResource(R.string.common_view_all),
                    onActionClick = onOpenTasks
                )
                Spacer(Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    state.scopedApprovals.take(3).forEach { approval ->
                        LuxuryCard(highlighted = true) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = approval.agentName,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = palette.gold,
                                    modifier = Modifier.weight(1f)
                                )
                                StatusPill(
                                    label = approval.actionType,
                                    color = palette.amber,
                                    containerColor = palette.amberContainer
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = approval.summary,
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.textPrimary
                            )
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    onClick = { onResolveApproval(approval.id, true) },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = palette.emerald,
                                        contentColor = palette.background
                                    ),
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Text(stringResource(R.string.action_approve))
                                }
                                OutlinedButton(
                                    onClick = { onResolveApproval(approval.id, false) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Text(stringResource(R.string.action_reject), color = palette.crimson)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Today's Tasks Preview
        item {
            SectionHeader(
                title = stringResource(R.string.home_section_tasks),
                actionLabel = stringResource(R.string.action_new_task),
                onActionClick = { showCreateTask = true }
            )
            Spacer(Modifier.height(8.dp))
            if (state.scopedTasks.isEmpty()) {
                EmptyStateCard(
                    icon = Icons.Outlined.TaskAlt,
                    message = stringResource(R.string.home_empty_tasks),
                    ctaLabel = stringResource(R.string.action_new_task),
                    onCtaClick = { showCreateTask = true }
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.scopedTasks.take(4).forEach { task ->
                        val bizName = state.businesses.firstOrNull { it.id == task.businessId }?.name
                            ?: stringResource(R.string.assistant_scope_personal)
                        LuxuryCard(onClick = { onCycleTaskStatus(task) }) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = task.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = palette.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = "$bizName • ${task.priority.name}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.textSecondary
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                val (pillColor, pillBg) = when (task.status) {
                                    TaskStatus.COMPLETED -> palette.emerald to palette.emeraldContainer
                                    TaskStatus.IN_PROGRESS -> palette.cobalt to palette.cobaltContainer
                                    TaskStatus.BLOCKED -> palette.crimson to palette.crimsonContainer
                                    TaskStatus.PENDING -> palette.gold to palette.goldContainer
                                }
                                StatusPill(label = task.status.name, color = pillColor, containerColor = pillBg)
                            }
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(8.dp)) }
    }

    if (showCreateBusiness) {
        CreateBusinessDialog(
            onDismiss = { showCreateBusiness = false },
            onConfirm = { name, industry, currency, desc ->
                onCreateBusiness(name, industry, currency, desc)
                showCreateBusiness = false
            }
        )
    }

    if (showCreateTask) {
        CreateTaskDialog(
            businesses = state.businesses,
            initialBusinessId = state.session.selectedBusinessId,
            onDismiss = { showCreateTask = false },
            onConfirm = { bizId, title, notes, priority ->
                onCreateTask(bizId, null, title, notes, priority)
                showCreateTask = false
            }
        )
    }

    if (showLogLedger && state.businesses.isNotEmpty()) {
        val targetBiz = state.selectedBusiness ?: state.businesses.first()
        AddFinancialRecordDialog(
            currency = targetBiz.currency,
            onDismiss = { showLogLedger = false },
            onConfirm = { type, title, amount ->
                onLogFinancialRecord(targetBiz.id, type, title, amount, targetBiz.currency)
                showLogLedger = false
            }
        )
    }

    if (showNotificationsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showNotificationsSheet = false },
            containerColor = palette.card
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = stringResource(R.string.home_section_notifications),
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.textPrimary
                )
                if (state.scopedNotifications.isEmpty()) {
                    EmptyStateCard(
                        icon = Icons.Outlined.NotificationsNone,
                        message = stringResource(R.string.home_empty_notifications)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(state.scopedNotifications, key = { it.id }) { notif ->
                            LuxuryCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(notif.title, style = MaterialTheme.typography.titleSmall, color = palette.gold)
                                        Spacer(Modifier.height(2.dp))
                                        Text(notif.body, style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                                    }
                                    IconButton(
                                        onClick = { onDismissNotification(notif.id) },
                                        modifier = Modifier.minimumInteractiveComponentSize()
                                    ) {
                                        Icon(Icons.Outlined.Done, contentDescription = stringResource(R.string.common_dismiss), tint = palette.emerald)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
