package com.example.ui.screens

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.backup.ExportedBackupResult
import com.example.data.backup.RestorePreview
import com.example.data.backup.RestoreResult
import com.example.ui.components.LuxuryCard
import com.example.ui.components.StatusPill
import com.example.ui.components.formatTimestamp
import com.example.ui.theme.BrandGold
import com.example.ui.theme.BrandGoldInk
import com.example.ui.theme.bizChefs
import com.example.ui.viewmodel.DashboardUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

private enum class BackupOpenMode {
    VERIFY,
    RESTORE
}

@Composable
fun BackupScreen(
    state: DashboardUiState,
    onBeforeSystemIntent: () -> Unit,
    onExportArchive: suspend (String, String) -> Result<ExportedBackupResult>,
    onInspectArchive: suspend (ByteArray, String, String) -> Result<RestorePreview>,
    onRestoreArchive: suspend (ByteArray, String, String) -> Result<RestoreResult>,
    onNotify: (String) -> Unit,
    onBack: () -> Unit,
    onUploadCloudBackup: (String, String) -> Unit = { _, _ -> },
    onRefreshCloudBackups: () -> Unit = {},
    onDownloadCloudBackup: suspend (String) -> Result<ByteArray> = { Result.failure(IllegalStateException("Cloud backup unavailable.")) }
) {
    BackHandler(onBack = onBack)
    val palette = MaterialTheme.bizChefs
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var showExportDialog by remember { mutableStateOf(false) }
    var exportForCloud by remember { mutableStateOf(false) }
    var pendingExportPassphrase by remember { mutableStateOf("") }

    var pendingOpenMode by remember { mutableStateOf(BackupOpenMode.VERIFY) }
    var pickedFileBytes by remember { mutableStateOf<ByteArray?>(null) }
    var pickedFileName by remember { mutableStateOf("backup.bco") }
    var showOpenPassphraseDialog by remember { mutableStateOf(false) }

    var verifiedPreview by remember { mutableStateOf<RestorePreview?>(null) }
    var verifiedBytes by remember { mutableStateOf<ByteArray?>(null) }
    var verifiedPassphrase by remember { mutableStateOf("") }
    var verifiedFileName by remember { mutableStateOf("backup.bco") }
    var previewForRestore by remember { mutableStateOf(false) }
    var isWorking by remember { mutableStateOf(false) }

    val hasResultRegistry = LocalActivityResultRegistryOwner.current != null

    val createDocumentLauncher = if (hasResultRegistry) {
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.CreateDocument("application/octet-stream")
        ) { uri: Uri? ->
            val pass = pendingExportPassphrase
            pendingExportPassphrase = ""
            if (uri == null || pass.isEmpty()) return@rememberLauncherForActivityResult

            val fileName = queryDisplayName(context, uri) ?: "bizchefs-one-backup.bco"
            scope.launch {
                isWorking = true
                try {
                    val exportedRes = withContext(Dispatchers.IO) {
                        onExportArchive(pass, fileName)
                    }
                    exportedRes.onSuccess { exported ->
                        withContext(Dispatchers.IO) {
                            context.contentResolver.openOutputStream(uri)?.use { out ->
                                out.write(exported.archiveBytes)
                                out.flush()
                            } ?: throw IllegalStateException("Unable to open destination file.")
                        }
                        onNotify("Encrypted backup exported (${exported.counts.totalRecords} records, SHA-256 ${exported.archiveSha256.take(10)}).")
                    }.onFailure { err ->
                        onNotify(err.message ?: "Backup export failed.")
                    }
                } catch (e: Exception) {
                    onNotify(e.message ?: "Failed to write backup file.")
                } finally {
                    isWorking = false
                }
            }
        }
    } else null

    val openDocumentLauncher = if (hasResultRegistry) {
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenDocument()
        ) { uri: Uri? ->
            if (uri == null) return@rememberLauncherForActivityResult
            scope.launch {
                isWorking = true
                try {
                    val (name, bytes) = withContext(Dispatchers.IO) {
                        val fileName = queryDisplayName(context, uri) ?: "backup.bco"
                        val data = readUriBounded(context, uri)
                        fileName to data
                    }
                    pickedFileName = name
                    pickedFileBytes = bytes
                    showOpenPassphraseDialog = true
                } catch (e: Exception) {
                    onNotify(e.message ?: "Unable to read selected backup file.")
                } finally {
                    isWorking = false
                }
            }
        }
    } else null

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
                        text = stringResource(R.string.backup_title),
                        style = MaterialTheme.typography.headlineSmall,
                        color = palette.textPrimary
                    )
                    Text(
                        text = stringResource(R.string.backup_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                }
            }
        }

        item {
            LuxuryCard(highlighted = true) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Outlined.EnhancedEncryption, contentDescription = null, tint = palette.gold)
                    Text(
                        text = "PBKDF2-HMAC-SHA256 (210k) + AES-256-GCM",
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.gold
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.backup_security_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary
                )
            }
        }

        if (isWorking) {
            item {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = BrandGold
                )
            }
        }

        item {
            LuxuryCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            exportForCloud = false
                            showExportDialog = true
                        },
                        enabled = !isWorking && createDocumentLauncher != null,
                        colors = ButtonDefaults.buttonColors(containerColor = BrandGold, contentColor = BrandGoldInk),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("backup_export_btn")
                    ) {
                        Icon(Icons.Outlined.UploadFile, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.backup_export_cta), fontWeight = FontWeight.Bold)
                    }

                    OutlinedButton(
                        onClick = {
                            pendingOpenMode = BackupOpenMode.VERIFY
                            onBeforeSystemIntent()
                            openDocumentLauncher?.launch(arrayOf("application/octet-stream", "*/*"))
                        },
                        enabled = !isWorking && openDocumentLauncher != null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("backup_verify_btn")
                    ) {
                        Icon(Icons.Outlined.VerifiedUser, contentDescription = null, tint = palette.cobalt)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.backup_verify_cta), color = palette.cobalt)
                    }

                    OutlinedButton(
                        onClick = {
                            pendingOpenMode = BackupOpenMode.RESTORE
                            onBeforeSystemIntent()
                            openDocumentLauncher?.launch(arrayOf("application/octet-stream", "*/*"))
                        },
                        enabled = !isWorking && openDocumentLauncher != null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("backup_restore_btn")
                    ) {
                        Icon(Icons.Outlined.Restore, contentDescription = null, tint = palette.gold)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.backup_restore_cta), color = palette.gold)
                    }
                }
            }
        }

        // Private Cloud Encrypted Backup Vault (.bco)
        item {
            LuxuryCard {
                Text(
                    text = stringResource(R.string.backup_cloud_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.textPrimary
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.backup_cloud_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary
                )
                Spacer(Modifier.height(10.dp))
                if (!state.supabaseSession.isAuthenticated) {
                    Text(
                        text = stringResource(R.string.backup_cloud_signin_hint),
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.amber
                    )
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                exportForCloud = true
                                showExportDialog = true
                            },
                            enabled = !isWorking,
                            colors = ButtonDefaults.buttonColors(containerColor = palette.elevated, contentColor = palette.gold),
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("backup_cloud_upload_btn")
                        ) {
                            Text(stringResource(R.string.backup_cloud_upload_cta))
                        }
                        OutlinedButton(
                            onClick = onRefreshCloudBackups,
                            enabled = !isWorking,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("backup_cloud_refresh_btn")
                        ) {
                            Text(stringResource(R.string.backup_cloud_refresh_cta), color = palette.gold)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    if (state.cloudBackups.isEmpty()) {
                        Text(
                            text = stringResource(R.string.backup_cloud_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            state.cloudBackups.take(5).forEach { cloudItem ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = cloudItem.name,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = palette.textPrimary,
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(
                                        onClick = {
                                            pendingOpenMode = BackupOpenMode.RESTORE
                                            scope.launch {
                                                isWorking = true
                                                try {
                                                    val dl = withContext(Dispatchers.IO) {
                                                        onDownloadCloudBackup(cloudItem.name)
                                                    }
                                                    dl.onSuccess { bytes ->
                                                        pickedFileName = cloudItem.name
                                                        pickedFileBytes = bytes
                                                        showOpenPassphraseDialog = true
                                                    }.onFailure { err ->
                                                        onNotify(err.message ?: "Cloud download failed.")
                                                    }
                                                } finally {
                                                    isWorking = false
                                                }
                                            }
                                        }
                                    ) {
                                        Text(stringResource(R.string.backup_cloud_download_cta), color = palette.gold)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            Text(
                text = stringResource(R.string.backup_history_title),
                style = MaterialTheme.typography.titleMedium,
                color = palette.textPrimary
            )
        }

        if (state.backupHistory.isEmpty()) {
            item {
                LuxuryCard {
                    Text(
                        text = stringResource(R.string.backup_history_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                }
            }
        } else {
            items(state.backupHistory, key = { it.id }) { item ->
                LuxuryCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        StatusPill(
                            label = item.actionType.name,
                            color = palette.gold,
                            containerColor = palette.goldContainer
                        )
                        StatusPill(
                            label = if (item.succeeded) "OK" else "FAILED",
                            color = if (item.succeeded) palette.emerald else palette.crimson,
                            containerColor = if (item.succeeded) palette.emeraldContainer else palette.crimsonContainer
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(item.fileName, style = MaterialTheme.typography.titleSmall, color = palette.textPrimary)
                    Text(item.summary, style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                    if (item.archiveSha256.isNotBlank()) {
                        Text(
                            text = "SHA-256: ${item.archiveSha256.take(16)}… • ${formatTimestamp(item.timestampEpochMs)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textMuted
                        )
                    }
                }
            }
        }
    }

    if (showExportDialog) {
        var pass1 by remember { mutableStateOf("") }
        var pass2 by remember { mutableStateOf("") }
        var error by remember { mutableStateOf<String?>(null) }
        val mismatchMsg = stringResource(R.string.backup_passphrase_mismatch)

        AlertDialog(
            onDismissRequest = { showExportDialog = false },
            containerColor = palette.card,
            title = { Text(stringResource(R.string.backup_passphrase_title), color = palette.textPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = pass1,
                        onValueChange = { pass1 = it; error = null },
                        label = { Text(stringResource(R.string.backup_passphrase_hint)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = pass2,
                        onValueChange = { pass2 = it; error = null },
                        label = { Text(stringResource(R.string.backup_passphrase_confirm_hint)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth()
                    )
                    error?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = palette.crimson)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        when {
                            pass1.length < 8 -> error = "Passphrase must be at least 8 characters."
                            pass1 != pass2 -> error = mismatchMsg
                            else -> {
                                showExportDialog = false
                                if (exportForCloud) {
                                    exportForCloud = false
                                    val cloudFile = "bizchefs-one-${System.currentTimeMillis()}.bco"
                                    onUploadCloudBackup(pass1, cloudFile)
                                } else {
                                    pendingExportPassphrase = pass1
                                    onBeforeSystemIntent()
                                    createDocumentLauncher?.launch("bizchefs-one-backup.bco")
                                }
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = BrandGold, contentColor = BrandGoldInk)
                ) {
                    Text(stringResource(R.string.common_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { showExportDialog = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }

    if (showOpenPassphraseDialog) {
        var pass by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = {
                showOpenPassphraseDialog = false
                pickedFileBytes = null
            },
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
                        val bytes = pickedFileBytes ?: return@Button
                        val name = pickedFileName
                        val submittedPass = pass
                        showOpenPassphraseDialog = false
                        pickedFileBytes = null
                        scope.launch {
                            isWorking = true
                            try {
                                val res = withContext(Dispatchers.IO) {
                                    onInspectArchive(bytes, submittedPass, name)
                                }
                                res.onSuccess { preview ->
                                    verifiedPreview = preview
                                    verifiedBytes = bytes
                                    verifiedPassphrase = submittedPass
                                    verifiedFileName = name
                                    previewForRestore = pendingOpenMode == BackupOpenMode.RESTORE
                                }.onFailure { err ->
                                    onNotify(err.message ?: "Archive verification failed.")
                                }
                            } finally {
                                isWorking = false
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = BrandGold, contentColor = BrandGoldInk)
                ) {
                    Text(stringResource(R.string.common_ok))
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showOpenPassphraseDialog = false
                    pickedFileBytes = null
                }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }

    verifiedPreview?.let { preview ->
        AlertDialog(
            onDismissRequest = {
                verifiedPreview = null
                verifiedBytes = null
                verifiedPassphrase = ""
            },
            containerColor = palette.card,
            title = { Text(stringResource(R.string.backup_preview_title), color = palette.textPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
                    Text(
                        text = "Businesses: ${preview.counts.businesses} • Agents: ${preview.counts.agents} • Tasks: ${preview.counts.tasks} • Financial: ${preview.counts.financialRecords}",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textMuted
                    )
                    Text(
                        text = "SHA-256: ${preview.archiveSha256.take(16)}…",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.emerald
                    )
                    if (preview.ownerMismatchWarning) {
                        Text(
                            text = stringResource(R.string.backup_preview_mismatch_warn),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.crimson
                        )
                    }
                }
            },
            confirmButton = {
                if (previewForRestore && !preview.ownerMismatchWarning) {
                    Button(
                        onClick = {
                            val bytes = verifiedBytes ?: return@Button
                            val pass = verifiedPassphrase
                            val name = verifiedFileName
                            verifiedPreview = null
                            verifiedBytes = null
                            verifiedPassphrase = ""
                            scope.launch {
                                isWorking = true
                                try {
                                    val res = withContext(Dispatchers.IO) {
                                        onRestoreArchive(bytes, pass, name)
                                    }
                                    res.onFailure { err ->
                                        onNotify(err.message ?: "Restore failed.")
                                    }
                                } finally {
                                    isWorking = false
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = BrandGold, contentColor = BrandGoldInk)
                    ) {
                        Text(stringResource(R.string.backup_confirm_restore))
                    }
                } else {
                    TextButton(onClick = {
                        verifiedPreview = null
                        verifiedBytes = null
                        verifiedPassphrase = ""
                    }) {
                        Text(stringResource(R.string.common_ok), color = palette.gold)
                    }
                }
            },
            dismissButton = {
                if (previewForRestore) {
                    TextButton(onClick = {
                        verifiedPreview = null
                        verifiedBytes = null
                        verifiedPassphrase = ""
                    }) {
                        Text(stringResource(R.string.common_cancel))
                    }
                }
            }
        )
    }
}

internal fun queryDisplayName(context: Context, uri: Uri): String? {
    return try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    } catch (_: Exception) {
        null
    }
}

internal fun readUriBounded(context: Context, uri: Uri, maxBytes: Int = 50 * 1024 * 1024): ByteArray {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(8192)
    var total = 0
    context.contentResolver.openInputStream(uri)?.use { input ->
        while (true) {
            val read = input.read(buf)
            if (read <= 0) break
            total += read
            require(total <= maxBytes) { "Selected backup file exceeds 50 MB safety limit." }
            out.write(buf, 0, read)
        }
    } ?: throw IllegalStateException("Unable to read selected backup file.")
    return out.toByteArray()
}
