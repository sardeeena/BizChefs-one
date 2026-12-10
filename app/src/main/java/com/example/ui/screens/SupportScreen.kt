package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.ui.components.LuxuryCard
import com.example.ui.components.StatusPill
import com.example.ui.theme.bizChefs
import com.example.ui.viewmodel.DashboardUiState

@Composable
fun SupportScreen(
    state: DashboardUiState,
    onOpenAssistant: () -> Unit,
    onOpenSettings: () -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)
    val palette = MaterialTheme.bizChefs
    val context = LocalContext.current
    val micGranted = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.RECORD_AUDIO
    ) == PackageManager.PERMISSION_GRANTED

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, modifier = Modifier.minimumInteractiveComponentSize()) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.common_back), tint = palette.gold)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.support_title),
                        style = MaterialTheme.typography.headlineSmall,
                        color = palette.textPrimary
                    )
                    Text(
                        text = stringResource(R.string.support_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                }
            }
        }

        item {
            LuxuryCard(highlighted = true) {
                Text(stringResource(R.string.more_architecture), style = MaterialTheme.typography.titleMedium, color = palette.gold)
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.support_architecture_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary
                )
            }
        }

        item {
            LuxuryCard {
                Text(stringResource(R.string.support_diagnostics), style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                Spacer(Modifier.height(8.dp))
                DiagnosticRow(
                    label = stringResource(R.string.support_vault_kdf_label),
                    status = state.session.authAlgorithm.ifBlank { "PBKDF2-HMAC-SHA256-v2" },
                    color = palette.emerald,
                    bg = palette.emeraldContainer
                )
                Spacer(Modifier.height(6.dp))
                DiagnosticRow(
                    label = stringResource(R.string.settings_mic_label),
                    status = if (micGranted) stringResource(R.string.settings_mic_granted) else stringResource(R.string.settings_mic_prompt),
                    color = if (micGranted) palette.emerald else palette.amber,
                    bg = if (micGranted) palette.emeraldContainer else palette.amberContainer
                )
                Spacer(Modifier.height(6.dp))
                val isCloudConnected = state.supabaseSession.isAuthenticated ||
                    state.syncConfig.isConfigured ||
                    state.edgeAiConfig.isConfigured
                DiagnosticRow(
                    label = stringResource(R.string.settings_cloud_label),
                    status = stringResource(
                        if (isCloudConnected) R.string.settings_cloud_connected else R.string.settings_cloud_local
                    ),
                    color = if (isCloudConnected) palette.emerald else palette.cobalt,
                    bg = if (isCloudConnected) palette.emeraldContainer else palette.cobaltContainer
                )
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onOpenAssistant,
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                ) {
                    Icon(Icons.Outlined.AutoAwesome, contentDescription = null, tint = palette.gold, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.nav_assistant), color = palette.gold)
                }
                OutlinedButton(
                    onClick = onOpenSettings,
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                ) {
                    Icon(Icons.Outlined.Settings, contentDescription = null, tint = palette.textPrimary, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.nav_settings), color = palette.textPrimary)
                }
            }
        }
    }
}

@Composable
private fun DiagnosticRow(
    label: String,
    status: String,
    color: androidx.compose.ui.graphics.Color,
    bg: androidx.compose.ui.graphics.Color
) {
    val palette = MaterialTheme.bizChefs
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = palette.textSecondary, modifier = Modifier.weight(1f))
        StatusPill(label = status, color = color, containerColor = bg)
    }
}
