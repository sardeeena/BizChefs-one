package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.domain.model.AppLanguage
import com.example.ui.components.*
import com.example.ui.theme.*
import com.example.ui.viewmodel.DashboardUiState

@Composable
fun MoreScreen(
    state: DashboardUiState,
    onOpenAgents: () -> Unit,
    onSetLanguage: (AppLanguage) -> Unit,
    onSetInactivityTimeout: (Long) -> Unit,
    onSetLockOnBackground: (Boolean) -> Unit,
    onLockSession: () -> Unit
) {
    val context = LocalContext.current
    val micGranted = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.RECORD_AUDIO
    ) == PackageManager.PERMISSION_GRANTED
    var showAuditTrail by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(
                text = stringResource(R.string.more_title),
                style = MaterialTheme.typography.headlineSmall,
                color = SoftIvory
            )
        }

        // Owner Profile & Session
        item {
            LuxuryCard(highlighted = true) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.more_profile), style = MaterialTheme.typography.labelSmall, color = ChampagneGold)
                        Spacer(Modifier.height(4.dp))
                        Text(state.session.ownerName, style = MaterialTheme.typography.titleLarge, color = SoftIvory)
                        if (state.session.ownerEmail.isNotBlank()) {
                            Text(state.session.ownerEmail, style = MaterialTheme.typography.bodySmall, color = SilverText)
                        }
                    }
                    StatusPill(label = state.session.role.titleEn, color = ChampagneGold, containerColor = GoldContainerDark)
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "Local Vault KDF: ${state.session.authAlgorithm.ifBlank { "PBKDF2-HMAC-SHA256-v2" }}",
                    style = MaterialTheme.typography.labelSmall,
                    color = EmeraldSuccess
                )
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    onClick = onLockSession,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("more_lock_session_btn")
                        .minimumInteractiveComponentSize()
                ) {
                    Icon(Icons.Outlined.Lock, contentDescription = null, tint = CrimsonError)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.auth_sign_out), color = CrimsonError)
                }
            }
        }

        // Session Security & Auto-Lock Controls
        item {
            LuxuryCard {
                Text("Session Lock Policy", style = MaterialTheme.typography.titleMedium, color = SoftIvory)
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Lock on App Background", style = MaterialTheme.typography.bodyMedium, color = SilverText)
                        Text("Automatically locks vault when leaving BizChefs One", style = MaterialTheme.typography.labelSmall, color = MutedSlate)
                    }
                    Switch(
                        checked = state.session.lockOnBackground,
                        onCheckedChange = onSetLockOnBackground
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text("Inactivity Auto-Lock", style = MaterialTheme.typography.bodySmall, color = SilverText)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(60_000L to "1m", 5 * 60_000L to "5m", 15 * 60_000L to "15m").forEach { (ms, label) ->
                        FilterChip(
                            selected = state.session.inactivityTimeoutMs == ms,
                            onClick = { onSetInactivityTimeout(ms) },
                            label = { Text(label) }
                        )
                    }
                }
            }
        }

        // Language & RTL Switcher
        item {
            LuxuryCard {
                Text(stringResource(R.string.more_language), style = MaterialTheme.typography.titleMedium, color = SoftIvory)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AppLanguage.entries.forEach { lang ->
                        FilterChip(
                            selected = state.session.language == lang,
                            onClick = { onSetLanguage(lang) },
                            label = { Text(lang.displayLabel) },
                            modifier = Modifier.testTag("lang_chip_${lang.code}")
                        )
                    }
                }
            }
        }

        // AI Employee Directory
        item {
            LuxuryCard(onClick = onOpenAgents) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Outlined.SmartToy, contentDescription = null, tint = ChampagneGold)
                        Column {
                            Text(stringResource(R.string.more_agents_hub), style = MaterialTheme.typography.titleMedium, color = SoftIvory)
                            Text("${state.agents.size} configured agents", style = MaterialTheme.typography.bodySmall, color = SilverText)
                        }
                    }
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = ChampagneGold)
                }
            }
        }

        // Android Permissions & Capabilities
        item {
            LuxuryCard {
                Text(stringResource(R.string.more_permissions), style = MaterialTheme.typography.titleMedium, color = SoftIvory)
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Microphone (Voice Input)", style = MaterialTheme.typography.bodyMedium, color = SilverText)
                    StatusPill(
                        label = if (micGranted) "GRANTED" else "PROMPT ON USE",
                        color = if (micGranted) EmeraldSuccess else AmberWarning,
                        containerColor = if (micGranted) EmeraldContainer else AmberContainer
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Cloud Sync & Gemini AI Logic", style = MaterialTheme.typography.bodyMedium, color = SilverText)
                    StatusPill(label = "LOCAL MODE", color = CobaltInfo, containerColor = CobaltContainer)
                }
            }
        }

        // Architecture & Integrations Overview
        item {
            LuxuryCard {
                Text(stringResource(R.string.more_architecture), style = MaterialTheme.typography.titleMedium, color = SoftIvory)
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "• Persistence: Room SQLite v2 (FKs + RESTRICT ledger/audit history) + AndroidKeyStore AES-GCM sealed Vault (PBKDF2-HMAC-SHA256)\n" +
                        "• AI Layer: Decoupled AiRepository (Placeholder engine active; ready for Firebase AI Logic Gemini tool calling)\n" +
                        "• Isolation: Strict per-business scoping for tasks, ledgers, team members, and AI employees\n" +
                        "• Voice & Scope: Android SpeechRecognizer & TextToSpeech (EN / AR). Local PIN secures device access only, not server identity.",
                    style = MaterialTheme.typography.bodySmall,
                    color = SilverText
                )
            }
        }

        // Security Audit Trail Toggle
        item {
            LuxuryCard(onClick = { showAuditTrail = !showAuditTrail }) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Outlined.Security, contentDescription = null, tint = ChampagneGold)
                        Text(
                            text = "${stringResource(R.string.more_audit_log)} (${state.auditEvents.size})",
                            style = MaterialTheme.typography.titleMedium,
                            color = SoftIvory
                        )
                    }
                    Icon(
                        imageVector = if (showAuditTrail) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        contentDescription = null,
                        tint = ChampagneGold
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
                        Text(ev.action, style = MaterialTheme.typography.labelLarge, color = ChampagneGold)
                        StatusPill(
                            label = ev.outcome,
                            color = if (ev.outcome == "DENIED") CrimsonError else EmeraldSuccess,
                            containerColor = if (ev.outcome == "DENIED") CrimsonContainer else EmeraldContainer
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(ev.details, style = MaterialTheme.typography.bodySmall, color = SoftIvory)
                    Text("${ev.actorRole.name} • ${formatTimestamp(ev.timestamp)}", style = MaterialTheme.typography.labelSmall, color = MutedSlate)
                }
            }
        }
    }
}
