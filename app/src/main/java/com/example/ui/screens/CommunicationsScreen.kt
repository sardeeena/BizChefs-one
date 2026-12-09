package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.automirrored.outlined.Message
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.comms.AndroidCommunicationRegistry
import com.example.data.comms.InboxDirection
import com.example.data.comms.UnifiedInboxMessage
import com.example.data.local.TelegramSecretConfig
import com.example.domain.model.*
import com.example.ui.components.LuxuryCard
import com.example.ui.components.StatusPill
import com.example.ui.components.formatTimestamp
import com.example.ui.theme.BrandGold
import com.example.ui.theme.BrandGoldInk
import com.example.ui.theme.bizChefs

@Composable
fun CommunicationsScreen(
    integrations: List<CommunicationIntegration>,
    language: AppLanguage,
    commsRegistry: AndroidCommunicationRegistry,
    onSaveChannelConfig: (CommunicationChannel, String, Boolean) -> Unit,
    onBeforeNativeHandoff: () -> Unit = {},
    onNativeHandoffLaunched: (CommunicationChannel) -> Unit = {},
    telegramConfig: TelegramSecretConfig = TelegramSecretConfig(),
    inboxMessages: List<UnifiedInboxMessage> = emptyList(),
    selectedBusinessId: String? = null,
    onSaveVerifyTelegram: (String, String) -> Unit = { _, _ -> },
    onSaveVerifyTelegramWithEdge: ((String, String, String, String, Boolean) -> Unit)? = null,
    onSendTelegramMessage: (String, String?) -> Unit = { _, _ -> },
    onPollTelegramUpdates: () -> Unit = {},
    onRetryInboxMessage: (String) -> Unit = {},
    onBack: (() -> Unit)? = null
) {
    if (onBack != null) {
        BackHandler(onBack = onBack)
    }
    val palette = MaterialTheme.bizChefs
    val context = LocalContext.current
    val isArabic = language == AppLanguage.ARABIC
    var editingIntegration by remember { mutableStateOf<CommunicationIntegration?>(null) }
    var handoffError by remember { mutableStateOf<String?>(null) }

    var botTokenInput by remember(telegramConfig.botToken) { mutableStateOf(telegramConfig.botToken) }
    var chatIdInput by remember(telegramConfig.defaultChatId) { mutableStateOf(telegramConfig.defaultChatId) }
    var allowedChatsInput by remember(telegramConfig.allowedChatIdsCsv) { mutableStateOf(telegramConfig.allowedChatIdsCsv) }
    var edgeUrlInput by remember(telegramConfig.edgeDispatchUrl) { mutableStateOf(telegramConfig.edgeDispatchUrl) }
    var useEdgeMode by remember(telegramConfig.useServerEdgeMode) { mutableStateOf(telegramConfig.useServerEdgeMode) }
    var telegramCompose by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (onBack != null) {
                    IconButton(onClick = onBack, modifier = Modifier.minimumInteractiveComponentSize()) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.common_back), tint = palette.gold)
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.comms_title),
                        style = MaterialTheme.typography.headlineSmall,
                        color = palette.textPrimary
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.comms_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textSecondary
                    )
                }
            }
            handoffError?.let { err ->
                Spacer(Modifier.height(8.dp))
                Text(err, style = MaterialTheme.typography.bodySmall, color = palette.crimson)
            }
        }

        // Live Telegram Bot API Transport Card
        item {
            LuxuryCard(highlighted = true) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.telegram_bot_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.gold,
                        modifier = Modifier.weight(1f)
                    )
                    StatusPill(
                        label = if (telegramConfig.verifiedAtEpochMs != null && telegramConfig.botUsername.isNotBlank()) {
                            "@${telegramConfig.botUsername}"
                        } else {
                            stringResource(R.string.comms_status_not_connected)
                        },
                        color = if (telegramConfig.verifiedAtEpochMs != null) palette.emerald else palette.amber,
                        containerColor = if (telegramConfig.verifiedAtEpochMs != null) palette.emeraldContainer else palette.amberContainer
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.telegram_bot_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.telegram_edge_mode_toggle),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = useEdgeMode,
                        onCheckedChange = { useEdgeMode = it },
                        modifier = Modifier.testTag("telegram_edge_mode_switch")
                    )
                }
                Spacer(Modifier.height(8.dp))
                if (useEdgeMode) {
                    OutlinedTextField(
                        value = edgeUrlInput,
                        onValueChange = { edgeUrlInput = it },
                        label = { Text(stringResource(R.string.telegram_edge_url_hint)) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("telegram_edge_url_input")
                    )
                } else {
                    OutlinedTextField(
                        value = botTokenInput,
                        onValueChange = { botTokenInput = it },
                        label = { Text(stringResource(R.string.telegram_token_hint)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("telegram_token_input")
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = chatIdInput,
                    onValueChange = { chatIdInput = it },
                    label = { Text(stringResource(R.string.telegram_chat_hint)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("telegram_chat_input")
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = allowedChatsInput,
                    onValueChange = { allowedChatsInput = it },
                    label = { Text(stringResource(R.string.telegram_allowed_chats_hint)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("telegram_allowed_chats_input")
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            if (onSaveVerifyTelegramWithEdge != null) {
                                onSaveVerifyTelegramWithEdge(
                                    botTokenInput,
                                    chatIdInput,
                                    allowedChatsInput,
                                    edgeUrlInput,
                                    useEdgeMode
                                )
                            } else {
                                onSaveVerifyTelegram(botTokenInput, chatIdInput)
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = BrandGold, contentColor = BrandGoldInk),
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("telegram_verify_btn")
                    ) {
                        Text(stringResource(R.string.telegram_verify_cta))
                    }
                    OutlinedButton(
                        onClick = onPollTelegramUpdates,
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("telegram_poll_btn")
                    ) {
                        Text(stringResource(R.string.telegram_poll_cta), color = palette.gold)
                    }
                }

                if (telegramConfig.isConfigured) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = telegramCompose,
                            onValueChange = { telegramCompose = it },
                            label = { Text(stringResource(R.string.telegram_send_hint)) },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("telegram_message_input")
                        )
                        Button(
                            onClick = {
                                if (telegramCompose.isNotBlank()) {
                                    onSendTelegramMessage(telegramCompose, selectedBusinessId)
                                    telegramCompose = ""
                                }
                            },
                            enabled = telegramCompose.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(containerColor = BrandGold, contentColor = BrandGoldInk),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("telegram_send_btn")
                        ) {
                            Text(stringResource(R.string.telegram_send_cta))
                        }
                    }
                }
            }
        }

        items(integrations, key = { it.channel.name }) { item ->
            val (statusText, statusColor, statusBg) = when (item.status) {
                IntegrationStatus.CONNECTED -> Triple(stringResource(R.string.comms_status_connected), palette.emerald, palette.emeraldContainer)
                IntegrationStatus.NOT_CONNECTED -> Triple(stringResource(R.string.comms_status_not_connected), palette.textMuted, palette.elevated)
                IntegrationStatus.PERMISSION_REQUIRED -> Triple(stringResource(R.string.comms_status_permission), palette.amber, palette.amberContainer)
                IntegrationStatus.NOT_YET_IMPLEMENTED -> Triple(stringResource(R.string.comms_status_unimplemented), palette.cobalt, palette.cobaltContainer)
            }
            val icon = when (item.channel) {
                CommunicationChannel.WHATSAPP -> Icons.AutoMirrored.Outlined.Chat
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
                        Icon(icon, contentDescription = null, tint = palette.gold)
                        Column {
                            Text(
                                text = if (isArabic) item.channel.titleAr else item.channel.titleEn,
                                style = MaterialTheme.typography.titleMedium,
                                color = palette.textPrimary
                            )
                            Text(
                                text = item.channel.transportType,
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textMuted
                            )
                        }
                    }
                    StatusPill(label = statusText, color = statusColor, containerColor = statusBg)
                }

                Spacer(Modifier.height(8.dp))
                if (item.configuredAccount.isNotBlank()) {
                    Text(
                        text = stringResource(R.string.comms_configured_target, item.configuredAccount),
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.gold
                    )
                    Spacer(Modifier.height(4.dp))
                }
                if (item.lastDispatchState != null) {
                    StatusPill(
                        label = when (item.lastDispatchState) {
                            MessageDispatchState.PREPARED -> stringResource(R.string.comms_dispatch_prepared)
                            MessageDispatchState.SENT -> stringResource(R.string.comms_dispatch_sent)
                            MessageDispatchState.DELIVERED -> stringResource(R.string.comms_dispatch_delivered)
                            MessageDispatchState.FAILED -> stringResource(R.string.comms_dispatch_failed)
                        },
                        color = palette.cobalt,
                        containerColor = palette.cobaltContainer
                    )
                    Spacer(Modifier.height(6.dp))
                }
                Text(
                    text = item.notes,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary
                )

                Spacer(Modifier.height(10.dp))
                val channelDisplayName = if (isArabic) item.channel.titleAr else item.channel.titleEn
                val launchFailedMsg = stringResource(R.string.comms_launch_failed)
                val noNativeHandlerMsg = stringResource(R.string.comms_no_native_handler, channelDisplayName)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = { editingIntegration = item },
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Text(stringResource(R.string.comms_configure), color = palette.gold)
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
                                        handoffError = e.localizedMessage ?: launchFailedMsg
                                    }
                                } else {
                                    handoffError = noNativeHandlerMsg
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.elevated,
                                contentColor = palette.textPrimary
                            ),
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Text(stringResource(R.string.comms_open_native))
                        }
                    }
                }
            }
        }

        // Unified Communication Inbox & Delivery Log
        item {
            Spacer(Modifier.height(4.dp))
            Text(
                text = "${stringResource(R.string.inbox_title)} (${inboxMessages.size})",
                style = MaterialTheme.typography.titleMedium,
                color = palette.textPrimary
            )
        }

        if (inboxMessages.isEmpty()) {
            item {
                LuxuryCard {
                    Text(
                        text = stringResource(R.string.inbox_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                }
            }
        } else {
            items(inboxMessages.take(25), key = { it.id }) { msg ->
                val (badgeLabel, badgeColor, badgeBg) = when (msg.dispatchState) {
                    MessageDispatchState.PREPARED -> Triple(stringResource(R.string.comms_dispatch_prepared), palette.cobalt, palette.cobaltContainer)
                    MessageDispatchState.SENT -> Triple(stringResource(R.string.comms_dispatch_sent), palette.amber, palette.amberContainer)
                    MessageDispatchState.DELIVERED -> Triple(stringResource(R.string.comms_dispatch_delivered), palette.emerald, palette.emeraldContainer)
                    MessageDispatchState.FAILED -> Triple(stringResource(R.string.comms_dispatch_failed), palette.crimson, palette.crimsonContainer)
                }
                LuxuryCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${msg.channel.name} • ${if (msg.direction == InboxDirection.INBOUND) "IN" else "OUT"} • ${msg.peerLabel}",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.gold,
                            modifier = Modifier.weight(1f)
                        )
                        StatusPill(label = badgeLabel, color = badgeColor, containerColor = badgeBg)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(msg.body, style = MaterialTheme.typography.bodySmall, color = palette.textPrimary)
                    if (msg.failureReason.isNotBlank()) {
                        Text(msg.failureReason, style = MaterialTheme.typography.labelSmall, color = palette.crimson)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(formatTimestamp(msg.timestampEpochMs), style = MaterialTheme.typography.labelSmall, color = palette.textMuted)
                        if (msg.dispatchState == MessageDispatchState.FAILED && msg.channel == CommunicationChannel.TELEGRAM) {
                            TextButton(onClick = { onRetryInboxMessage(msg.id) }) {
                                Text(stringResource(R.string.inbox_retry_cta), color = palette.gold)
                            }
                        }
                    }
                }
            }
        }
    }

    editingIntegration?.let { integration ->
        var account by remember(integration) { mutableStateOf(integration.configuredAccount) }
        var enabled by remember(integration) { mutableStateOf(integration.status != IntegrationStatus.NOT_CONNECTED) }
        val dialogChannelName = if (isArabic) integration.channel.titleAr else integration.channel.titleEn
        AlertDialog(
            onDismissRequest = { editingIntegration = null },
            containerColor = palette.card,
            title = { Text(stringResource(R.string.comms_dialog_title, dialogChannelName), color = palette.textPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = account,
                        onValueChange = { account = it },
                        label = { Text(stringResource(R.string.comms_account_hint)) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp)
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(checked = enabled, onCheckedChange = { enabled = it })
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.comms_ready_handoff_toggle), style = MaterialTheme.typography.bodySmall, color = palette.textPrimary)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onSaveChannelConfig(integration.channel, account, enabled)
                        editingIntegration = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = BrandGold, contentColor = BrandGoldInk)
                ) {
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
