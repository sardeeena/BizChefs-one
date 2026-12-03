package com.example.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.AppLanguage
import com.example.domain.model.OwnerSession
import com.example.ui.components.FirebaseNoticeBanner
import com.example.ui.components.LuxuryCard
import com.example.ui.components.StatusPill
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.CrimsonError
import com.example.ui.theme.GoldContainerDark
import com.example.ui.theme.SilverText
import kotlinx.coroutines.delay

@Composable
fun AuthScreen(
    session: OwnerSession,
    authError: String?,
    onInitializeOwner: (String, String, String) -> Unit,
    onUnlock: (String) -> Unit,
    onToggleLanguage: (AppLanguage) -> Unit,
    onClearError: () -> Unit
) {
    var ownerName by remember { mutableStateOf("") }
    var ownerEmail by remember { mutableStateOf("") }
    var passcode by remember { mutableStateOf("") }
    var nowEpochMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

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
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState()),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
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
                            tint = ChampagneGold,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (session.language == AppLanguage.ENGLISH) "العربية" else "English",
                            color = ChampagneGold
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .size(84.dp)
                        .clip(CircleShape)
                        .border(1.5.dp, ChampagneGold.copy(alpha = 0.7f), CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.app_icon_emblem_1796335503354),
                        contentDescription = stringResource(R.string.app_name),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.displaySmall,
                    color = ChampagneGold,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = stringResource(R.string.brand_tagline),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )

                StatusPill(
                    label = stringResource(R.string.auth_cloud_notice),
                    color = ChampagneGold,
                    containerColor = GoldContainerDark
                )

                LuxuryCard(highlighted = true) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = if (session.isConfigured) Icons.Outlined.Lock else Icons.Outlined.Shield,
                            contentDescription = null,
                            tint = ChampagneGold
                        )
                        Text(
                            text = stringResource(R.string.auth_title),
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onBackground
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
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Local device vault (PBKDF2-HMAC-SHA256 + AndroidKeyStore). Not a replacement for server-verified cloud identity.",
                        style = MaterialTheme.typography.labelSmall,
                        color = SilverText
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
                            label = "Throttled: wait ${secs}s (${session.failedAttempts} failed attempts)",
                            color = AmberWarning,
                            containerColor = AmberContainer
                        )
                    } else if (!authError.isNullOrBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = authError,
                            style = MaterialTheme.typography.bodySmall,
                            color = CrimsonError
                        )
                    }

                    Spacer(Modifier.height(16.dp))

                    Button(
                        onClick = {
                            if (session.isConfigured) {
                                onUnlock(passcode)
                            } else {
                                onInitializeOwner(ownerName, ownerEmail, passcode)
                            }
                        },
                        enabled = !isLockedOut,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("auth_submit_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ChampagneGold,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        Text(
                            text = if (session.isConfigured) {
                                stringResource(R.string.auth_unlock_cta)
                            } else {
                                stringResource(R.string.auth_create_owner_cta)
                            },
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }

                FirebaseNoticeBanner(
                    text = stringResource(R.string.assistant_firebase_notice)
                )
            }
        }
    }
}
