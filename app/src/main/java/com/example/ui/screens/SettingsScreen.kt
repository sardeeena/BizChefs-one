package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.domain.model.AppLanguage
import com.example.domain.model.ThemeMode
import com.example.ui.components.LuxuryCard
import com.example.ui.components.StatusPill
import com.example.ui.theme.bizChefs
import com.example.ui.viewmodel.DashboardUiState

@Composable
fun SettingsScreen(
    state: DashboardUiState,
    onSetThemeMode: (ThemeMode) -> Unit,
    onSetLanguage: (AppLanguage) -> Unit,
    onSetInactivityTimeout: (Long) -> Unit,
    onSetLockOnBackground: (Boolean) -> Unit,
    onLockSession: () -> Unit
) {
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
            Text(
                text = stringResource(R.string.nav_settings),
                style = MaterialTheme.typography.headlineSmall,
                color = palette.textPrimary
            )
            Text(
                text = stringResource(R.string.settings_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary
            )
        }

        // Theme Selector (System Default / Light / Dark)
        item {
            LuxuryCard(highlighted = true) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = if (palette.isDark) Icons.Outlined.DarkMode else Icons.Outlined.LightMode,
                        contentDescription = null,
                        tint = palette.gold
                    )
                    Column {
                        Text(
                            text = stringResource(R.string.settings_theme_label),
                            style = MaterialTheme.typography.titleMedium,
                            color = palette.textPrimary
                        )
                        Text(
                            text = stringResource(R.string.settings_theme_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ThemeMode.entries.forEach { mode ->
                        val selected = state.session.themeMode == mode
                        val label = when (mode) {
                            ThemeMode.SYSTEM -> stringResource(R.string.theme_system)
                            ThemeMode.LIGHT -> stringResource(R.string.theme_light)
                            ThemeMode.DARK -> stringResource(R.string.theme_dark)
                        }
                        val icon = when (mode) {
                            ThemeMode.SYSTEM -> Icons.Outlined.SettingsBrightness
                            ThemeMode.LIGHT -> Icons.Outlined.LightMode
                            ThemeMode.DARK -> Icons.Outlined.DarkMode
                        }
                        FilterChip(
                            selected = selected,
                            onClick = { onSetThemeMode(mode) },
                            leadingIcon = {
                                Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            label = { Text(label, maxLines = 1) },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = palette.elevated,
                                labelColor = palette.textSecondary,
                                selectedContainerColor = palette.goldContainer,
                                selectedLabelColor = palette.gold,
                                selectedLeadingIconColor = palette.gold
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("theme_chip_${mode.code}")
                        )
                    }
                }
            }
        }

        // Language & RTL Switcher
        item {
            LuxuryCard {
                Text(
                    text = stringResource(R.string.more_language),
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.textPrimary
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AppLanguage.entries.forEach { lang ->
                        FilterChip(
                            selected = state.session.language == lang,
                            onClick = { onSetLanguage(lang) },
                            label = { Text(lang.displayLabel) },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = palette.elevated,
                                labelColor = palette.textSecondary,
                                selectedContainerColor = palette.goldContainer,
                                selectedLabelColor = palette.gold
                            ),
                            modifier = Modifier.testTag("lang_chip_${lang.code}")
                        )
                    }
                }
            }
        }

        // Owner Profile & Session
        item {
            LuxuryCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.more_profile), style = MaterialTheme.typography.labelSmall, color = palette.gold)
                        Spacer(Modifier.height(4.dp))
                        Text(state.session.ownerName, style = MaterialTheme.typography.titleLarge, color = palette.textPrimary)
                        if (state.session.ownerEmail.isNotBlank()) {
                            Text(state.session.ownerEmail, style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                        }
                    }
                    val isArabic = state.session.language == AppLanguage.ARABIC
                    StatusPill(
                        label = if (isArabic) state.session.role.titleAr else state.session.role.titleEn,
                        color = palette.gold,
                        containerColor = palette.goldContainer
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(
                        R.string.settings_vault_kdf,
                        state.session.authAlgorithm.ifBlank { "PBKDF2-HMAC-SHA256-v2" }
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.emerald
                )
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    onClick = onLockSession,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("more_lock_session_btn")
                        .minimumInteractiveComponentSize()
                ) {
                    Icon(Icons.Outlined.Lock, contentDescription = null, tint = palette.crimson)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.auth_sign_out), color = palette.crimson)
                }
            }
        }

        // Session Security & Auto-Lock Controls
        item {
            LuxuryCard {
                Text(stringResource(R.string.settings_security_policy), style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.settings_lock_background), style = MaterialTheme.typography.bodyMedium, color = palette.textPrimary)
                        Text(stringResource(R.string.settings_lock_background_desc), style = MaterialTheme.typography.labelSmall, color = palette.textSecondary)
                    }
                    Switch(
                        checked = state.session.lockOnBackground,
                        onCheckedChange = onSetLockOnBackground
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(stringResource(R.string.settings_inactivity_lock), style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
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

        // Android Permissions & Capabilities
        item {
            LuxuryCard {
                Text(stringResource(R.string.more_permissions), style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.settings_mic_label), style = MaterialTheme.typography.bodyMedium, color = palette.textSecondary)
                    StatusPill(
                        label = if (micGranted) stringResource(R.string.settings_mic_granted) else stringResource(R.string.settings_mic_prompt),
                        color = if (micGranted) palette.emerald else palette.amber,
                        containerColor = if (micGranted) palette.emeraldContainer else palette.amberContainer
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.settings_cloud_label), style = MaterialTheme.typography.bodyMedium, color = palette.textSecondary)
                    StatusPill(label = stringResource(R.string.settings_cloud_local), color = palette.cobalt, containerColor = palette.cobaltContainer)
                }
            }
        }
    }
}
