package com.example.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.example.core.settings.AssistantLanguage
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

data class SpeechRecognitionState(
    val isListening: Boolean = false,
    val isAvailable: Boolean = true,
    val partialText: String = "",
    val rmsDb: Float = 0f,
    val lastError: String? = null
)

interface SpeechRecognizerBackend {
    fun isAvailable(): Boolean
    fun start(
        languageTag: String,
        onReady: () -> Unit,
        onRms: (Float) -> Unit,
        onPartial: (String) -> Unit,
        onResult: (String) -> Unit,
        onError: (code: Int, message: String) -> Unit
    )
    fun stop()
    fun destroy()
}

class AndroidSpeechRecognizerBackend(private val context: Context?) : SpeechRecognizerBackend {
    private var mainHandler: Handler? = null
    private var recognizer: SpeechRecognizer? = null
    private val sessionCounter = AtomicLong(0L)

    private fun postMain(block: () -> Unit) {
        val handler = mainHandler ?: runCatching { Handler(Looper.getMainLooper()) }.getOrNull()?.also { mainHandler = it }
        if (handler != null) handler.post(block) else block()
    }

    override fun isAvailable(): Boolean {
        val ctx = context ?: return false
        return runCatching { SpeechRecognizer.isRecognitionAvailable(ctx) }.getOrDefault(false)
    }

    override fun start(
        languageTag: String,
        onReady: () -> Unit,
        onRms: (Float) -> Unit,
        onPartial: (String) -> Unit,
        onResult: (String) -> Unit,
        onError: (Int, String) -> Unit
    ) {
        val myToken = sessionCounter.incrementAndGet()
        postMain {
            if (myToken != sessionCounter.get()) return@postMain
            val ctx = context
            if (ctx == null || !isAvailable()) {
                onError(SpeechRecognizer.ERROR_CLIENT, "Android Speech Recognition service is unavailable on this device.")
                return@postMain
            }

            destroyInternal()
            val sr = runCatching { SpeechRecognizer.createSpeechRecognizer(ctx.applicationContext) }.getOrNull()
            if (sr == null) {
                onError(SpeechRecognizer.ERROR_CLIENT, "Failed to initialize SpeechRecognizer.")
                return@postMain
            }

            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    if (myToken == sessionCounter.get()) onReady()
                }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {
                    if (myToken == sessionCounter.get()) onRms(rmsdB)
                }
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onError(error: Int) {
                    if (myToken == sessionCounter.get()) {
                        onError(error, mapSpeechError(error))
                    }
                }
                override fun onResults(results: Bundle?) {
                    if (myToken != sessionCounter.get()) return
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val best = matches?.firstOrNull()?.trim().orEmpty()
                    if (best.isNotEmpty()) onResult(best)
                    else onError(SpeechRecognizer.ERROR_NO_MATCH, "No speech detected.")
                }
                override fun onPartialResults(partialResults: Bundle?) {
                    if (myToken != sessionCounter.get()) return
                    val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.trim().orEmpty()
                    if (partial.isNotEmpty()) onPartial(partial)
                }
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, languageTag)
            }

            recognizer = sr
            runCatching { sr.startListening(intent) }.onFailure { err ->
                onError(SpeechRecognizer.ERROR_CLIENT, err.localizedMessage ?: "Failed to start listening")
            }
        }
    }

    override fun stop() {
        sessionCounter.incrementAndGet()
        postMain { runCatching { recognizer?.stopListening() } }
    }

    override fun destroy() {
        sessionCounter.incrementAndGet()
        postMain { destroyInternal() }
    }

    private fun destroyInternal() {
        runCatching {
            recognizer?.cancel()
            recognizer?.destroy()
        }
        recognizer = null
    }

    companion object {
        fun mapSpeechError(code: Int): String = when (code) {
            SpeechRecognizer.ERROR_AUDIO -> "Audio recording error (microphone busy or unavailable)"
            SpeechRecognizer.ERROR_CLIENT -> "Speech client cancelled"
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission not granted"
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network speech error"
            SpeechRecognizer.ERROR_NO_MATCH -> "Didn't catch that"
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Recognizer busy"
            SpeechRecognizer.ERROR_SERVER -> "Speech server unavailable"
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Speech timed out"
            else -> "Speech recognition error ($code)"
        }
    }
}

class SpeechRecognitionEngine(
    private val context: Context?,
    private val audioSessionManager: AudioSessionManager = AudioSessionManager(context),
    private val backend: SpeechRecognizerBackend = AndroidSpeechRecognizerBackend(context),
    mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate
) {
    private val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
    private val _state = MutableStateFlow(SpeechRecognitionState(isAvailable = backend.isAvailable()))
    val state: StateFlow<SpeechRecognitionState> = _state.asStateFlow()

    fun checkAvailability(): Boolean {
        val available = backend.isAvailable()
        _state.value = _state.value.copy(isAvailable = available)
        return available
    }

    fun startListening(
        language: AssistantLanguage,
        onPartial: (String) -> Unit = {},
        onFinalResult: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        startListeningAttempt(language, attempt = 0, onPartial, onFinalResult, onError)
    }

    private fun startListeningAttempt(
        language: AssistantLanguage,
        attempt: Int,
        onPartial: (String) -> Unit,
        onFinalResult: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        val langTag = when (language) {
            AssistantLanguage.BENGALI -> "bn-BD"
            AssistantLanguage.ENGLISH -> "en-US"
            AssistantLanguage.AUTO -> "bn-BD"
        }
        audioSessionManager.acquireForOwner(AudioOwner.SPEECH_RECOGNIZER)

        backend.start(
            languageTag = langTag,
            onReady = {
                _state.value = _state.value.copy(isListening = true, lastError = null, partialText = "")
            },
            onRms = { rms ->
                _state.value = _state.value.copy(rmsDb = rms)
            },
            onPartial = { partial ->
                _state.value = _state.value.copy(partialText = partial)
                onPartial(partial)
            },
            onResult = { finalText ->
                _state.value = _state.value.copy(isListening = false, partialText = finalText)
                audioSessionManager.releaseOwner(AudioOwner.SPEECH_RECOGNIZER)
                onFinalResult(finalText)
            },
            onError = { code, msg ->
                if ((code == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || code == SpeechRecognizer.ERROR_AUDIO) && attempt == 0) {
                    scope.launch {
                        backend.destroy()
                        delay(260L)
                        startListeningAttempt(language, attempt = 1, onPartial, onFinalResult, onError)
                    }
                } else {
                    _state.value = _state.value.copy(isListening = false, lastError = msg)
                    audioSessionManager.releaseOwner(AudioOwner.SPEECH_RECOGNIZER)
                    onError(msg)
                }
            }
        )
    }

    fun stopListening() {
        backend.stop()
        audioSessionManager.releaseOwner(AudioOwner.SPEECH_RECOGNIZER)
        _state.value = _state.value.copy(isListening = false)
    }

    fun destroy() {
        backend.destroy()
        audioSessionManager.releaseOwner(AudioOwner.SPEECH_RECOGNIZER)
        _state.value = _state.value.copy(isListening = false)
    }
}
