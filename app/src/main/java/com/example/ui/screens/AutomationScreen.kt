package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.*
import com.example.ui.components.*
import com.example.ui.theme.*
import com.example.ui.viewmodel.DashboardUiState

@Composable
fun AutomationScreen(
    state: DashboardUiState,
    onCreateRule: (String?, String, AutomationTrigger, String, AutomationAction, Boolean) -> Unit,
    onToggleRule: (String, Boolean) -> Unit,
    onExecuteRule: (AutomationRule) -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var showCreate by remember { mutableStateOf(false) }
    val isArabic = state.session.language == AppLanguage.ARABIC

    val successLogs = state.automationLogs.filter { it.succeeded }
    val failureLogs = state.automationLogs.filter { !it.succeeded }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.auto_title),
                style = MaterialTheme.typography.headlineSmall,
                color = SoftIvory,
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = { showCreate = true },
                colors = ButtonDefaults.buttonColors(containerColor = ChampagneGold, contentColor = ObsidianBlack),
                modifier = Modifier
                    .testTag("auto_create_btn")
                    .minimumInteractiveComponentSize()
            ) {
                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.auto_create))
            }
        }

        TabRow(
            selectedTabIndex = selectedTab,
            containerColor = CharcoalDeep,
            contentColor = ChampagneGold
        ) {
            Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text(stringResource(R.string.auto_tab_rules)) })
            Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text(stringResource(R.string.auto_tab_history)) })
            Tab(selected = selectedTab == 2, onClick = { selectedTab = 2 }, text = { Text(stringResource(R.string.auto_tab_failures)) })
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when (selectedTab) {
                0 -> {
                    if (state.automationRules.isEmpty()) {
                        item {
                            EmptyStateCard(
                                icon = Icons.Outlined.Bolt,
                                message = stringResource(R.string.auto_empty_rules),
                                ctaLabel = stringResource(R.string.auto_create),
                                onCtaClick = { showCreate = true }
                            )
                        }
                    } else {
                        items(state.automationRules, key = { it.id }) { rule ->
                            val bizName = state.businesses.firstOrNull { it.id == rule.businessId }?.name
                                ?: stringResource(R.string.assistant_scope_personal)
                            LuxuryCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(rule.name, style = MaterialTheme.typography.titleMedium, color = SoftIvory)
                                        Text(bizName, style = MaterialTheme.typography.bodySmall, color = ChampagneGold)
                                    }
                                    Switch(
                                        checked = rule.enabled,
                                        onCheckedChange = { onToggleRule(rule.id, it) }
                                    )
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = "Trigger: ${if (isArabic) rule.trigger.labelAr else rule.trigger.labelEn}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = SilverText
                                )
                                Text(
                                    text = "Condition: ${rule.conditionText}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MutedSlate
                                )
                                Text(
                                    text = "Action: ${if (isArabic) rule.action.labelAr else rule.action.labelEn}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = SilverText
                                )
                                Spacer(Modifier.height(10.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    StatusPill(
                                        label = if (rule.requireApproval) "Approval Required" else "Auto-Execute",
                                        color = if (rule.requireApproval) AmberWarning else EmeraldSuccess,
                                        containerColor = if (rule.requireApproval) AmberContainer else EmeraldContainer
                                    )
                                    OutlinedButton(
                                        onClick = { onExecuteRule(rule) },
                                        modifier = Modifier.minimumInteractiveComponentSize()
                                    ) {
                                        Text(stringResource(R.string.auto_run_dry), color = ChampagneGold)
                                    }
                                }
                            }
                        }
                    }
                }
                1 -> {
                    if (successLogs.isEmpty()) {
                        item { EmptyStateCard(icon = Icons.Outlined.History, message = stringResource(R.string.auto_empty_history)) }
                    } else {
                        items(successLogs, key = { it.id }) { log ->
                            LuxuryCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(log.ruleName, style = MaterialTheme.typography.titleSmall, color = EmeraldSuccess, modifier = Modifier.weight(1f))
                                    StatusPill(
                                        label = "${log.outcome.name} (${log.attemptCount}x)",
                                        color = if (log.outcome == AutomationOutcome.QUEUED) AmberWarning else EmeraldSuccess,
                                        containerColor = if (log.outcome == AutomationOutcome.QUEUED) AmberContainer else EmeraldContainer
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(log.message, style = MaterialTheme.typography.bodySmall, color = SoftIvory)
                                Text(formatTimestamp(log.timestamp), style = MaterialTheme.typography.labelSmall, color = MutedSlate)
                            }
                        }
                    }
                }
                else -> {
                    if (failureLogs.isEmpty()) {
                        item { EmptyStateCard(icon = Icons.Outlined.ErrorOutline, message = stringResource(R.string.auto_empty_failures)) }
                    } else {
                        items(failureLogs, key = { it.id }) { log ->
                            LuxuryCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(log.ruleName, style = MaterialTheme.typography.titleSmall, color = CrimsonError, modifier = Modifier.weight(1f))
                                    StatusPill(
                                        label = "${log.outcome.name} (${log.attemptCount}x)",
                                        color = if (log.outcome == AutomationOutcome.SKIPPED) AmberWarning else CrimsonError,
                                        containerColor = if (log.outcome == AutomationOutcome.SKIPPED) AmberContainer else CrimsonContainer
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(log.message, style = MaterialTheme.typography.bodySmall, color = SoftIvory)
                                Text(formatTimestamp(log.timestamp), style = MaterialTheme.typography.labelSmall, color = MutedSlate)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreate) {
        CreateAutomationDialog(
            businesses = state.businesses,
            isArabic = isArabic,
            onDismiss = { showCreate = false },
            onConfirm = { bizId, name, trigger, cond, action, reqApproval ->
                onCreateRule(bizId, name, trigger, cond, action, reqApproval)
                showCreate = false
            }
        )
    }
}

@Composable
private fun CreateAutomationDialog(
    businesses: List<Business>,
    isArabic: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String?, String, AutomationTrigger, String, AutomationAction, Boolean) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var selectedBizId by remember { mutableStateOf<String?>(null) }
    var trigger by remember { mutableStateOf(AutomationTrigger.MANUAL_DISPATCH) }
    var condition by remember { mutableStateOf("") }
    var action by remember { mutableStateOf(AutomationAction.GENERATE_BRIEFING) }
    var requireApproval by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.auto_create)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(stringResource(R.string.auto_name_hint)) }, singleLine = true)
                Text("Scope", style = MaterialTheme.typography.labelMedium, color = ChampagneGold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item { FilterChip(selected = selectedBizId == null, onClick = { selectedBizId = null }, label = { Text("All / Personal") }) }
                    items(businesses, key = { it.id }) { biz ->
                        FilterChip(selected = selectedBizId == biz.id, onClick = { selectedBizId = biz.id }, label = { Text(biz.name) })
                    }
                }
                Text(stringResource(R.string.auto_trigger_label), style = MaterialTheme.typography.labelMedium, color = ChampagneGold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(AutomationTrigger.entries) { t ->
                        FilterChip(selected = trigger == t, onClick = { trigger = t }, label = { Text(if (isArabic) t.labelAr else t.labelEn) })
                    }
                }
                OutlinedTextField(value = condition, onValueChange = { condition = it }, label = { Text(stringResource(R.string.auto_condition_hint)) })
                Text(stringResource(R.string.auto_action_label), style = MaterialTheme.typography.labelMedium, color = ChampagneGold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(AutomationAction.entries) { a ->
                        FilterChip(selected = action == a, onClick = { action = a }, label = { Text(if (isArabic) a.labelAr else a.labelEn) })
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = requireApproval, onCheckedChange = { requireApproval = it })
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.auto_require_approval), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(onClick = { if (name.isNotBlank()) onConfirm(selectedBizId, name, trigger, condition, action, requireApproval) }) {
                Text(stringResource(R.string.common_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        }
    )
}
