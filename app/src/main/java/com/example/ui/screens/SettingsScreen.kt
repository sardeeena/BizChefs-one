package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.domain.model.AppLanguage
import com.example.domain.model.ThemeMode
import com.example.ui.components.LuxuryCard
import com.example.ui.components.StatusPill
import com.example.ui.theme.BrandGold
import com.example.ui.theme.BrandGoldInk
import com.example.ui.theme.bizChefs
import com.example.ui.viewmodel.DashboardUiState

@Composable
fun SettingsScreen(
    state: DashboardUiState,
    onSetThemeMode: (ThemeMode) -> Unit,
    onSetLanguage: (AppLanguage) -> Unit,
    onSetInactivityTimeout: (Long) -> Unit,
    onSetLockOnBackground: (Boolean) -> Unit,
    onLockSession: () -> Unit,
    onOpenBackup: () -> Unit = {},
    onSaveEdgeAiConfig: (String, String, String) -> Unit = { _, _, _ -> },
    onSaveSyncConfig: (String, String, String, Boolean) -> Unit = { _, _, _, _ -> },
    onFlushSyncOutbox: () -> Unit = {},
    onSignInSupabase: (String, String, String, String) -> Unit = { _, _, _, _ -> },
    onSignUpSupabase: (String, String, String, String) -> Unit = { _, _, _, _ -> },
    onRefreshSupabaseSession: () -> Unit = {},
    onSignOutSupabase: () -> Unit = {}
) {
    val palette = MaterialTheme.bizChefs
    val context = LocalContext.current
    val micGranted = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.RECORD_AUDIO
    ) == PackageManager.PERMISSION_GRANTED

    var showSyncDialog by remember { mutableStateOf(false) }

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

        // Encrypted Backup & Recovery Card
        item {
            LuxuryCard(onClick = onOpenBackup, modifier = Modifier.testTag("settings_open_backup_card")) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.backup_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = palette.textPrimary
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.backup_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary
                        )
                    }
                    Icon(Icons.Outlined.EnhancedEncryption, contentDescription = null, tint = palette.gold)
                }
            }
        }

        // Supabase Auth Account Card (Automatic JWT Refresh)
        item {
            val supa = state.supabaseSession
            var supaUrl by remember(supa.supabaseUrl) {
                mutableStateOf(supa.supabaseUrl.ifBlank { state.syncConfig.supabaseUrl })
            }
            var supaAnon by remember(supa.supabaseAnonKey) {
                mutableStateOf(supa.supabaseAnonKey.ifBlank { state.syncConfig.supabaseAnonKey })
            }
            var supaEmail by remember(supa.email) { mutableStateOf(supa.email) }
            var supaPass by remember { mutableStateOf("") }

            LuxuryCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.supa_auth_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.textPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    StatusPill(
                        label = if (supa.isAuthenticated) stringResource(R.string.supa_auth_signed_in) else stringResource(R.string.supa_auth_signed_out),
                        color = if (supa.isAuthenticated) palette.emerald else palette.cobalt,
                        containerColor = if (supa.isAuthenticated) palette.emeraldContainer else palette.cobaltContainer
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.supa_auth_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary
                )
                if (supa.reauthRequired) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.supa_auth_reauth_warn),
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.crimson
                    )
                }
                Spacer(Modifier.height(10.dp))
                if (supa.isAuthenticated) {
                    Text(
                        text = "${supa.email} • uid: ${supa.userId.take(12)}…",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.gold
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = supa.lastStatusNote,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = onRefreshSupabaseSession,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("settings_supa_refresh_btn")
                        ) {
                            Text(stringResource(R.string.supa_auth_refresh_cta), color = palette.gold)
                        }
                        OutlinedButton(
                            onClick = onSignOutSupabase,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("settings_supa_signout_btn")
                        ) {
                            Text(stringResource(R.string.supa_auth_signout_cta), color = palette.crimson)
                        }
                    }
                } else {
                    OutlinedTextField(
                        value = supaUrl,
                        onValueChange = { supaUrl = it },
                        label = { Text(stringResource(R.string.sync_url_hint)) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_supa_url_input")
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = supaAnon,
                        onValueChange = { supaAnon = it },
                        label = { Text(stringResource(R.string.sync_anon_hint)) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_supa_anon_input")
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = supaEmail,
                        onValueChange = { supaEmail = it },
                        label = { Text(stringResource(R.string.supa_auth_email_hint)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_supa_email_input")
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = supaPass,
                        onValueChange = { supaPass = it },
                        label = { Text(stringResource(R.string.supa_auth_password_hint)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_supa_pass_input")
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { onSignInSupabase(supaUrl, supaAnon, supaEmail, supaPass) },
                            colors = ButtonDefaults.buttonColors(containerColor = BrandGold, contentColor = BrandGoldInk),
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("settings_supa_signin_btn")
                        ) {
                            Text(stringResource(R.string.supa_auth_signin_cta))
                        }
                        OutlinedButton(
                            onClick = { onSignUpSupabase(supaUrl, supaAnon, supaEmail, supaPass) },
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("settings_supa_signup_btn")
                        ) {
                            Text(stringResource(R.string.supa_auth_signup_cta), color = palette.gold)
                        }
                    }
                }
            }
        }

        // Free-Tier Edge AI Backend Card
        item {
            var edgeUrl by remember(state.edgeAiConfig.edgeFunctionUrl) {
                mutableStateOf(state.edgeAiConfig.edgeFunctionUrl)
            }
            var edgeJwt by remember(state.edgeAiConfig.bearerJwt) {
                mutableStateOf(state.edgeAiConfig.bearerJwt)
            }
            var edgeCap by remember(state.edgeAiConfig.dailyFreeCap) {
                mutableStateOf(state.edgeAiConfig.dailyFreeCap.toString())
            }

            LuxuryCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.edge_ai_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.textPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    StatusPill(
                        label = stringResource(
                            R.string.edge_ai_quota_pill,
                            state.edgeAiConfig.requestsUsedToday,
                            state.edgeAiConfig.dailyFreeCap
                        ),
                        color = if (state.edgeAiConfig.isConfigured) palette.emerald else palette.cobalt,
                        containerColor = if (state.edgeAiConfig.isConfigured) palette.emeraldContainer else palette.cobaltContainer
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.edge_ai_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.edge_ai_privacy_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.gold
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = edgeUrl,
                    onValueChange = { edgeUrl = it },
                    label = { Text(stringResource(R.string.edge_ai_url_hint)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_edge_ai_url_input")
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = edgeJwt,
                    onValueChange = { edgeJwt = it },
                    label = { Text(stringResource(R.string.edge_ai_jwt_hint)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = edgeCap,
                    onValueChange = { if (it.length <= 3 && it.all(Char::isDigit)) edgeCap = it },
                    label = { Text(stringResource(R.string.edge_ai_cap_hint)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = { onSaveEdgeAiConfig(edgeUrl, edgeJwt, edgeCap) },
                    colors = ButtonDefaults.buttonColors(containerColor = BrandGold, contentColor = BrandGoldInk),
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("settings_save_edge_ai_btn")
                ) {
                    Text(stringResource(R.string.edge_ai_save_cta))
                }
            }
        }

        // Offline-First Cloud Sync Outbox Card
        item {
            LuxuryCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.sync_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.textPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    val syncReady = state.syncConfig.isConfigured || state.supabaseSession.isAuthenticated
                    StatusPill(
                        label = if (syncReady) "SUPABASE READY" else stringResource(R.string.sync_status_local),
                        color = if (syncReady) palette.emerald else palette.cobalt,
                        containerColor = if (syncReady) palette.emeraldContainer else palette.cobaltContainer
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.sync_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.sync_pending_count, state.pendingSyncCount) +
                        " • " + state.syncConfig.lastSyncNote,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.gold
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { showSyncDialog = true },
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                    ) {
                        Text(stringResource(R.string.sync_configure_cta), color = palette.gold)
                    }
                    Button(
                        onClick = onFlushSyncOutbox,
                        colors = ButtonDefaults.buttonColors(containerColor = palette.elevated, contentColor = palette.textPrimary),
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("settings_sync_flush_btn")
                    ) {
                        Text(stringResource(R.string.sync_flush_cta))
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
                    val hybridReady = state.edgeAiConfig.isConfigured || state.syncConfig.isConfigured || state.supabaseSession.isAuthenticated
                    StatusPill(
                        label = if (hybridReady) "HYBRID CLOUD" else stringResource(R.string.settings_cloud_local),
                        color = palette.cobalt,
                        containerColor = palette.cobaltContainer
                    )
                }
            }
        }
    }

    if (showSyncDialog) {
        var url by remember { mutableStateOf(state.syncConfig.supabaseUrl) }
        var anon by remember { mutableStateOf(state.syncConfig.supabaseAnonKey) }
        var jwt by remember { mutableStateOf(state.syncConfig.userAccessToken) }
        var enabled by remember { mutableStateOf(state.syncConfig.enabled) }

        AlertDialog(
            onDismissRequest = { showSyncDialog = false },
            containerColor = palette.card,
            title = { Text(stringResource(R.string.sync_title), color = palette.textPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it },
                        label = { Text(stringResource(R.string.sync_url_hint)) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp)
                    )
                    OutlinedTextField(
                        value = anon,
                        onValueChange = { anon = it },
                        label = { Text(stringResource(R.string.sync_anon_hint)) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp)
                    )
                    OutlinedTextField(
                        value = jwt,
                        onValueChange = { jwt = it },
                        label = { Text(stringResource(R.string.edge_ai_jwt_hint)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        shape = RoundedCornerShape(12.dp)
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(checked = enabled, onCheckedChange = { enabled = it })
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.sync_enable_toggle), style = MaterialTheme.typography.bodySmall, color = palette.textPrimary)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onSaveSyncConfig(url, anon, jwt, enabled)
                        showSyncDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = BrandGold, contentColor = BrandGoldInk)
                ) {
                    Text(stringResource(R.string.common_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { showSyncDialog = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }
}
