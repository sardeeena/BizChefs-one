package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.components.LuxuryCard
import com.example.ui.components.StatusPill
import com.example.ui.components.formatTimestamp
import com.example.ui.theme.bizChefs
import com.example.ui.viewmodel.DashboardUiState

@Composable
fun MoreScreen(
    state: DashboardUiState,
    onOpenAssistant: () -> Unit,
    onOpenBusinesses: () -> Unit,
    onOpenAgents: () -> Unit,
    onOpenComms: () -> Unit,
    onOpenAutomation: () -> Unit,
    onOpenBackup: () -> Unit = {},
    onOpenSupport: () -> Unit,
    onLockSession: () -> Unit
) {
    val palette = MaterialTheme.bizChefs
    var showAuditTrail by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Text(
                text = stringResource(R.string.more_hub_title),
                style = MaterialTheme.typography.headlineSmall,
                color = palette.textPrimary
            )
            Text(
                text = stringResource(R.string.more_hub_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary
            )
        }

        item {
            MoreModuleCard(
                title = stringResource(R.string.assistant_title),
                subtitle = stringResource(R.string.home_ai_shortcut_desc),
                icon = Icons.Outlined.AutoAwesome,
                iconTint = palette.gold,
                iconBg = palette.goldContainer,
                onClick = onOpenAssistant,
                testTag = "more_open_assistant"
            )
        }

        item {
            MoreModuleCard(
                title = stringResource(R.string.biz_title),
                subtitle = "${state.businesses.size} • ${stringResource(R.string.biz_isolation_badge)}",
                icon = Icons.Outlined.BusinessCenter,
                iconTint = palette.cobalt,
                iconBg = palette.cobaltContainer,
                onClick = onOpenBusinesses,
                testTag = "more_open_businesses"
            )
        }

        item {
            MoreModuleCard(
                title = stringResource(R.string.more_agents_hub),
                subtitle = stringResource(R.string.more_agents_subtitle, state.agents.size),
                icon = Icons.Outlined.SmartToy,
                iconTint = palette.violet,
                iconBg = palette.violetContainer,
                onClick = onOpenAgents,
                testTag = "more_open_agents"
            )
        }

        item {
            MoreModuleCard(
                title = stringResource(R.string.comms_title),
                subtitle = stringResource(R.string.more_comms_subtitle, state.communications.size),
                icon = Icons.Outlined.Forum,
                iconTint = palette.emerald,
                iconBg = palette.emeraldContainer,
                onClick = onOpenComms,
                testTag = "more_open_comms"
            )
        }

        item {
            MoreModuleCard(
                title = stringResource(R.string.auto_title),
                subtitle = stringResource(R.string.more_auto_subtitle, state.automationRules.size, state.automationLogs.size),
                icon = Icons.Outlined.Bolt,
                iconTint = palette.amber,
                iconBg = palette.amberContainer,
                onClick = onOpenAutomation,
                testTag = "more_open_automation"
            )
        }

        item {
            MoreModuleCard(
                title = stringResource(R.string.backup_title),
                subtitle = stringResource(R.string.backup_subtitle),
                icon = Icons.Outlined.EnhancedEncryption,
                iconTint = palette.gold,
                iconBg = palette.goldContainer,
                onClick = onOpenBackup,
                testTag = "more_open_backup"
            )
        }

        item {
            MoreModuleCard(
                title = stringResource(R.string.quick_support),
                subtitle = stringResource(R.string.more_architecture),
                icon = Icons.Outlined.HeadsetMic,
                iconTint = palette.cobalt,
                iconBg = palette.cobaltContainer,
                onClick = onOpenSupport,
                testTag = "more_open_support"
            )
        }

        // Security Audit Trail Expandable Card
        item {
            LuxuryCard(onClick = { showAuditTrail = !showAuditTrail }) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(palette.goldContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Outlined.Security, contentDescription = null, tint = palette.gold, modifier = Modifier.size(20.dp))
                        }
                        Text(
                            text = "${stringResource(R.string.more_audit_log)} (${state.auditEvents.size})",
                            style = MaterialTheme.typography.titleMedium,
                            color = palette.textPrimary
                        )
                    }
                    Icon(
                        imageVector = if (showAuditTrail) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        contentDescription = null,
                        tint = palette.gold
                    )
                }
            }
        }

        if (showAuditTrail) {
            items(state.auditEvents.take(25), key = { it.id }) { ev ->
                LuxuryCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(ev.action, style = MaterialTheme.typography.labelLarge, color = palette.gold)
                        StatusPill(
                            label = ev.outcome,
                            color = if (ev.outcome == "DENIED") palette.crimson else palette.emerald,
                            containerColor = if (ev.outcome == "DENIED") palette.crimsonContainer else palette.emeraldContainer
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(ev.details, style = MaterialTheme.typography.bodySmall, color = palette.textPrimary)
                    Text("${ev.actorRole.name} • ${formatTimestamp(ev.timestamp)}", style = MaterialTheme.typography.labelSmall, color = palette.textMuted)
                }
            }
        }

        item {
            Spacer(Modifier.height(4.dp))
            OutlinedButton(
                onClick = onLockSession,
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
            ) {
                Icon(Icons.Outlined.Lock, contentDescription = null, tint = palette.crimson)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.auth_sign_out), color = palette.crimson)
            }
        }
    }
}

@Composable
private fun MoreModuleCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    iconTint: Color,
    iconBg: Color,
    onClick: () -> Unit,
    testTag: String
) {
    val palette = MaterialTheme.bizChefs
    LuxuryCard(
        onClick = onClick,
        modifier = Modifier.testTag(testTag)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(iconBg),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(20.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                }
            }
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                tint = palette.gold
            )
        }
    }
}
