package com.example.di

import android.content.Context
import com.example.data.ai.AiRepository
import com.example.data.ai.PlaceholderAiRepository
import com.example.data.comms.AndroidCommunicationRegistry
import com.example.data.local.BizChefsDatabase
import com.example.data.local.UiPreferences
import com.example.data.local.VaultPreferences
import com.example.data.repository.BizChefsRepository
import com.example.data.voice.VoiceAndSpeechController
import com.example.security.AndroidKeystoreCryptoBox
import com.example.security.CryptoBox

class AppContainer(
    context: Context,
    databaseOverride: BizChefsDatabase? = null,
    uiPreferencesOverride: UiPreferences? = null,
    cryptoBoxOverride: CryptoBox? = null,
    vaultPreferencesOverride: VaultPreferences? = null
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

    val aiRepository: AiRepository by lazy {
        PlaceholderAiRepository(repository)
    }

    val voiceController: VoiceAndSpeechController by lazy {
        VoiceAndSpeechController(appContext)
    }
}
