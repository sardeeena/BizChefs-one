package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.backup.RestorePreview
import com.example.data.backup.RestoreResult
import com.example.domain.model.AppLanguage
import com.example.domain.model.OwnerSession
import com.example.domain.model.ThemeMode
import com.example.ui.components.BizChefsChefHatLogo
import com.example.ui.components.FirebaseNoticeBanner
import com.example.ui.components.LuxuryCard
import com.example.ui.components.StatusPill
import com.example.ui.theme.BrandGold
import com.example.ui.theme.BrandGoldInk
import com.example.ui.theme.bizChefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AuthScreen(
    session: OwnerSession,
    authError: String?,
    onInitializeOwner: (String, String, String) -> Unit,
    onUnlock: (String) -> Unit,
    onToggleLanguage: (AppLanguage) -> Unit,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onClearError: () -> Unit,
    onBeforeSystemIntent: () -> Unit = {},
    onInspectBackup: (suspend (ByteArray, String, String) -> Result<RestorePreview>)? = null,
    onRestoreCleanBackup: (suspend (ByteArray, String, String, String) -> Result<RestoreResult>)? = null
) {
    val palette = MaterialTheme.bizChefs
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var ownerName by remember { mutableStateOf("") }
    var ownerEmail by remember { mutableStateOf("") }
    var passcode by remember { mutableStateOf("") }
    var nowEpochMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    var pickedBytes by remember { mutableStateOf<ByteArray?>(null) }
    var pickedFileName by remember { mutableStateOf("backup.bco") }
    var restoreError by remember { mutableStateOf<String?>(null) }
    var restorePreview by remember { mutableStateOf<RestorePreview?>(null) }
    var verifiedBytes by remember { mutableStateOf<ByteArray?>(null) }
    var verifiedPass by remember { mutableStateOf("") }

    val openBackupLauncher = if (
        LocalActivityResultRegistryOwner.current != null &&
        onInspectBackup != null &&
        onRestoreCleanBackup != null
    ) {
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenDocument()
        ) { uri: Uri? ->
            if (uri == null) return@rememberLauncherForActivityResult
            scope.launch {
                try {
                    val (name, data) = withContext(Dispatchers.IO) {
                        val displayName = queryDisplayName(context, uri) ?: "backup.bco"
                        val bytes = readUriBounded(context, uri)
                        displayName to bytes
                    }
                    pickedFileName = name
                    pickedBytes = data
                    restoreError = null
                } catch (e: Exception) {
                    restoreError = e.message ?: "Unable to read backup file."
                }
            }
        }
    } else {
        null
    }

    val lockoutRemainingMs = session.lockoutRemainingMs(nowEpochMs)
    val isLockedOut = session.isConfigured && lockoutRemainingMs > 0L

    LaunchedEffect(session.lockoutUntilEpochMs) {
        nowEpochMs = System.currentTimeMillis()
        while (session.lockoutUntilEpochMs > nowEpochMs) {
            delay(1_000L)
            nowEpochMs = System.currentTimeMillis()
        }
    }

    Scaffold(
        containerColor = palette.background,
        contentWindowInsets = WindowInsets.safeDrawing
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .verticalScroll(rememberScrollState()),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = {
                            val next = when (session.themeMode) {
                                ThemeMode.SYSTEM -> ThemeMode.LIGHT
                                ThemeMode.LIGHT -> ThemeMode.DARK
                                ThemeMode.DARK -> ThemeMode.SYSTEM
                            }
                            onSelectThemeMode(next)
                        },
                        modifier = Modifier
                            .testTag("auth_theme_toggle")
                            .minimumInteractiveComponentSize()
                    ) {
                        Icon(
                            imageVector = if (palette.isDark) Icons.Outlined.DarkMode else Icons.Outlined.LightMode,
                            contentDescription = stringResource(R.string.settings_theme_label),
                            tint = palette.gold,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = when (session.themeMode) {
                                ThemeMode.SYSTEM -> stringResource(R.string.theme_system)
                                ThemeMode.LIGHT -> stringResource(R.string.theme_light)
                                ThemeMode.DARK -> stringResource(R.string.theme_dark)
                            },
                            color = palette.gold
                        )
                    }

                    TextButton(
                        onClick = {
                            val next = if (session.language == AppLanguage.ENGLISH) AppLanguage.ARABIC else AppLanguage.ENGLISH
                            onToggleLanguage(next)
                        },
                        modifier = Modifier
                            .testTag("auth_language_toggle")
                            .minimumInteractiveComponentSize()
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Translate,
                            contentDescription = stringResource(R.string.more_language),
                            tint = palette.gold,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (session.language == AppLanguage.ENGLISH) "العربية" else "English",
                            color = palette.gold
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .size(80.dp)
                        .clip(CircleShape)
                        .background(palette.card)
                        .border(1.5.dp, palette.goldHairline, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    if (palette.isDark) {
                        Image(
                            painter = painterResource(id = R.drawable.app_icon_emblem_1796335503354),
                            contentDescription = stringResource(R.string.app_name),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        BizChefsChefHatLogo(size = 52.dp)
                    }
                }

                Text(
                    text = buildAnnotatedString {
                        withStyle(SpanStyle(color = palette.textPrimary, fontWeight = FontWeight.Bold)) {
                            append(stringResource(R.string.brand_name))
                            append(" ")
                        }
                        withStyle(SpanStyle(color = palette.gold, fontWeight = FontWeight.Bold)) {
                            append("One")
                        }
                    },
                    style = MaterialTheme.typography.displaySmall,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = stringResource(R.string.brand_tagline),
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textSecondary,
                    textAlign = TextAlign.Center
                )

                StatusPill(
                    label = stringResource(R.string.auth_cloud_notice),
                    color = palette.gold,
                    containerColor = palette.goldContainer
                )

                LuxuryCard(highlighted = true) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = if (session.isConfigured) Icons.Outlined.Lock else Icons.Outlined.Shield,
                            contentDescription = null,
                            tint = palette.gold
                        )
                        Text(
                            text = stringResource(R.string.auth_title),
                            style = MaterialTheme.typography.titleLarge,
                            color = palette.textPrimary
                        )
                    }

                    Spacer(Modifier.height(8.dp))

                    Text(
                        text = if (session.isConfigured) {
                            "${session.ownerName} • ${stringResource(R.string.auth_unlock_subtitle)}"
                        } else {
                            stringResource(R.string.auth_subtitle)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textSecondary
                    )

                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.auth_vault_kdf_note),
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textMuted
                    )

                    Spacer(Modifier.height(14.dp))

                    if (!session.isConfigured) {
                        OutlinedTextField(
                            value = ownerName,
                            onValueChange = {
                                ownerName = it
                                onClearError()
                            },
                            label = { Text(stringResource(R.string.auth_owner_name_label)) },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("auth_owner_name_input")
                        )
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = ownerEmail,
                            onValueChange = { ownerEmail = it },
                            label = { Text(stringResource(R.string.auth_owner_email_label)) },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("auth_owner_email_input")
                        )
                        Spacer(Modifier.height(10.dp))
                    }

                    OutlinedTextField(
                        value = passcode,
                        onValueChange = { input ->
                            if (input.length <= 8 && input.all { it.isDigit() }) {
                                passcode = input
                                onClearError()
                            }
                        },
                        enabled = !isLockedOut,
                        label = { Text(stringResource(R.string.auth_pin_label)) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("auth_pin_input")
                    )

                    if (isLockedOut) {
                        Spacer(Modifier.height(8.dp))
                        val secs = ((lockoutRemainingMs + 999L) / 1000L).coerceAtLeast(1L)
                        StatusPill(
                            label = stringResource(R.string.auth_throttled_wait, secs, session.failedAttempts),
                            color = palette.amber,
                            containerColor = palette.amberContainer
                        )
                    } else if (!authError.isNullOrBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = authError,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.crimson
                        )
                    }

                    Spacer(Modifier.height(16.dp))

                    Button(
                        onClick = {
                            val submittedPin = passcode
                            passcode = ""
                            if (session.isConfigured) {
                                onUnlock(submittedPin)
                            } else {
                                onInitializeOwner(ownerName, ownerEmail, submittedPin)
                            }
                        },
                        enabled = !isLockedOut,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("auth_submit_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = BrandGold,
                            contentColor = BrandGoldInk
                        )
                    ) {
                        Text(
                            text = if (session.isConfigured) {
                                stringResource(R.string.auth_unlock_cta)
                            } else {
                                stringResource(R.string.auth_create_owner_cta)
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    if (!session.isConfigured && openBackupLauncher != null) {
                        Spacer(Modifier.height(10.dp))
                        OutlinedButton(
                            onClick = {
                                onBeforeSystemIntent()
                                openBackupLauncher.launch(arrayOf("application/octet-stream", "*/*"))
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .testTag("auth_restore_backup_btn")
                        ) {
                            Icon(Icons.Outlined.Restore, contentDescription = null, tint = palette.gold)
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.backup_restore_auth_cta), color = palette.gold)
                        }
                    }

                    if (!restoreError.isNullOrBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = restoreError!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.crimson
                        )
                    }
                }

                FirebaseNoticeBanner(
                    text = stringResource(R.string.assistant_firebase_notice)
                )
            }
        }
    }

    if (pickedBytes != null && onInspectBackup != null) {
        var pass by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { pickedBytes = null },
            containerColor = palette.card,
            title = { Text(stringResource(R.string.backup_passphrase_title), color = palette.textPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(pickedFileName, style = MaterialTheme.typography.labelMedium, color = palette.gold)
                    OutlinedTextField(
                        value = pass,
                        onValueChange = { pass = it },
                        label = { Text(stringResource(R.string.backup_passphrase_hint)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val bytes = pickedBytes ?: return@Button
                        val name = pickedFileName
                        val submittedPass = pass
                        pickedBytes = null
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                onInspectBackup.invoke(bytes, submittedPass, name)
                            }
                            res.onSuccess { prev ->
                                restorePreview = prev
                                verifiedBytes = bytes
                                verifiedPass = submittedPass
                                restoreError = null
                            }.onFailure { err ->
                                restoreError = err.message ?: "Archive verification failed."
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = BrandGold, contentColor = BrandGoldInk)
                ) {
                    Text(stringResource(R.string.common_ok))
                }
            },
            dismissButton = {
                TextButton(onClick = { pickedBytes = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }

    restorePreview?.let { preview ->
        if (onRestoreCleanBackup != null) {
            var newPin by remember { mutableStateOf("") }
            var dialogErr by remember { mutableStateOf<String?>(null) }
            AlertDialog(
                onDismissRequest = {
                    restorePreview = null
                    verifiedBytes = null
                    verifiedPass = ""
                },
                containerColor = palette.card,
                title = { Text(stringResource(R.string.backup_preview_title), color = palette.textPrimary) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(R.string.backup_preview_owner, "${preview.archiveOwnerName} (${preview.archiveOwnerId})"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.textPrimary
                        )
                        Text(
                            text = stringResource(
                                R.string.backup_preview_counts,
                                preview.counts.totalRecords,
                                preview.duplicateExistingIds,
                                preview.protectedNewerFinancialRecords
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary
                        )
                        OutlinedTextField(
                            value = newPin,
                            onValueChange = { input ->
                                if (input.length <= 8 && input.all { it.isDigit() }) {
                                    newPin = input
                                    dialogErr = null
                                }
                            },
                            label = { Text(stringResource(R.string.backup_new_pin_hint)) },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                            modifier = Modifier.fillMaxWidth()
                        )
                        dialogErr?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = palette.crimson)
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            if (newPin.length !in 4..8) {
                                dialogErr = "Enter a 4–8 digit PIN."
                                return@Button
                            }
                            val bytes = verifiedBytes ?: return@Button
                            val pass = verifiedPass
                            val file = pickedFileName
                            val pinCopy = newPin
                            restorePreview = null
                            verifiedBytes = null
                            verifiedPass = ""
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    onRestoreCleanBackup.invoke(bytes, pass, file, pinCopy)
                                }
                                res.onFailure { err ->
                                    restoreError = err.message ?: "Restore failed."
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = BrandGold, contentColor = BrandGoldInk)
                    ) {
                        Text(stringResource(R.string.backup_confirm_restore))
                    }
                },
                dismissButton = {
                    TextButton(onClick = {
                        restorePreview = null
                        verifiedBytes = null
                        verifiedPass = ""
                    }) {
                        Text(stringResource(R.string.common_cancel))
                    }
                }
            )
        }
    }
}
