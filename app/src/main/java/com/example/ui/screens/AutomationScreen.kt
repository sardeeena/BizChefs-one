package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.*
import com.example.ui.components.*
import com.example.ui.theme.BrandGold
import com.example.ui.theme.BrandGoldInk
import com.example.ui.theme.bizChefs
import com.example.ui.viewmodel.DashboardUiState

@Composable
fun AutomationScreen(
    state: DashboardUiState,
    onCreateRule: (String?, String, AutomationTrigger, String, AutomationAction, Boolean) -> Unit,
    onToggleRule: (String, Boolean) -> Unit,
    onExecuteRule: (AutomationRule) -> Unit,
    onBack: (() -> Unit)? = null
) {
    if (onBack != null) {
        BackHandler(onBack = onBack)
    }
    val palette = MaterialTheme.bizChefs
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var showCreate by remember { mutableStateOf(false) }
    val isArabic = state.session.language == AppLanguage.ARABIC

    val successLogs = state.automationLogs.filter { it.succeeded }
    val failureLogs = state.automationLogs.filter { !it.succeeded }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                if (onBack != null) {
                    IconButton(onClick = onBack, modifier = Modifier.minimumInteractiveComponentSize()) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.common_back), tint = palette.gold)
                    }
                }
                Text(
                    text = stringResource(R.string.auto_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = palette.textPrimary
                )
            }
            Button(
                onClick = { showCreate = true },
                colors = ButtonDefaults.buttonColors(containerColor = BrandGold, contentColor = BrandGoldInk),
                modifier = Modifier
                    .testTag("auto_create_btn")
                    .minimumInteractiveComponentSize()
            ) {
                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.auto_create))
            }
        }

        SecondaryTabRow(
            selectedTabIndex = selectedTab,
            containerColor = palette.card,
            contentColor = palette.gold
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
                                        Text(rule.name, style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                                        Text(bizName, style = MaterialTheme.typography.bodySmall, color = palette.gold)
                                    }
                                    Switch(
                                        checked = rule.enabled,
                                        onCheckedChange = { onToggleRule(rule.id, it) }
                                    )
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = stringResource(
                                        R.string.auto_trigger_prefix,
                                        if (isArabic) rule.trigger.labelAr else rule.trigger.labelEn
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textSecondary
                                )
                                Text(
                                    text = stringResource(R.string.auto_condition_prefix, rule.conditionText),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textMuted
                                )
                                Text(
                                    text = stringResource(
                                        R.string.auto_action_prefix,
                                        if (isArabic) rule.action.labelAr else rule.action.labelEn
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textSecondary
                                )
                                Spacer(Modifier.height(10.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    StatusPill(
                                        label = if (rule.requireApproval) {
                                            stringResource(R.string.auto_approval_required_pill)
                                        } else {
                                            stringResource(R.string.auto_execute_pill)
                                        },
                                        color = if (rule.requireApproval) palette.amber else palette.emerald,
                                        containerColor = if (rule.requireApproval) palette.amberContainer else palette.emeraldContainer
                                    )
                                    OutlinedButton(
                                        onClick = { onExecuteRule(rule) },
                                        modifier = Modifier.minimumInteractiveComponentSize()
                                    ) {
                                        Text(stringResource(R.string.auto_run_dry), color = palette.gold)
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
                                    Text(log.ruleName, style = MaterialTheme.typography.titleSmall, color = palette.emerald, modifier = Modifier.weight(1f))
                                    StatusPill(
                                        label = "${log.outcome.name} (${log.attemptCount}x)",
                                        color = if (log.outcome == AutomationOutcome.QUEUED) palette.amber else palette.emerald,
                                        containerColor = if (log.outcome == AutomationOutcome.QUEUED) palette.amberContainer else palette.emeraldContainer
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(log.message, style = MaterialTheme.typography.bodySmall, color = palette.textPrimary)
                                Text(formatTimestamp(log.timestamp), style = MaterialTheme.typography.labelSmall, color = palette.textMuted)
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
                                    Text(log.ruleName, style = MaterialTheme.typography.titleSmall, color = palette.crimson, modifier = Modifier.weight(1f))
                                    StatusPill(
                                        label = "${log.outcome.name} (${log.attemptCount}x)",
                                        color = if (log.outcome == AutomationOutcome.SKIPPED) palette.amber else palette.crimson,
                                        containerColor = if (log.outcome == AutomationOutcome.SKIPPED) palette.amberContainer else palette.crimsonContainer
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(log.message, style = MaterialTheme.typography.bodySmall, color = palette.textPrimary)
                                Text(formatTimestamp(log.timestamp), style = MaterialTheme.typography.labelSmall, color = palette.textMuted)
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
    val palette = MaterialTheme.bizChefs
    var name by remember { mutableStateOf("") }
    var selectedBizId by remember { mutableStateOf<String?>(null) }
    var trigger by remember { mutableStateOf(AutomationTrigger.MANUAL_DISPATCH) }
    var condition by remember { mutableStateOf("") }
    var action by remember { mutableStateOf(AutomationAction.GENERATE_BRIEFING) }
    var requireApproval by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.card,
        title = { Text(stringResource(R.string.auto_create), color = palette.textPrimary) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.auto_name_hint)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp)
                )
                Text(stringResource(R.string.common_scope), style = MaterialTheme.typography.labelMedium, color = palette.gold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item {
                        FilterChip(
                            selected = selectedBizId == null,
                            onClick = { selectedBizId = null },
                            label = { Text(stringResource(R.string.common_all_personal)) }
                        )
                    }
                    items(businesses, key = { it.id }) { biz ->
                        FilterChip(selected = selectedBizId == biz.id, onClick = { selectedBizId = biz.id }, label = { Text(biz.name) })
                    }
                }
                Text(stringResource(R.string.auto_trigger_label), style = MaterialTheme.typography.labelMedium, color = palette.gold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(AutomationTrigger.entries) { t ->
                        FilterChip(selected = trigger == t, onClick = { trigger = t }, label = { Text(if (isArabic) t.labelAr else t.labelEn) })
                    }
                }
                OutlinedTextField(
                    value = condition,
                    onValueChange = { condition = it },
                    label = { Text(stringResource(R.string.auto_condition_hint)) },
                    shape = RoundedCornerShape(12.dp)
                )
                Text(stringResource(R.string.auto_action_label), style = MaterialTheme.typography.labelMedium, color = palette.gold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(AutomationAction.entries) { a ->
                        FilterChip(selected = action == a, onClick = { action = a }, label = { Text(if (isArabic) a.labelAr else a.labelEn) })
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = requireApproval, onCheckedChange = { requireApproval = it })
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.auto_require_approval), style = MaterialTheme.typography.bodySmall, color = palette.textPrimary)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { if (name.isNotBlank()) onConfirm(selectedBizId, name, trigger, condition, action, requireApproval) },
                colors = ButtonDefaults.buttonColors(containerColor = BrandGold, contentColor = BrandGoldInk)
            ) {
                Text(stringResource(R.string.common_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        }
    )
}
