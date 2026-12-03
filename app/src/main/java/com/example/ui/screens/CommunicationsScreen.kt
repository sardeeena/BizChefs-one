package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Message
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.comms.AndroidCommunicationRegistry
import com.example.domain.model.*
import com.example.ui.components.LuxuryCard
import com.example.ui.components.StatusPill
import com.example.ui.theme.*

@Composable
fun CommunicationsScreen(
    integrations: List<CommunicationIntegration>,
    language: AppLanguage,
    commsRegistry: AndroidCommunicationRegistry,
    onSaveChannelConfig: (CommunicationChannel, String, Boolean) -> Unit,
    onBeforeNativeHandoff: () -> Unit = {},
    onNativeHandoffLaunched: (CommunicationChannel) -> Unit = {}
) {
    val context = LocalContext.current
    val isArabic = language == AppLanguage.ARABIC
    var editingIntegration by remember { mutableStateOf<CommunicationIntegration?>(null) }
    var handoffError by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(
                text = stringResource(R.string.comms_title),
                style = MaterialTheme.typography.headlineSmall,
                color = SoftIvory
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.comms_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = SilverText
            )
            handoffError?.let { err ->
                Spacer(Modifier.height(8.dp))
                Text(err, style = MaterialTheme.typography.bodySmall, color = CrimsonError)
            }
        }

        items(integrations, key = { it.channel.name }) { item ->
            val (statusText, statusColor, statusBg) = when (item.status) {
                IntegrationStatus.CONNECTED -> Triple(stringResource(R.string.comms_status_connected), EmeraldSuccess, EmeraldContainer)
                IntegrationStatus.NOT_CONNECTED -> Triple(stringResource(R.string.comms_status_not_connected), MutedSlate, CharcoalElevated)
                IntegrationStatus.PERMISSION_REQUIRED -> Triple(stringResource(R.string.comms_status_permission), AmberWarning, AmberContainer)
                IntegrationStatus.NOT_YET_IMPLEMENTED -> Triple(stringResource(R.string.comms_status_unimplemented), CobaltInfo, CobaltContainer)
            }
            val icon = when (item.channel) {
                CommunicationChannel.WHATSAPP -> Icons.Outlined.Chat
                CommunicationChannel.SMS -> Icons.Outlined.Sms
                CommunicationChannel.TELEGRAM -> Icons.AutoMirrored.Outlined.Send
                CommunicationChannel.FACEBOOK_MESSENGER -> Icons.AutoMirrored.Outlined.Message
                CommunicationChannel.PHONE_CALLS -> Icons.Outlined.Call
                CommunicationChannel.EMAIL -> Icons.Outlined.Email
            }

            LuxuryCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(icon, contentDescription = null, tint = ChampagneGold)
                        Column {
                            Text(
                                text = if (isArabic) item.channel.titleAr else item.channel.titleEn,
                                style = MaterialTheme.typography.titleMedium,
                                color = SoftIvory
                            )
                            Text(
                                text = item.channel.transportType,
                                style = MaterialTheme.typography.labelSmall,
                                color = MutedSlate
                            )
                        }
                    }
                    StatusPill(label = statusText, color = statusColor, containerColor = statusBg)
                }

                Spacer(Modifier.height(8.dp))
                if (item.configuredAccount.isNotBlank()) {
                    Text(
                        text = "Configured Target: ${item.configuredAccount}",
                        style = MaterialTheme.typography.labelMedium,
                        color = ChampagneGold
                    )
                    Spacer(Modifier.height(4.dp))
                }
                if (item.lastDispatchState != null) {
                    StatusPill(
                        label = when (item.lastDispatchState) {
                            MessageDispatchState.PREPARED -> "Handoff: Prepared (Delivery Unconfirmed)"
                            MessageDispatchState.SENT -> "Sent"
                            MessageDispatchState.DELIVERED -> "Delivered"
                            MessageDispatchState.FAILED -> "Failed"
                        },
                        color = CobaltInfo,
                        containerColor = CobaltContainer
                    )
                    Spacer(Modifier.height(6.dp))
                }
                Text(
                    text = item.notes,
                    style = MaterialTheme.typography.bodySmall,
                    color = SilverText
                )

                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = { editingIntegration = item },
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Text(stringResource(R.string.comms_configure), color = ChampagneGold)
                    }
                    if (item.supportsNativeHandoff) {
                        Button(
                            onClick = {
                                val intent = commsRegistry.buildHandoffIntent(
                                    channel = item.channel,
                                    recipient = item.configuredAccount
                                )
                                if (intent != null) {
                                    try {
                                        onBeforeNativeHandoff()
                                        context.startActivity(intent)
                                        onNativeHandoffLaunched(item.channel)
                                        handoffError = null
                                    } catch (e: Exception) {
                                        handoffError = e.localizedMessage ?: "Unable to launch app."
                                    }
                                } else {
                                    handoffError = "No native Android handler available for ${item.channel.titleEn}."
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CharcoalElevated,
                                contentColor = SoftIvory
                            ),
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Text(stringResource(R.string.comms_open_native))
                        }
                    }
                }
            }
        }
    }

    editingIntegration?.let { integration ->
        var account by remember(integration) { mutableStateOf(integration.configuredAccount) }
        var enabled by remember(integration) { mutableStateOf(integration.status != IntegrationStatus.NOT_CONNECTED) }
        AlertDialog(
            onDismissRequest = { editingIntegration = null },
            title = { Text("${integration.channel.titleEn} Settings") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = account,
                        onValueChange = { account = it },
                        label = { Text("Phone / Handle / Email Address") },
                        singleLine = true
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(checked = enabled, onCheckedChange = { enabled = it })
                        Spacer(Modifier.width(8.dp))
                        Text("Mark integration ready for native handoff", style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    onSaveChannelConfig(integration.channel, account, enabled)
                    editingIntegration = null
                }) {
                    Text(stringResource(R.string.common_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { editingIntegration = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }
}
