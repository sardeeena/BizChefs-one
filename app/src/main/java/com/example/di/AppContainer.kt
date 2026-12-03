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

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val database: BizChefsDatabase by lazy {
        BizChefsDatabase.getInstance(appContext)
    }

    val uiPreferences: UiPreferences by lazy {
        UiPreferences(appContext)
    }

    val cryptoBox: AndroidKeystoreCryptoBox by lazy {
        AndroidKeystoreCryptoBox()
    }

    val vaultPreferences: VaultPreferences by lazy {
        VaultPreferences(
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
