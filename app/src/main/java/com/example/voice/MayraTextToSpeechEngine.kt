package com.example.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.example.brain.GeminiApiService
import com.example.core.security.SecureApiKeyStore
import com.example.core.settings.AssistantLanguage
import com.example.core.settings.MayraPreferencesStore
import com.example.core.settings.TtsEngineMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.UUID

data class TtsStatusState(
    val isSpeaking: Boolean = false,
    val isPaused: Boolean = false,
    val systemTtsReady: Boolean = false,
    val bengaliPackAvailable: Boolean = false,
    val englishPackAvailable: Boolean = false,
    val availableSystemVoices: List<String> = emptyList(),
    val activeEngineLabel: String = "Initializing...",
    val lastCompletedUtteranceId: String? = null,
    val lastDiagnostic: String = "Ready"
)

data class TtsEngineCapabilities(
    val ready: Boolean,
    val bengaliAvailable: Boolean,
    val englishAvailable: Boolean,
    val voices: List<String>,
    val diagnostic: String
)

interface AndroidTextToSpeechAdapter {
    suspend fun ensureInitialized(timeoutMs: Long = 4000L): TtsEngineCapabilities
    fun setCallbacks(
        onStart: (utteranceId: String) -> Unit,
        onDone: (utteranceId: String) -> Unit,
        onError: (utteranceId: String, code: Int) -> Unit
    )
    fun speakUtterance(
        text: String,
        targetLocale: Locale,
        preferredVoiceName: String,
        speed: Float,
        pitch: Float,
        utteranceId: String
    ): Boolean
    fun stop()
    fun shutdown()
}

class DefaultAndroidTextToSpeechAdapter(
    private val context: Context?
) : AndroidTextToSpeechAdapter {
    private var androidTts: TextToSpeech? = null
    private var initDeferred: CompletableDeferred<TtsEngineCapabilities>? = null
    private var onStartCb: ((String) -> Unit)? = null
    private var onDoneCb: ((String) -> Unit)? = null
    private var onErrorCb: ((String, Int) -> Unit)? = null

    override fun setCallbacks(
        onStart: (String) -> Unit,
        onDone: (String) -> Unit,
        onError: (String, Int) -> Unit
    ) {
        onStartCb = onStart
        onDoneCb = onDone
        onErrorCb = onError
    }

    override suspend fun ensureInitialized(timeoutMs: Long): TtsEngineCapabilities {
        val appCtx = context?.applicationContext
            ?: return TtsEngineCapabilities(false, false, false, emptyList(), "Context unavailable")
        val existing = initDeferred
        if (existing != null && existing.isCompleted) {
            return existing.await()
        }
        val deferred = existing ?: CompletableDeferred<TtsEngineCapabilities>().also { d ->
            initDeferred = d
            runCatching {
                androidTts = TextToSpeech(appCtx) { result ->
                    if (result == TextToSpeech.SUCCESS) {
                        val tts = androidTts
                        if (tts == null) {
                            d.complete(TtsEngineCapabilities(false, false, false, emptyList(), "TTS instance null"))
                            return@TextToSpeech
                        }
                        tts.setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build()
                        )
                        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) {
                                utteranceId?.let { onStartCb?.invoke(it) }
                            }

                            override fun onDone(utteranceId: String?) {
                                utteranceId?.let { onDoneCb?.invoke(it) }
                            }

                            @Deprecated("Deprecated in Java")
                            override fun onError(utteranceId: String?) {
                                onErrorCb?.invoke(utteranceId.orEmpty(), -1)
                            }

                            override fun onError(utteranceId: String?, errorCode: Int) {
                                onErrorCb?.invoke(utteranceId.orEmpty(), errorCode)
                            }

                            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                                if (!interrupted && utteranceId != null) {
                                    onDoneCb?.invoke(utteranceId)
                                }
                            }
                        })

                        val bnBd = tts.isLanguageAvailable(Locale.forLanguageTag("bn-BD")) >= TextToSpeech.LANG_AVAILABLE
                        val bnIn = tts.isLanguageAvailable(Locale.forLanguageTag("bn-IN")) >= TextToSpeech.LANG_AVAILABLE
                        val enUs = tts.isLanguageAvailable(Locale.US) >= TextToSpeech.LANG_AVAILABLE
                        val enGb = tts.isLanguageAvailable(Locale.UK) >= TextToSpeech.LANG_AVAILABLE
                        val voices = runCatching {
                            tts.voices?.mapNotNull { v ->
                                if (v.locale.language == "bn" || v.locale.language == "en") v.name else null
                            }?.sorted()?.take(30).orEmpty()
                        }.getOrDefault(emptyList())

                        val bnReady = bnBd || bnIn
                        val enReady = enUs || enGb
                        val diag = when {
                            bnReady && enReady -> "Bengali & English TTS ready"
                            enReady -> "English ready (offline Bengali pack missing; Gemini TTS / fallback available)"
                            bnReady -> "Bengali ready (English pack missing)"
                            else -> "TTS engine connected without bn/en voice packs"
                        }
                        d.complete(TtsEngineCapabilities(true, bnReady, enReady, voices, diag))
                    } else {
                        d.complete(TtsEngineCapabilities(false, false, false, emptyList(), "System TTS engine failed (status=$result)"))
                    }
                }
            }.onFailure { err ->
                d.complete(TtsEngineCapabilities(false, false, false, emptyList(), "TTS init exception: ${err.localizedMessage}"))
            }
        }

        return withTimeoutOrNull(timeoutMs) { deferred.await() }
            ?: TtsEngineCapabilities(false, false, false, emptyList(), "System TTS initialization timed out")
    }

    override fun speakUtterance(
        text: String,
        targetLocale: Locale,
        preferredVoiceName: String,
        speed: Float,
        pitch: Float,
        utteranceId: String
    ): Boolean {
        val tts = androidTts ?: return false
        val chosenLocale = selectBestLocale(tts, targetLocale)
        if (chosenLocale != null) {
            tts.language = chosenLocale
        }
        if (preferredVoiceName.isNotBlank()) {
            tts.voices?.firstOrNull { it.name == preferredVoiceName }?.let { v ->
                if (chosenLocale == null || v.locale.language == chosenLocale.language) {
                    tts.voice = v
                }
            }
        }
        tts.setSpeechRate(speed.coerceIn(0.5f, 2.0f))
        tts.setPitch(pitch.coerceIn(0.5f, 2.0f))

        val params = Bundle().apply {
            putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, utteranceId)
        }
        val code = runCatching {
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
        }.getOrDefault(TextToSpeech.ERROR)
        return code == TextToSpeech.SUCCESS
    }

    private fun selectBestLocale(tts: TextToSpeech, target: Locale): Locale? {
        val candidates = if (target.language == "bn") {
            listOf(target, Locale.forLanguageTag("bn-BD"), Locale.forLanguageTag("bn-IN"), Locale.US, Locale.UK)
        } else {
            listOf(target, Locale.US, Locale.UK, Locale.ENGLISH)
        }
        return candidates.firstOrNull { loc ->
            runCatching { tts.isLanguageAvailable(loc) >= TextToSpeech.LANG_AVAILABLE }.getOrDefault(false)
        }
    }

    override fun stop() {
        runCatching { androidTts?.stop() }
    }

    override fun shutdown() {
        runCatching {
            androidTts?.stop()
            androidTts?.shutdown()
        }
        androidTts = null
        initDeferred = null
    }
}

/**
 * Dual-engine TTS: supports neural speech via `gemini-3.8-flash-tts` AND
 * on-device Android TextToSpeech with awaited initialization, guaranteed utterance callbacks,
 * Bengali/English auto-detection, Pause/Resume/Stop, and barge-in interruption.
 */
class MayraTextToSpeechEngine(
    private val context: Context?,
    private val apiService: GeminiApiService,
    private val keyStore: com.example.core.security.ApiKeyProvider,
    private val preferencesStore: com.example.core.settings.PreferencesProvider,
    private val audioSessionManager: AudioSessionManager = AudioSessionManager(context),
    private val ttsAdapter: AndroidTextToSpeechAdapter = DefaultAndroidTextToSpeechAdapter(context),
    mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate
) {
    private val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
    private var activeSpeakJob: Job? = null
    private var utteranceWatchdogJob: Job? = null
    private var activeAudioTrack: AudioTrack? = null
    private val pendingQueue = ArrayDeque<String>()

    private val _status = MutableStateFlow(TtsStatusState())
    val status: StateFlow<TtsStatusState> = _status.asStateFlow()

    @Volatile
    private var currentUtteranceId: String? = null
    @Volatile
    private var onPlaybackCompleteCallback: (() -> Unit)? = null

    init {
        ttsAdapter.setCallbacks(
            onStart = { id ->
                if (id == currentUtteranceId) {
                    _status.value = _status.value.copy(isSpeaking = true)
                }
            },
            onDone = { id ->
                scope.launch {
                    if (id == currentUtteranceId) {
                        utteranceWatchdogJob?.cancel()
                        currentUtteranceId = null
                        _status.value = _status.value.copy(lastCompletedUtteranceId = id)
                        handleSentenceFinished()
                    }
                }
            },
            onError = { id, errCode ->
                scope.launch {
                    if (id == currentUtteranceId || currentUtteranceId != null) {
                        utteranceWatchdogJob?.cancel()
                        currentUtteranceId = null
                        _status.value = _status.value.copy(
                            lastDiagnostic = "Android TTS utterance error (code=$errCode)"
                        )
                        handleSentenceFinished()
                    }
                }
            }
        )
    }

    fun initializeLazily() {
        scope.launch { ensureSystemTtsReady() }
    }

    suspend fun ensureSystemTtsReady(): TtsEngineCapabilities {
        val caps = ttsAdapter.ensureInitialized()
        _status.value = _status.value.copy(
            systemTtsReady = caps.ready,
            bengaliPackAvailable = caps.bengaliAvailable,
            englishPackAvailable = caps.englishAvailable,
            availableSystemVoices = caps.voices,
            activeEngineLabel = if (caps.ready) "Gemini 3.8 Flash TTS + System TTS" else "Gemini 3.8 Flash TTS",
            lastDiagnostic = caps.diagnostic
        )
        return caps
    }

    fun speak(text: String, onComplete: (() -> Unit)? = null) {
        val clean = text.trim()
        if (clean.isEmpty()) {
            onComplete?.invoke()
            return
        }

        // Stop any active speech before starting new utterance, without discarding the new callback
        interruptCurrentPlaybackInternal(invokeOldCallback = false)
        onPlaybackCompleteCallback = onComplete
        val sentences = splitIntoSentences(clean)
        pendingQueue.clear()
        pendingQueue.addAll(sentences)

        activeSpeakJob = scope.launch {
            val prefs = preferencesStore.current()
            if (!prefs.voiceResponseEnabled) {
                pendingQueue.clear()
                finishPlaybackSuccessfully("Voice responses disabled in settings")
                return@launch
            }
            ensureSystemTtsReady()
            audioSessionManager.acquireForOwner(AudioOwner.TTS_SPEAKING) {
                stopSpeaking()
            }
            playNextSentence()
        }
    }

    fun pauseSpeaking() {
        utteranceWatchdogJob?.cancel()
        currentUtteranceId = null
        _status.value = _status.value.copy(isPaused = true, isSpeaking = false, lastDiagnostic = "Speech paused")
        ttsAdapter.stop()
        runCatching { activeAudioTrack?.pause() }
    }

    fun resumeSpeaking() {
        if (!_status.value.isPaused) return
        _status.value = _status.value.copy(isPaused = false, lastDiagnostic = "Resuming speech")
        activeSpeakJob = scope.launch {
            audioSessionManager.acquireForOwner(AudioOwner.TTS_SPEAKING) { stopSpeaking() }
            playNextSentence()
        }
    }

    fun stopSpeaking() {
        interruptCurrentPlaybackInternal(invokeOldCallback = false)
        audioSessionManager.releaseOwner(AudioOwner.TTS_SPEAKING)
        _status.value = _status.value.copy(isSpeaking = false, isPaused = false, lastDiagnostic = "Speech stopped")
    }

    fun shutdown() {
        stopSpeaking()
        ttsAdapter.shutdown()
    }

    private fun interruptCurrentPlaybackInternal(invokeOldCallback: Boolean) {
        activeSpeakJob?.cancel()
        activeSpeakJob = null
        utteranceWatchdogJob?.cancel()
        utteranceWatchdogJob = null
        currentUtteranceId = null
        pendingQueue.clear()
        ttsAdapter.stop()
        runCatching {
            activeAudioTrack?.pause()
            activeAudioTrack?.flush()
            activeAudioTrack?.release()
        }
        activeAudioTrack = null
        val oldCb = onPlaybackCompleteCallback
        onPlaybackCompleteCallback = null
        if (invokeOldCallback) oldCb?.invoke()
    }

    private suspend fun playNextSentence() {
        if (_status.value.isPaused) return
        val next = pendingQueue.removeFirstOrNull()
        if (next == null) {
            finishPlaybackSuccessfully("Utterance playback completed")
            return
        }

        val prefs = preferencesStore.current()
        val apiKey = keyStore.getActiveApiKey()

        val tryCloudTts = !apiKey.isNullOrBlank() && (
            prefs.ttsEngineMode == TtsEngineMode.GEMINI_3_8_FLASH_TTS ||
                prefs.ttsEngineMode == TtsEngineMode.HYBRID_GEMINI_AND_SYSTEM
            )

        if (tryCloudTts && apiKey != null) {
            _status.value = _status.value.copy(
                isSpeaking = true,
                activeEngineLabel = "gemini-3.8-flash-tts"
            )
            val res = apiService.synthesizeSpeechWithGeminiTts(
                apiKey = apiKey,
                text = next,
                voiceName = prefs.geminiTtsVoiceName
            )
            if (res.isSuccess) {
                val audio = res.getOrThrow()
                val played = playPcmAudio(audio.audioBytes, audio.sampleRateHz)
                if (played) {
                    val id = "cloud-${UUID.randomUUID()}"
                    _status.value = _status.value.copy(lastCompletedUtteranceId = id)
                    handleSentenceFinished()
                    return
                }
            }
            if (prefs.ttsEngineMode == TtsEngineMode.GEMINI_3_8_FLASH_TTS) {
                _status.value = _status.value.copy(
                    lastDiagnostic = "Gemini TTS failed (${res.exceptionOrNull()?.message}); falling back to System TTS"
                )
            }
        }

        speakWithAndroidTts(next)
    }

    private suspend fun speakWithAndroidTts(sentence: String) {
        val caps = if (_status.value.systemTtsReady) null else ensureSystemTtsReady()
        if (caps != null && !caps.ready) {
            _status.value = _status.value.copy(
                lastDiagnostic = caps.diagnostic.ifBlank { "No active TTS engine available" }
            )
            handleSentenceFinished()
            return
        }

        val prefs = preferencesStore.current()
        val containsBengali = sentence.any { it in '\u0980'..'\u09FF' }
        val targetLocale = when {
            containsBengali -> Locale.forLanguageTag("bn-BD")
            prefs.preferredLanguage == AssistantLanguage.BENGALI -> Locale.forLanguageTag("bn-BD")
            else -> Locale.US
        }

        val uttId = "mayra-${UUID.randomUUID()}"
        currentUtteranceId = uttId
        _status.value = _status.value.copy(
            isSpeaking = true,
            activeEngineLabel = "Android TTS (${targetLocale.language})",
            lastDiagnostic = "Speaking (${targetLocale.toLanguageTag()})"
        )

        val queued = ttsAdapter.speakUtterance(
            text = sentence,
            targetLocale = targetLocale,
            preferredVoiceName = prefs.systemTtsVoiceName,
            speed = prefs.ttsSpeed,
            pitch = prefs.ttsPitch,
            utteranceId = uttId
        )

        if (!queued) {
            currentUtteranceId = null
            _status.value = _status.value.copy(lastDiagnostic = "Android TextToSpeech.speak() returned ERROR")
            handleSentenceFinished()
            return
        }

        // Watchdog guarantees callback never permanently hangs if an OEM TTS engine drops onDone
        utteranceWatchdogJob?.cancel()
        utteranceWatchdogJob = scope.launch {
            val maxWaitMs = (sentence.length * 140L).coerceIn(5000L, 28000L)
            delay(maxWaitMs)
            if (currentUtteranceId == uttId) {
                currentUtteranceId = null
                _status.value = _status.value.copy(lastDiagnostic = "TTS utterance watchdog recovered")
                handleSentenceFinished()
            }
        }
    }

    private suspend fun playPcmAudio(pcmBytes: ByteArray, sampleRate: Int): Boolean = withContext(Dispatchers.IO) {
        if (pcmBytes.isEmpty()) return@withContext false
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull() ?: return@withContext false

        if (track.state != AudioTrack.STATE_INITIALIZED) {
            runCatching { track.release() }
            return@withContext false
        }

        activeAudioTrack = track
        val ok = runCatching {
            track.play()
            var offset = 0
            while (offset < pcmBytes.size && !_status.value.isPaused) {
                val chunk = minOf(4096, pcmBytes.size - offset)
                val written = track.write(pcmBytes, offset, chunk)
                if (written <= 0) break
                offset += written
            }
            // Wait briefly for buffered hardware frames to drain cleanly
            val drainMs = ((minBuf / 2.0) / sampleRate.coerceAtLeast(8000) * 1000.0).toLong().coerceIn(80L, 450L)
            delay(drainMs)
            track.stop()
            track.release()
            true
        }.getOrDefault(false)
        activeAudioTrack = null
        ok
    }

    private suspend fun handleSentenceFinished() {
        if (_status.value.isPaused) return
        playNextSentence()
    }

    private fun finishPlaybackSuccessfully(diagnostic: String) {
        audioSessionManager.releaseOwner(AudioOwner.TTS_SPEAKING)
        _status.value = _status.value.copy(isSpeaking = false, isPaused = false, lastDiagnostic = diagnostic)
        val cb = onPlaybackCompleteCallback
        onPlaybackCompleteCallback = null
        cb?.invoke()
    }

    private fun splitIntoSentences(text: String): List<String> {
        return text.split(Regex("""(?<=[.!?।])\s+|\n+"""))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .ifEmpty { listOf(text) }
    }
}
