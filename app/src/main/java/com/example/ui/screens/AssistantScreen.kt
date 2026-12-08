package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.domain.model.*
import com.example.ui.components.*
import com.example.ui.theme.BrandGold
import com.example.ui.theme.BrandGoldInk
import com.example.ui.theme.bizChefs
import com.example.ui.viewmodel.AssistantUiState

@Composable
fun AssistantScreen(
    state: AssistantUiState,
    businesses: List<Business>,
    onSelectAgent: (String) -> Unit,
    onSendDirective: (String) -> Unit,
    onConfirmAction: (AssistantMessage) -> Unit,
    onDeclineAction: (AssistantMessage) -> Unit,
    onStartVoice: () -> Unit,
    onStopVoice: () -> Unit,
    onToggleTts: (Boolean) -> Unit,
    onSpeakText: (String) -> Unit,
    onClearConversation: () -> Unit,
    onDismissError: () -> Unit,
    onBack: (() -> Unit)? = null
) {
    if (onBack != null) {
        BackHandler(onBack = onBack)
    }
    val palette = MaterialTheme.bizChefs
    val context = LocalContext.current
    var inputText by remember { mutableStateOf("") }
    var micDeniedBanner by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            micDeniedBanner = false
            onStartVoice()
        } else {
            micDeniedBanner = true
        }
    }

    LaunchedEffect(state.messages.size) {
        if (state.messages.isNotEmpty()) {
            listState.animateScrollToItem(state.messages.lastIndex)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .imePadding()
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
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
                        Icon(
                            Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                            tint = palette.gold
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.assistant_title),
                        style = MaterialTheme.typography.headlineSmall,
                        color = palette.textPrimary
                    )
                    Text(
                        text = state.selectedAgent?.let { agent ->
                            if (agent.isPersonalOperator) stringResource(R.string.assistant_scope_personal)
                            else {
                                val bizName = businesses.firstOrNull { it.id == agent.businessId }?.name
                                    ?: stringResource(R.string.assistant_business_fallback)
                                "${stringResource(R.string.assistant_scope_business)} • $bizName"
                            }
                        } ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.gold
                    )
                }
            }
            Row {
                IconButton(
                    onClick = { onToggleTts(!state.ttsEnabled) },
                    modifier = Modifier
                        .testTag("assistant_tts_toggle")
                        .minimumInteractiveComponentSize()
                ) {
                    Icon(
                        imageVector = if (state.ttsEnabled) Icons.AutoMirrored.Outlined.VolumeUp else Icons.AutoMirrored.Outlined.VolumeOff,
                        contentDescription = if (state.ttsEnabled) stringResource(R.string.assistant_tts_on) else stringResource(R.string.assistant_tts_off),
                        tint = if (state.ttsEnabled) palette.gold else palette.textMuted
                    )
                }
                IconButton(
                    onClick = onClearConversation,
                    modifier = Modifier
                        .testTag("assistant_clear_btn")
                        .minimumInteractiveComponentSize()
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteSweep,
                        contentDescription = stringResource(R.string.assistant_clear),
                        tint = palette.textMuted
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(state.availableAgents, key = { it.id }) { agent ->
                val isSelected = state.selectedAgent?.id == agent.id
                val bizTag = businesses.firstOrNull { it.id == agent.businessId }?.name
                FilterChip(
                    selected = isSelected,
                    onClick = { onSelectAgent(agent.id) },
                    label = {
                        Text(
                            text = if (bizTag != null) "${agent.name} ($bizTag)" else agent.name,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = if (agent.isPersonalOperator) Icons.Outlined.Shield else Icons.Outlined.SmartToy,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = palette.card,
                        labelColor = palette.textSecondary,
                        selectedContainerColor = palette.goldContainer,
                        selectedLabelColor = palette.gold,
                        selectedLeadingIconColor = palette.gold
                    )
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        if (!state.isLiveCloudModel) {
            FirebaseNoticeBanner(text = stringResource(R.string.assistant_firebase_notice))
            Spacer(Modifier.height(8.dp))
        } else {
            StatusPill(
                label = state.providerLabel,
                color = palette.emerald,
                containerColor = palette.emeraldContainer
            )
            Spacer(Modifier.height(8.dp))
        }

        if (micDeniedBanner) {
            Text(
                text = stringResource(R.string.assistant_mic_denied),
                style = MaterialTheme.typography.bodySmall,
                color = palette.crimson
            )
            Spacer(Modifier.height(6.dp))
        }

        state.errorBanner?.let { err ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.small)
                    .background(palette.crimsonContainer)
                    .padding(10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(err, style = MaterialTheme.typography.bodySmall, color = palette.textPrimary, modifier = Modifier.weight(1f))
                TextButton(onClick = onDismissError) { Text(stringResource(R.string.common_ok), color = palette.gold) }
            }
            Spacer(Modifier.height(6.dp))
        }

        Box(modifier = Modifier.weight(1f)) {
            if (state.messages.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(palette.goldContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AutoAwesome,
                            contentDescription = null,
                            tint = palette.gold,
                            modifier = Modifier.size(32.dp)
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = stringResource(R.string.assistant_empty_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = palette.textPrimary
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.assistant_empty_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textSecondary
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(vertical = 8.dp)
                ) {
                    items(state.messages, key = { it.id }) { msg ->
                        AssistantMessageBubble(
                            message = msg,
                            onConfirmAction = { onConfirmAction(msg) },
                            onDeclineAction = { onDeclineAction(msg) },
                            onSpeak = { onSpeakText(msg.text) }
                        )
                    }
                }
            }
        }

        AnimatedVisibility(visible = state.isThinking) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = palette.gold
                )
                Text(
                    text = stringResource(R.string.assistant_thinking),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.gold
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IconButton(
                onClick = {
                    if (state.voiceState.isListening) {
                        onStopVoice()
                    } else {
                        val granted = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                        if (granted) onStartVoice()
                        else permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                },
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(if (state.voiceState.isListening) palette.crimsonContainer else palette.elevated)
                    .border(
                        1.dp,
                        if (state.voiceState.isListening) palette.crimson else palette.border,
                        CircleShape
                    )
                    .testTag("assistant_voice_btn")
            ) {
                Icon(
                    imageVector = if (state.voiceState.isListening) Icons.Outlined.Stop else Icons.Outlined.Mic,
                    contentDescription = stringResource(R.string.assistant_voice_start),
                    tint = if (state.voiceState.isListening) palette.crimson else palette.gold
                )
            }

            OutlinedTextField(
                value = inputText,
                onValueChange = { inputText = it },
                shape = RoundedCornerShape(14.dp),
                placeholder = {
                    Text(
                        text = if (state.voiceState.isListening) stringResource(R.string.assistant_voice_listening)
                        else stringResource(R.string.assistant_input_hint),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                maxLines = 3,
                modifier = Modifier
                    .weight(1f)
                    .testTag("assistant_input_field")
            )

            IconButton(
                onClick = {
                    if (inputText.isNotBlank()) {
                        onSendDirective(inputText)
                        inputText = ""
                    }
                },
                enabled = inputText.isNotBlank() && !state.isThinking,
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(if (inputText.isNotBlank()) BrandGold else palette.elevated)
                    .testTag("assistant_send_btn")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.Send,
                    contentDescription = stringResource(R.string.assistant_send),
                    tint = if (inputText.isNotBlank()) BrandGoldInk else palette.textMuted
                )
            }
        }
    }
}

@Composable
private fun AssistantMessageBubble(
    message: AssistantMessage,
    onConfirmAction: () -> Unit,
    onDeclineAction: () -> Unit,
    onSpeak: () -> Unit
) {
    val palette = MaterialTheme.bizChefs
    val isUser = message.sender == MessageSender.USER
    val (kindLabel, kindColor, kindContainer) = when (message.kind) {
        AssistantResponseKind.ANSWER -> Triple(stringResource(R.string.assistant_kind_answer), palette.gold, palette.goldContainer)
        AssistantResponseKind.ACTION_PREPARED -> Triple(stringResource(R.string.assistant_kind_prepared), palette.cobalt, palette.cobaltContainer)
        AssistantResponseKind.ACTION_EXECUTED -> Triple(stringResource(R.string.assistant_kind_executed), palette.emerald, palette.emeraldContainer)
        AssistantResponseKind.APPROVAL_REQUIRED -> Triple(stringResource(R.string.assistant_kind_approval), palette.amber, palette.amberContainer)
        AssistantResponseKind.ACTION_FAILED -> Triple(stringResource(R.string.assistant_kind_failed), palette.crimson, palette.crimsonContainer)
        AssistantResponseKind.ACTION_REJECTED -> Triple(stringResource(R.string.assistant_kind_rejected), palette.textMuted, palette.elevated)
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 340.dp)
                .border(
                    1.dp,
                    if (isUser) palette.goldHairline else palette.border,
                    RoundedCornerShape(16.dp)
                ),
            shape = RoundedCornerShape(16.dp),
            color = if (isUser) palette.goldContainer else palette.card
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                if (!isUser) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        StatusPill(label = kindLabel, color = kindColor, containerColor = kindContainer)
                        IconButton(
                            onClick = onSpeak,
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.VolumeUp,
                                contentDescription = stringResource(R.string.assistant_speak),
                                tint = palette.textMuted,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }

                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textPrimary
                )

                if (!isUser && message.kind == AssistantResponseKind.ACTION_PREPARED && !message.actionResolved) {
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onConfirmAction,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = BrandGold,
                                contentColor = BrandGoldInk
                            ),
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Text(stringResource(R.string.assistant_confirm_execute))
                        }
                        OutlinedButton(
                            onClick = onDeclineAction,
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Text(stringResource(R.string.assistant_decline_action), color = palette.textSecondary)
                        }
                    }
                }
            }
        }
    }
}
