package com.example.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.*
import com.example.ui.components.*
import com.example.ui.theme.*
import com.example.ui.viewmodel.DashboardUiState

@Composable
fun HomeScreen(
    state: DashboardUiState,
    onSelectBusiness: (String?) -> Unit,
    onOpenAssistant: () -> Unit,
    onOpenBusinesses: () -> Unit,
    onOpenAgents: () -> Unit,
    onOpenAutomation: () -> Unit,
    onCreateBusiness: (String, String, String, String) -> Unit,
    onCreateTask: (String?, String?, String, String, TaskPriority) -> Unit,
    onCycleTaskStatus: (BusinessTask) -> Unit,
    onResolveApproval: (String, Boolean) -> Unit,
    onDismissNotification: (String) -> Unit
) {
    var showCreateBusiness by remember { mutableStateOf(false) }
    var showCreateTask by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Executive Hero Header
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.large)
                    .border(1.dp, GoldHairline, MaterialTheme.shapes.large)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.img_bizchefs_hero_1796335504808),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize()
                )
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(
                                    ObsidianBlack.copy(alpha = 0.92f),
                                    ObsidianBlack.copy(alpha = 0.65f)
                                )
                            )
                        )
                )
                Column(modifier = Modifier.padding(20.dp)) {
                    StatusPill(
                        label = "${stringResource(R.string.home_welcome_prefix)} • ${state.session.role.titleEn}",
                        color = ChampagneGold,
                        containerColor = GoldContainerDark.copy(alpha = 0.9f)
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = state.session.ownerName.ifBlank { stringResource(R.string.brand_name) },
                        style = MaterialTheme.typography.headlineMedium,
                        color = SoftIvory
                    )
                    Text(
                        text = stringResource(R.string.brand_tagline),
                        style = MaterialTheme.typography.bodySmall,
                        color = SilverText
                    )
                    Spacer(Modifier.height(14.dp))
                    Button(
                        onClick = onOpenAssistant,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ChampagneGold,
                            contentColor = ObsidianBlack
                        ),
                        modifier = Modifier
                            .testTag("home_open_assistant_btn")
                            .minimumInteractiveComponentSize()
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.home_ai_shortcut_title))
                        Spacer(Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }

        // Business Scope Selector
        item {
            BusinessScopeSelector(
                businesses = state.businesses,
                selectedBusinessId = state.session.selectedBusinessId,
                allBusinessesLabel = stringResource(R.string.home_all_businesses),
                onSelect = onSelectBusiness
            )
        }

        // All-Business / Selected Business KPI Strip
        item {
            SectionHeader(title = stringResource(R.string.home_section_overview))
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                KpiTile(
                    label = stringResource(R.string.home_kpi_businesses),
                    value = state.businesses.size.toString(),
                    icon = Icons.Outlined.Business,
                    modifier = Modifier.weight(1f)
                )
                KpiTile(
                    label = stringResource(R.string.home_kpi_agents),
                    value = state.scopedAgents.count { it.status == AgentStatus.ACTIVE }.toString(),
                    icon = Icons.Outlined.SmartToy,
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                KpiTile(
                    label = stringResource(R.string.home_kpi_tasks),
                    value = state.scopedTasks.count { it.status != TaskStatus.COMPLETED }.toString(),
                    icon = Icons.Outlined.TaskAlt,
                    modifier = Modifier.weight(1f)
                )
                KpiTile(
                    label = stringResource(R.string.home_kpi_approvals),
                    value = state.scopedApprovals.size.toString(),
                    icon = Icons.Outlined.VerifiedUser,
                    accent = if (state.scopedApprovals.isNotEmpty()) AmberWarning else ChampagneGold,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Quick Actions
        item {
            SectionHeader(title = stringResource(R.string.home_section_quick_actions))
            Spacer(Modifier.height(8.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    QuickActionPill(
                        label = stringResource(R.string.action_new_business),
                        icon = Icons.Outlined.AddBusiness,
                        tag = "quick_new_business",
                        onClick = { showCreateBusiness = true }
                    )
                }
                item {
                    QuickActionPill(
                        label = stringResource(R.string.action_new_task),
                        icon = Icons.Outlined.AddTask,
                        tag = "quick_new_task",
                        onClick = { showCreateTask = true }
                    )
                }
                item {
                    QuickActionPill(
                        label = stringResource(R.string.action_new_agent),
                        icon = Icons.Outlined.PersonAddAlt,
                        tag = "quick_new_agent",
                        onClick = onOpenAgents
                    )
                }
                item {
                    QuickActionPill(
                        label = stringResource(R.string.action_new_automation),
                        icon = Icons.Outlined.Bolt,
                        tag = "quick_new_automation",
                        onClick = onOpenAutomation
                    )
                }
            }
        }

        // Pending Approvals
        item {
            SectionHeader(title = stringResource(R.string.home_section_approvals))
            Spacer(Modifier.height(8.dp))
            if (state.scopedApprovals.isEmpty()) {
                EmptyStateCard(
                    icon = Icons.Outlined.VerifiedUser,
                    message = stringResource(R.string.home_empty_approvals)
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    state.scopedApprovals.take(4).forEach { approval ->
                        LuxuryCard(highlighted = true) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = approval.agentName,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = ChampagneGold
                                )
                                StatusPill(
                                    label = approval.actionType,
                                    color = AmberWarning,
                                    containerColor = AmberContainer
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = approval.summary,
                                style = MaterialTheme.typography.bodyMedium,
                                color = SoftIvory
                            )
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    onClick = { onResolveApproval(approval.id, true) },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = EmeraldSuccess,
                                        contentColor = ObsidianBlack
                                    ),
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Text(stringResource(R.string.action_approve))
                                }
                                OutlinedButton(
                                    onClick = { onResolveApproval(approval.id, false) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Text(stringResource(R.string.action_reject), color = CrimsonError)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Today's Tasks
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
                    state.scopedTasks.take(5).forEach { task ->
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
                                        color = SoftIvory,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = "$bizName • ${task.priority.name}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MutedSlate
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                val (pillColor, pillBg) = when (task.status) {
                                    TaskStatus.COMPLETED -> EmeraldSuccess to EmeraldContainer
                                    TaskStatus.IN_PROGRESS -> CobaltInfo to CobaltContainer
                                    TaskStatus.BLOCKED -> CrimsonError to CrimsonContainer
                                    TaskStatus.PENDING -> ChampagneGold to GoldContainerDark
                                }
                                StatusPill(label = task.status.name, color = pillColor, containerColor = pillBg)
                            }
                        }
                    }
                }
            }
        }

        // Important Notifications
        item {
            SectionHeader(title = stringResource(R.string.home_section_notifications))
            Spacer(Modifier.height(8.dp))
            if (state.scopedNotifications.isEmpty()) {
                EmptyStateCard(
                    icon = Icons.Outlined.NotificationsNone,
                    message = stringResource(R.string.home_empty_notifications)
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.scopedNotifications.take(4).forEach { notif ->
                        LuxuryCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(notif.title, style = MaterialTheme.typography.titleSmall, color = ChampagneGold)
                                    Spacer(Modifier.height(2.dp))
                                    Text(notif.body, style = MaterialTheme.typography.bodySmall, color = SilverText)
                                }
                                IconButton(
                                    onClick = { onDismissNotification(notif.id) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Outlined.Done, contentDescription = "Dismiss", tint = MutedSlate)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Business Performance Summary (Honest verified records only)
        item {
            SectionHeader(
                title = stringResource(R.string.home_section_performance),
                actionLabel = if (state.businesses.isNotEmpty()) stringResource(R.string.nav_businesses) else null,
                onActionClick = onOpenBusinesses
            )
            Spacer(Modifier.height(8.dp))
            if (state.scopedRecords.isEmpty()) {
                EmptyStateCard(
                    icon = Icons.Outlined.AccountBalance,
                    message = stringResource(R.string.home_empty_performance),
                    ctaLabel = if (state.businesses.isEmpty()) stringResource(R.string.action_new_business) else null,
                    onCtaClick = if (state.businesses.isEmpty()) ({ showCreateBusiness = true }) else null
                )
            } else {
                val grouped = state.scopedRecords.groupBy { it.currency }
                LuxuryCard {
                    grouped.forEach { (currency, list) ->
                        val revenue = list.filter { it.entryType == LedgerEntryType.REVENUE }.sumOf { it.amountCents }
                        val expense = list.filter { it.entryType == LedgerEntryType.EXPENSE }.sumOf { it.amountCents }
                        Text(
                            text = "Owner-Verified Ledger ($currency)",
                            style = MaterialTheme.typography.titleSmall,
                            color = ChampagneGold
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Recorded Revenue", style = MaterialTheme.typography.bodySmall, color = SilverText)
                            Text(formatCurrencyCents(revenue, currency), style = MaterialTheme.typography.labelLarge, color = EmeraldSuccess)
                        }
                        Spacer(Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Recorded Expenses", style = MaterialTheme.typography.bodySmall, color = SilverText)
                            Text(formatCurrencyCents(expense, currency), style = MaterialTheme.typography.labelLarge, color = CrimsonError)
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                    Text(
                        text = "Reflects manual verified entries only. External bank feeds are not connected.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MutedSlate
                    )
                }
            }
        }

        // Recent Activity
        item {
            SectionHeader(title = stringResource(R.string.home_section_activity))
            Spacer(Modifier.height(8.dp))
            if (state.scopedAuditEvents.isEmpty()) {
                EmptyStateCard(
                    icon = Icons.Outlined.History,
                    message = stringResource(R.string.home_empty_activity)
                )
            } else {
                LuxuryCard {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        state.scopedAuditEvents.take(5).forEach { ev ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Top
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(ev.action, style = MaterialTheme.typography.labelLarge, color = SoftIvory)
                                    Text(ev.details, style = MaterialTheme.typography.bodySmall, color = MutedSlate)
                                }
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = formatTimestamp(ev.timestamp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ChampagneGold
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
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
}

@Composable
private fun KpiTile(
    label: String,
    value: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    accent: Color = ChampagneGold
) {
    LuxuryCard(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = SilverText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(18.dp)
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.headlineMedium,
            color = SoftIvory
        )
    }
}

@Composable
private fun QuickActionPill(
    label: String,
    icon: ImageVector,
    tag: String,
    onClick: () -> Unit
) {
    ElevatedButton(
        onClick = onClick,
        colors = ButtonDefaults.elevatedButtonColors(
            containerColor = CharcoalElevated,
            contentColor = ChampagneGold
        ),
        modifier = Modifier
            .testTag(tag)
            .minimumInteractiveComponentSize()
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}
