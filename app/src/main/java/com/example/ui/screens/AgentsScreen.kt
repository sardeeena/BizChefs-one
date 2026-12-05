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
fun AgentsScreen(
    state: DashboardUiState,
    onCreateAgent: (String?, String, AgentRole, String, Set<AgentPermission>, Boolean) -> Unit,
    onToggleStatus: (String) -> Unit,
    onBack: (() -> Unit)? = null
) {
    if (onBack != null) {
        BackHandler(onBack = onBack)
    }
    val palette = MaterialTheme.bizChefs
    var showCreateDialog by remember { mutableStateOf(false) }
    val isArabic = state.session.language == AppLanguage.ARABIC

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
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
                        text = stringResource(R.string.agent_title),
                        style = MaterialTheme.typography.headlineSmall,
                        color = palette.textPrimary
                    )
                }
                Button(
                    onClick = { showCreateDialog = true },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = BrandGold,
                        contentColor = BrandGoldInk
                    ),
                    modifier = Modifier
                        .testTag("agent_create_btn")
                        .minimumInteractiveComponentSize()
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.agent_create))
                }
            }
        }

        if (state.agents.isEmpty()) {
            item {
                EmptyStateCard(
                    icon = Icons.Outlined.SmartToy,
                    message = stringResource(R.string.agent_empty),
                    ctaLabel = stringResource(R.string.agent_create),
                    onCtaClick = { showCreateDialog = true }
                )
            }
        } else {
            items(state.agents, key = { it.id }) { agent ->
                val bizName = state.businesses.firstOrNull { it.id == agent.businessId }?.name
                    ?: stringResource(R.string.assistant_scope_personal)
                val active = agent.status == AgentStatus.ACTIVE
                LuxuryCard(highlighted = agent.isPersonalOperator) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(agent.name, style = MaterialTheme.typography.titleLarge, color = palette.textPrimary)
                            Text(
                                text = "${if (isArabic) agent.role.labelAr else agent.role.labelEn} • $bizName",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.gold
                            )
                        }
                        StatusPill(
                            label = if (active) stringResource(R.string.agent_status_active) else stringResource(R.string.agent_status_suspended),
                            color = if (active) palette.emerald else palette.crimson,
                            containerColor = if (active) palette.emeraldContainer else palette.crimsonContainer
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = agent.responsibilities,
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textSecondary
                    )
                    Spacer(Modifier.height(8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(agent.permissions.toList()) { perm ->
                            StatusPill(
                                label = if (isArabic) perm.labelAr else perm.labelEn,
                                color = palette.textSecondary,
                                containerColor = palette.elevated
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = if (agent.requireOwnerApproval) stringResource(R.string.agent_gate_on) else stringResource(R.string.agent_gate_direct),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (agent.requireOwnerApproval) palette.amber else palette.emerald
                            )
                            Text(
                                text = agent.lastActiveAt?.let { stringResource(R.string.agent_last_active, formatTimestamp(it)) }
                                    ?: stringResource(R.string.agent_never_dispatched),
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textMuted
                            )
                        }
                        if (!agent.isPersonalOperator || state.agents.count { it.isPersonalOperator } > 1) {
                            OutlinedButton(
                                onClick = { onToggleStatus(agent.id) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Text(
                                    text = if (active) stringResource(R.string.agent_suspend) else stringResource(R.string.agent_activate),
                                    color = if (active) palette.crimson else palette.emerald
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        CreateAgentDialog(
            businesses = state.businesses,
            isArabic = isArabic,
            onDismiss = { showCreateDialog = false },
            onConfirm = { bizId, name, role, resp, perms, reqApproval ->
                onCreateAgent(bizId, name, role, resp, perms, reqApproval)
                showCreateDialog = false
            }
        )
    }
}

@Composable
private fun CreateAgentDialog(
    businesses: List<Business>,
    isArabic: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String?, String, AgentRole, String, Set<AgentPermission>, Boolean) -> Unit
) {
    val palette = MaterialTheme.bizChefs
    var name by remember { mutableStateOf("") }
    var role by remember { mutableStateOf(AgentRole.CUSTOMER_SUPPORT) }
    var selectedBizId by remember { mutableStateOf(businesses.firstOrNull()?.id) }
    var responsibilities by remember { mutableStateOf(AgentRole.CUSTOMER_SUPPORT.defaultResponsibilities) }
    var requireApproval by remember { mutableStateOf(true) }
    var selectedPerms by remember {
        mutableStateOf(setOf(AgentPermission.READ_TASKS, AgentPermission.CREATE_TASKS, AgentPermission.DRAFT_COMMS))
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.card,
        title = { Text(stringResource(R.string.agent_create), color = palette.textPrimary) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.agent_name_hint)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp)
                )
                Text(stringResource(R.string.agent_role_label), style = MaterialTheme.typography.labelMedium, color = palette.gold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(AgentRole.entries) { r ->
                        FilterChip(
                            selected = role == r,
                            onClick = {
                                role = r
                                responsibilities = r.defaultResponsibilities
                            },
                            label = { Text(if (isArabic) r.labelAr else r.labelEn) }
                        )
                    }
                }
                Text(stringResource(R.string.agent_business_label), style = MaterialTheme.typography.labelMedium, color = palette.gold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item {
                        FilterChip(
                            selected = selectedBizId == null,
                            onClick = { selectedBizId = null },
                            label = { Text(stringResource(R.string.agent_personal_operator)) }
                        )
                    }
                    items(businesses, key = { it.id }) { biz ->
                        FilterChip(
                            selected = selectedBizId == biz.id,
                            onClick = { selectedBizId = biz.id },
                            label = { Text(biz.name) }
                        )
                    }
                }
                OutlinedTextField(
                    value = responsibilities,
                    onValueChange = { responsibilities = it },
                    label = { Text(stringResource(R.string.agent_resp_hint)) },
                    shape = RoundedCornerShape(12.dp)
                )
                Text(stringResource(R.string.agent_permissions_label), style = MaterialTheme.typography.labelMedium, color = palette.gold)
                AgentPermission.entries.forEach { perm ->
                    val blockedForBusiness = selectedBizId != null && perm == AgentPermission.CROSS_BUSINESS_READ
                    if (!blockedForBusiness) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = perm in selectedPerms,
                                onCheckedChange = { checked ->
                                    selectedPerms = if (checked) selectedPerms + perm else selectedPerms - perm
                                }
                            )
                            Text(
                                if (isArabic) perm.labelAr else perm.labelEn,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textPrimary
                            )
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = requireApproval, onCheckedChange = { requireApproval = it })
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(R.string.agent_approval_toggle),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textPrimary
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (name.isNotBlank()) {
                        onConfirm(selectedBizId, name, role, responsibilities, selectedPerms, requireApproval)
                    }
                },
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
