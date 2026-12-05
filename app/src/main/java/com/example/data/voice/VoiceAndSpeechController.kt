package com.example.data.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import com.example.domain.model.AppLanguage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

data class VoiceUiState(
    val isRecognitionAvailable: Boolean = false,
    val isListening: Boolean = false,
    val isTtsReady: Boolean = false,
    val lastError: String? = null
)

class VoiceAndSpeechController(private val context: Context) : TextToSpeech.OnInitListener {
    private val _state = MutableStateFlow(
        VoiceUiState(isRecognitionAvailable = SpeechRecognizer.isRecognitionAvailable(context))
    )
    val state: StateFlow<VoiceUiState> = _state.asStateFlow()

    private var tts: TextToSpeech? = null
    private var speechRecognizer: SpeechRecognizer? = null

    init {
        try {
            tts = TextToSpeech(context.applicationContext, this)
        } catch (_: Exception) {
            _state.value = _state.value.copy(isTtsReady = false)
        }
    }

    override fun onInit(status: Int) {
        _state.value = _state.value.copy(isTtsReady = status == TextToSpeech.SUCCESS)
    }

    fun speak(text: String, language: AppLanguage) {
        val engine = tts ?: return
        if (!_state.value.isTtsReady) return
        val locale = if (language == AppLanguage.ARABIC) Locale.forLanguageTag("ar") else Locale.US
        engine.language = locale
        val cleanText = text.replace(Regex("\\[.*?\\]"), "").trim()
        engine.speak(cleanText, TextToSpeech.QUEUE_FLUSH, null, "bizchefs_tts_${System.currentTimeMillis()}")
    }

    fun stopSpeaking() {
        tts?.stop()
    }

    fun startListening(
        language: AppLanguage,
        onResultText: (String) -> Unit,
        onErrorMsg: (String) -> Unit
    ) {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            _state.value = _state.value.copy(isRecognitionAvailable = false, isListening = false)
            onErrorMsg("Speech recognition service is not available on this device.")
            return
        }

        stopListening()
        val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
        speechRecognizer = recognizer

        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                _state.value = _state.value.copy(isListening = true, lastError = null)
            }

            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                _state.value = _state.value.copy(isListening = false)
            }

            override fun onError(error: Int) {
                _state.value = _state.value.copy(isListening = false)
                val msg = when (error) {
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission required."
                    SpeechRecognizer.ERROR_NO_MATCH -> "No speech recognized. Please try again."
                    SpeechRecognizer.ERROR_AUDIO -> "Audio recording error."
                    else -> "Voice input error (code $error)."
                }
                _state.value = _state.value.copy(lastError = msg)
                onErrorMsg(msg)
            }

            override fun onResults(results: Bundle?) {
                _state.value = _state.value.copy(isListening = false)
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val text = matches?.firstOrNull().orEmpty()
                if (text.isNotBlank()) {
                    onResultText(text)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (language == AppLanguage.ARABIC) "ar-SA" else "en-US")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        recognizer.startListening(intent)
    }

    fun stopListening() {
        try {
            speechRecognizer?.stopListening()
            speechRecognizer?.destroy()
        } catch (_: Exception) {
        } finally {
            speechRecognizer = null
            _state.value = _state.value.copy(isListening = false)
        }
    }

    fun release() {
        stopListening()
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
        }
        tts = null
    }
}
