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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.*
import com.example.ui.components.*
import com.example.ui.theme.BrandGold
import com.example.ui.theme.BrandGoldInk
import com.example.ui.theme.bizChefs
import com.example.ui.viewmodel.DashboardUiState

@Composable
fun TasksScreen(
    state: DashboardUiState,
    onSelectBusiness: (String?) -> Unit,
    onCreateTask: (String?, String?, String, String, TaskPriority) -> Unit,
    onCycleTaskStatus: (BusinessTask) -> Unit,
    onResolveApproval: (String, Boolean) -> Unit,
    onOpenBusinesses: () -> Unit
) {
    val palette = MaterialTheme.bizChefs
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var showCreateTask by remember { mutableStateOf(false) }

    val openTasks = remember(state.scopedTasks) {
        state.scopedTasks.filter { it.status != TaskStatus.COMPLETED }
    }
    val completedTasks = remember(state.scopedTasks) {
        state.scopedTasks.filter { it.status == TaskStatus.COMPLETED }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.tasks_screen_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = palette.textPrimary
                )
                Text(
                    text = stringResource(R.string.tasks_screen_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary
                )
            }
            Button(
                onClick = { showCreateTask = true },
                colors = ButtonDefaults.buttonColors(
                    containerColor = BrandGold,
                    contentColor = BrandGoldInk
                ),
                modifier = Modifier
                    .testTag("tasks_create_btn")
                    .minimumInteractiveComponentSize()
            ) {
                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.action_new_task))
            }
        }

        if (state.businesses.isNotEmpty()) {
            Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                BusinessScopeSelector(
                    businesses = state.businesses,
                    selectedBusinessId = state.session.selectedBusinessId,
                    allBusinessesLabel = stringResource(R.string.home_all_businesses),
                    onSelect = onSelectBusiness
                )
            }
        }

        SecondaryTabRow(
            selectedTabIndex = selectedTab,
            containerColor = palette.card,
            contentColor = palette.gold
        ) {
            Tab(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                text = { Text("${stringResource(R.string.tasks_tab_active)} (${openTasks.size})", maxLines = 1) }
            )
            Tab(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                text = { Text("${stringResource(R.string.tasks_tab_approvals)} (${state.scopedApprovals.size})", maxLines = 1) }
            )
            Tab(
                selected = selectedTab == 2,
                onClick = { selectedTab = 2 },
                text = { Text("${stringResource(R.string.tasks_tab_completed)} (${completedTasks.size})", maxLines = 1) }
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when (selectedTab) {
                0 -> {
                    if (openTasks.isEmpty()) {
                        item {
                            EmptyStateCard(
                                icon = Icons.Outlined.TaskAlt,
                                message = stringResource(R.string.home_empty_tasks),
                                ctaLabel = stringResource(R.string.action_new_task),
                                onCtaClick = { showCreateTask = true }
                            )
                        }
                    } else {
                        items(openTasks, key = { it.id }) { task ->
                            TaskItemCard(
                                task = task,
                                businesses = state.businesses,
                                onCycleStatus = { onCycleTaskStatus(task) }
                            )
                        }
                    }
                    item {
                        OutlinedButton(
                            onClick = onOpenBusinesses,
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Outlined.BusinessCenter, contentDescription = null, tint = palette.gold)
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.biz_title), color = palette.gold)
                        }
                    }
                }

                1 -> {
                    if (state.scopedApprovals.isEmpty()) {
                        item {
                            EmptyStateCard(
                                icon = Icons.Outlined.VerifiedUser,
                                message = stringResource(R.string.home_empty_approvals)
                            )
                        }
                    } else {
                        items(state.scopedApprovals, key = { it.id }) { approval ->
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
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = formatTimestamp(approval.createdAt),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textMuted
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

                else -> {
                    if (completedTasks.isEmpty()) {
                        item {
                            EmptyStateCard(
                                icon = Icons.Outlined.CheckCircleOutline,
                                message = stringResource(R.string.tasks_empty_completed)
                            )
                        }
                    } else {
                        items(completedTasks, key = { it.id }) { task ->
                            TaskItemCard(
                                task = task,
                                businesses = state.businesses,
                                onCycleStatus = { onCycleTaskStatus(task) }
                            )
                        }
                    }
                }
            }
        }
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
private fun TaskItemCard(
    task: BusinessTask,
    businesses: List<Business>,
    onCycleStatus: () -> Unit
) {
    val palette = MaterialTheme.bizChefs
    val bizName = businesses.firstOrNull { it.id == task.businessId }?.name
        ?: stringResource(R.string.assistant_scope_personal)
    val (pillColor, pillBg) = when (task.status) {
        TaskStatus.COMPLETED -> palette.emerald to palette.emeraldContainer
        TaskStatus.IN_PROGRESS -> palette.cobalt to palette.cobaltContainer
        TaskStatus.BLOCKED -> palette.crimson to palette.crimsonContainer
        TaskStatus.PENDING -> palette.gold to palette.goldContainer
    }
    LuxuryCard(onClick = onCycleStatus) {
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
                    maxLines = 2,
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
            StatusPill(label = task.status.name, color = pillColor, containerColor = pillBg)
        }
        if (task.notes.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = task.notes,
                style = MaterialTheme.typography.bodySmall,
                color = palette.textMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
