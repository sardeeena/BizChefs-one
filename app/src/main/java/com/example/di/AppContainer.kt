package com.example.di

import android.content.Context
import com.example.data.ai.AiRepository
import com.example.data.ai.EdgeAiConfigStore
import com.example.data.ai.EdgeHttpTransport
import com.example.data.ai.HttpUrlConnectionEdgeTransport
import com.example.data.ai.HybridAiRepository
import com.example.data.backup.BackupHistoryStore
import com.example.data.backup.EncryptedBackupManager
import com.example.data.comms.AndroidCommunicationRegistry
import com.example.data.comms.TelegramBotClient
import com.example.data.comms.TelegramHttpTransport
import com.example.data.comms.HttpUrlConnectionTelegramTransport
import com.example.data.comms.UnifiedInboxStore
import com.example.data.local.BizChefsDatabase
import com.example.data.local.ChannelSecretStore
import com.example.data.local.UiPreferences
import com.example.data.local.VaultPreferences
import com.example.data.repository.BizChefsRepository
import com.example.data.sync.CloudSyncCoordinator
import com.example.data.sync.HttpUrlConnectionSyncTransport
import com.example.data.sync.SyncHttpTransport
import com.example.data.voice.VoiceAndSpeechController
import com.example.security.AndroidKeystoreCryptoBox
import com.example.security.CryptoBox

class AppContainer(
    context: Context,
    databaseOverride: BizChefsDatabase? = null,
    uiPreferencesOverride: UiPreferences? = null,
    cryptoBoxOverride: CryptoBox? = null,
    vaultPreferencesOverride: VaultPreferences? = null,
    edgeTransportOverride: EdgeHttpTransport? = null,
    telegramTransportOverride: TelegramHttpTransport? = null,
    syncTransportOverride: SyncHttpTransport? = null
) {
    private val appContext = context.applicationContext

    val database: BizChefsDatabase by lazy {
        databaseOverride ?: BizChefsDatabase.getInstance(appContext)
    }

    val uiPreferences: UiPreferences by lazy {
        uiPreferencesOverride ?: UiPreferences(appContext)
    }

    val cryptoBox: CryptoBox by lazy {
        cryptoBoxOverride ?: AndroidKeystoreCryptoBox()
    }

    val vaultPreferences: VaultPreferences by lazy {
        vaultPreferencesOverride ?: VaultPreferences(
            context = appContext,
            uiPreferences = uiPreferences,
            cryptoBox = cryptoBox
        )
    }

    val communicationRegistry: AndroidCommunicationRegistry by lazy {
        AndroidCommunicationRegistry(appContext)
    }

    val repository: BizChefsRepository by lazy {
        BizChefsRepository(
            db = database,
            vault = vaultPreferences,
            uiPreferences = uiPreferences,
            commsRegistry = communicationRegistry
        )
    }

    val backupHistoryStore: BackupHistoryStore by lazy {
        BackupHistoryStore(appContext, cryptoBox)
    }

    val encryptedBackupManager: EncryptedBackupManager by lazy {
        EncryptedBackupManager(
            db = database,
            vault = vaultPreferences,
            historyStore = backupHistoryStore
        )
    }

    val edgeAiConfigStore: EdgeAiConfigStore by lazy {
        EdgeAiConfigStore(appContext, cryptoBox)
    }

    val hybridAiRepository: HybridAiRepository by lazy {
        HybridAiRepository(
            repository = repository,
            configStore = edgeAiConfigStore,
            transport = edgeTransportOverride ?: HttpUrlConnectionEdgeTransport()
        )
    }

    val aiRepository: AiRepository
        get() = hybridAiRepository

    val channelSecretStore: ChannelSecretStore by lazy {
        ChannelSecretStore(appContext, cryptoBox)
    }

    val telegramBotClient: TelegramBotClient by lazy {
        TelegramBotClient(telegramTransportOverride ?: HttpUrlConnectionTelegramTransport())
    }

    val unifiedInboxStore: UnifiedInboxStore by lazy {
        UnifiedInboxStore(appContext, cryptoBox)
    }

    val cloudSyncCoordinator: CloudSyncCoordinator by lazy {
        CloudSyncCoordinator(
            context = appContext,
            cryptoBox = cryptoBox,
            transport = syncTransportOverride ?: HttpUrlConnectionSyncTransport()
        )
    }

    val voiceController: VoiceAndSpeechController by lazy {
        VoiceAndSpeechController(appContext)
    }
}
