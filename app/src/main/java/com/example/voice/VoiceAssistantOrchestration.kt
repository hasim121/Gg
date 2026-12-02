package com.example.voice

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.MayraApplication
import com.example.R
import com.example.brain.BrainResponseEvent
import com.example.brain.GeminiBrainEngine
import com.example.core.database.AuditLogRepository
import com.example.core.database.ConversationRepository
import com.example.core.settings.AssistantLanguage
import com.example.core.settings.PreferencesProvider
import com.example.rgb.RgbAssistantState
import com.example.rgb.RgbEdgeLightOverlayManager
import com.example.rgb.RgbEdgeStateCoordinator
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

enum class VoicePipelinePhase {
    IDLE,
    WAKE_LISTENING,
    WAKE_DETECTED,
    COMMAND_LISTENING,
    THINKING,
    SPEAKING,
    PAUSED,
    ERROR,
    STOPPED
}

data class VoiceAssistantUiState(
    val phase: VoicePipelinePhase = VoicePipelinePhase.IDLE,
    val foregroundServiceRunning: Boolean = false,
    val wakeWordActive: Boolean = false,
    val partialTranscript: String = "",
    val statusText: String = "Assistant standby",
    val activeConversationId: Long? = null
)

class WakeWordCoordinator(
    private val dspEngine: WakeWordDspEngine,
    private val speechEngine: SpeechRecognitionEngine,
    private val phraseMatcher: WakePhraseMatcher,
    private val preferencesStore: PreferencesProvider,
    mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate
) {
    private val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
    private var restartJob: Job? = null

    @Volatile
    private var isRecognizingWakeWindow = false

    @Volatile
    private var isPausedForCommand = false

    @Volatile
    private var activeCallback: ((String, String) -> Unit)? = null

    fun startAlwaysOnWakeWord(
        onWakeActivated: (matchedPhrase: String, trailingCommand: String) -> Unit
    ) {
        activeCallback = onWakeActivated
        isPausedForCommand = false
        isRecognizingWakeWindow = false
        startDspCycle()
    }

    private fun startDspCycle() {
        if (isPausedForCommand) return
        dspEngine.startMonitoring(
            sensitivityProvider = { cachedSensitivity },
            batteryAwareProvider = { cachedBatteryAware },
            onSpeechBurstDetected = {
                if (isPausedForCommand || isRecognizingWakeWindow) return@startMonitoring
                isRecognizingWakeWindow = true
                // AudioRecord was already closed by WakeWordDspEngine before this callback fires
                speechEngine.startListening(
                    language = cachedLanguage,
                    onPartial = { partial ->
                        val res = phraseMatcher.match(partial, cachedSensitivity)
                        if (res.matched) {
                            isRecognizingWakeWindow = false
                            isPausedForCommand = true
                            speechEngine.stopListening()
                            activeCallback?.invoke(res.matchedPhrase, res.trailingCommand)
                        }
                    },
                    onFinalResult = { finalText ->
                        isRecognizingWakeWindow = false
                        val res = phraseMatcher.match(finalText, cachedSensitivity)
                        if (res.matched) {
                            isPausedForCommand = true
                            activeCallback?.invoke(res.matchedPhrase, res.trailingCommand)
                        } else {
                            scheduleDspResume()
                        }
                    },
                    onError = {
                        isRecognizingWakeWindow = false
                        scheduleDspResume()
                    }
                )
            }
        )
    }

    private fun scheduleDspResume() {
        if (isPausedForCommand) return
        restartJob?.cancel()
        restartJob = scope.launch {
            delay(350L)
            if (!isPausedForCommand && !isRecognizingWakeWindow) {
                startDspCycle()
            }
        }
    }

    fun pauseForActiveCommand() {
        restartJob?.cancel()
        isPausedForCommand = true
        isRecognizingWakeWindow = false
        dspEngine.stopMonitoring()
    }

    fun stopAll() {
        restartJob?.cancel()
        isPausedForCommand = true
        isRecognizingWakeWindow = false
        activeCallback = null
        dspEngine.stopMonitoring()
        speechEngine.stopListening()
    }

    @Volatile
    var cachedSensitivity: Float = 0.65f
    @Volatile
    var cachedBatteryAware: Boolean = true
    @Volatile
    var cachedLanguage: AssistantLanguage = AssistantLanguage.AUTO
}

class VoiceConversationManager(
    private val speechEngine: SpeechRecognitionEngine,
    private val ttsEngine: MayraTextToSpeechEngine,
    private val wakeWordCoordinator: WakeWordCoordinator,
    private val brainEngine: GeminiBrainEngine,
    private val conversationRepository: ConversationRepository,
    private val preferencesStore: PreferencesProvider,
    private val auditLogRepository: AuditLogRepository,
    mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate
) {
    private val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
    private var activeTurnJob: Job? = null
    private var wakeActivationJob: Job? = null

    private val _state = MutableStateFlow(VoiceAssistantUiState())
    val state: StateFlow<VoiceAssistantUiState> = _state.asStateFlow()

    fun setForegroundServiceState(running: Boolean) {
        _state.value = _state.value.copy(foregroundServiceRunning = running)
    }

    fun startWakeWordMonitoring() {
        scope.launch {
            val prefs = preferencesStore.current()
            if (!prefs.microphoneEnabled || !prefs.wakeWordEnabled) {
                _state.value = _state.value.copy(wakeWordActive = false, statusText = "Wake word disabled")
                return@launch
            }
            wakeWordCoordinator.cachedSensitivity = prefs.wakeWordSensitivity
            wakeWordCoordinator.cachedBatteryAware = prefs.batteryAwareListening
            wakeWordCoordinator.cachedLanguage = prefs.preferredLanguage

            _state.value = _state.value.copy(
                phase = VoicePipelinePhase.WAKE_LISTENING,
                wakeWordActive = true,
                statusText = "Listening for \"Hey MAYRA\" / \"হে মায়রা\""
            )
            RgbEdgeStateCoordinator.updateAssistantState(RgbAssistantState.IDLE)

            wakeWordCoordinator.startAlwaysOnWakeWord { phrase, trailing ->
                onWakePhraseDetected(phrase, trailing)
            }
        }
    }

    /**
     * Full 12-step Hey MAYRA sequence:
     * Detect wake phrase -> RGB wake animation -> optional chime -> speak confirmation ->
     * wait for TTS completion -> listen for command -> Gemini + Tool execution -> speak reply -> continuous follow-up.
     */
    fun onWakePhraseDetected(phrase: String, trailingCommand: String = "") {
        ttsEngine.stopSpeaking()
        wakeWordCoordinator.pauseForActiveCommand()
        wakeActivationJob?.cancel()

        _state.value = _state.value.copy(
            phase = VoicePipelinePhase.WAKE_DETECTED,
            statusText = "Wake detected ($phrase)"
        )
        RgbEdgeStateCoordinator.updateAssistantState(RgbAssistantState.WAKE_DETECTED)

        wakeActivationJob = scope.launch {
            val prefs = preferencesStore.current()
            auditLogRepository.log("VOICE", "WAKE_DETECTED", "Phrase=$phrase", "SUCCESS")
            playActivationToneSafely()

            if (trailingCommand.isNotBlank()) {
                processRecognizedCommand(trailingCommand)
            } else if (prefs.voiceResponseEnabled) {
                val isBengali = phrase.any { it in '\u0980'..'\u09FF' } ||
                    prefs.preferredLanguage == AssistantLanguage.BENGALI
                val ackPhrase = if (isBengali) "হ্যাঁ, বলুন। আমি শুনছি।" else "Yes, I'm listening."
                _state.value = _state.value.copy(
                    phase = VoicePipelinePhase.SPEAKING,
                    statusText = ackPhrase
                )
                RgbEdgeStateCoordinator.updateAssistantState(RgbAssistantState.SPEAKING, 0.7f)
                ttsEngine.speak(ackPhrase) {
                    scope.launch {
                        if (_state.value.phase != VoicePipelinePhase.STOPPED && _state.value.phase != VoicePipelinePhase.PAUSED) {
                            listenForCommand()
                        }
                    }
                }
            } else {
                delay(180L)
                listenForCommand()
            }
        }
    }

    fun listenForCommand() {
        ttsEngine.stopSpeaking()
        wakeWordCoordinator.pauseForActiveCommand()

        scope.launch {
            val prefs = preferencesStore.current()
            if (!prefs.microphoneEnabled) {
                _state.value = _state.value.copy(
                    phase = VoicePipelinePhase.ERROR,
                    statusText = "Microphone is switched OFF in settings"
                )
                RgbEdgeStateCoordinator.updateAssistantState(RgbAssistantState.ERROR)
                return@launch
            }

            _state.value = _state.value.copy(
                phase = VoicePipelinePhase.COMMAND_LISTENING,
                partialTranscript = "",
                statusText = "Listening for command..."
            )
            RgbEdgeStateCoordinator.updateAssistantState(RgbAssistantState.LISTENING)

            speechEngine.startListening(
                language = prefs.preferredLanguage,
                onPartial = { partial ->
                    _state.value = _state.value.copy(partialTranscript = partial)
                },
                onFinalResult = { spoken ->
                    processRecognizedCommand(spoken)
                },
                onError = { err ->
                    _state.value = _state.value.copy(
                        phase = VoicePipelinePhase.ERROR,
                        statusText = err
                    )
                    RgbEdgeStateCoordinator.updateAssistantState(RgbAssistantState.ERROR)
                    scope.launch {
                        delay(1500L)
                        resumeStandbyIfEnabled()
                    }
                }
            )
        }
    }

    fun processRecognizedCommand(commandText: String) {
        activeTurnJob?.cancel()
        activeTurnJob = scope.launch {
            val prefs = preferencesStore.current()
            val convoId = ensureConversationId()
            _state.value = _state.value.copy(
                phase = VoicePipelinePhase.THINKING,
                partialTranscript = commandText,
                statusText = "MAYRA is thinking..."
            )
            RgbEdgeStateCoordinator.updateAssistantState(RgbAssistantState.THINKING)

            if (prefs.saveConversationHistory) {
                conversationRepository.addMessage(convoId, "user", commandText, isVoiceInput = true)
            }

            val history = conversationRepository.getMessagesOnce(convoId)
            var finalResponse: String? = null
            var failureMsg: String? = null

            brainEngine.respondStream(
                userMessage = commandText,
                history = history,
                screenContextAvailable = true
            ).collect { ev ->
                when (ev) {
                    is BrainResponseEvent.ToolStatus -> {
                        _state.value = _state.value.copy(statusText = ev.status)
                    }
                    is BrainResponseEvent.PartialText -> {
                        _state.value = _state.value.copy(partialTranscript = ev.fullTextSoFar)
                    }
                    is BrainResponseEvent.FinalText -> {
                        finalResponse = ev.text
                        if (prefs.saveConversationHistory) {
                            conversationRepository.addMessage(convoId, "model", ev.text, modelUsed = ev.modelUsed)
                        }
                    }
                    is BrainResponseEvent.Failure -> failureMsg = ev.message
                }
            }

            val finalText = finalResponse
            if (finalText != null) {
                if (prefs.voiceResponseEnabled) {
                    _state.value = _state.value.copy(
                        phase = VoicePipelinePhase.SPEAKING,
                        statusText = "Speaking response..."
                    )
                    RgbEdgeStateCoordinator.updateAssistantState(RgbAssistantState.SPEAKING, voicePulse = 0.85f)
                    ttsEngine.speak(finalText) {
                        scope.launch {
                            val latestPrefs = preferencesStore.current()
                            if (latestPrefs.continuousConversation &&
                                latestPrefs.microphoneEnabled &&
                                _state.value.phase != VoicePipelinePhase.STOPPED &&
                                _state.value.phase != VoicePipelinePhase.PAUSED
                            ) {
                                listenForCommand()
                            } else {
                                resumeStandbyIfEnabled()
                            }
                        }
                    }
                } else {
                    resumeStandbyIfEnabled()
                }
            } else {
                val errText = failureMsg ?: "No response received from Gemini."
                _state.value = _state.value.copy(
                    phase = VoicePipelinePhase.ERROR,
                    statusText = errText
                )
                RgbEdgeStateCoordinator.updateAssistantState(RgbAssistantState.ERROR)
                if (prefs.voiceResponseEnabled) {
                    ttsEngine.speak(errText) {
                        scope.launch { resumeStandbyIfEnabled() }
                    }
                } else {
                    delay(1800L)
                    resumeStandbyIfEnabled()
                }
            }
        }
    }

    fun pauseVoice() {
        wakeActivationJob?.cancel()
        speechEngine.stopListening()
        ttsEngine.pauseSpeaking()
        wakeWordCoordinator.pauseForActiveCommand()
        _state.value = _state.value.copy(phase = VoicePipelinePhase.PAUSED, statusText = "Voice paused")
        RgbEdgeStateCoordinator.updateAssistantState(RgbAssistantState.IDLE)
    }

    fun resumeVoice() {
        ttsEngine.resumeSpeaking()
        resumeStandbyIfEnabled()
    }

    fun stopListeningOnly() {
        wakeActivationJob?.cancel()
        activeTurnJob?.cancel()
        speechEngine.stopListening()
        ttsEngine.stopSpeaking()
        wakeWordCoordinator.stopAll()
        _state.value = _state.value.copy(
            phase = VoicePipelinePhase.STOPPED,
            wakeWordActive = false,
            statusText = "Stopped listening"
        )
        RgbEdgeStateCoordinator.updateAssistantState(RgbAssistantState.STOPPED)
    }

    private fun resumeStandbyIfEnabled() {
        scope.launch {
            val prefs = preferencesStore.current()
            if (prefs.wakeWordEnabled && prefs.microphoneEnabled) {
                startWakeWordMonitoring()
            } else {
                _state.value = _state.value.copy(
                    phase = VoicePipelinePhase.IDLE,
                    wakeWordActive = false,
                    statusText = "Assistant standby"
                )
                RgbEdgeStateCoordinator.updateAssistantState(RgbAssistantState.IDLE)
            }
        }
    }

    private suspend fun ensureConversationId(): Long {
        val current = _state.value.activeConversationId
        if (current != null) return current
        val created = conversationRepository.createConversation("Voice Assistant")
        _state.value = _state.value.copy(activeConversationId = created)
        return created
    }

    fun setActiveConversationId(id: Long) {
        _state.value = _state.value.copy(activeConversationId = id)
    }

    private fun playActivationToneSafely() {
        runCatching {
            val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 60)
            tg.startTone(ToneGenerator.TONE_PROP_BEEP, 110)
            scope.launch {
                delay(180L)
                runCatching { tg.release() }
            }
        }
    }
}

class MayraVoiceForegroundService : Service() {
    private var overlayManager: RgbEdgeLightOverlayManager? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        overlayManager = RgbEdgeLightOverlayManager(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val container = (application as? MayraApplication)?.container
        when (intent?.action) {
            ACTION_STOP_LISTENING -> {
                container?.voiceConversationManager?.stopListeningOnly()
                updateNotification("MAYRA Listening Paused", "Tap to resume or open MAYRA")
                return START_NOT_STICKY
            }
            ACTION_STOP_ASSISTANT -> {
                container?.voiceConversationManager?.stopListeningOnly()
                container?.voiceConversationManager?.setForegroundServiceState(false)
                overlayManager?.hideOverlay()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                val hasMicPerm = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
                if (!hasMicPerm) {
                    container?.voiceConversationManager?.setForegroundServiceState(false)
                    stopSelf()
                    return START_NOT_STICKY
                }
                startForegroundWithNotification()
                overlayManager?.showOverlayIfPermitted()
                container?.voiceConversationManager?.setForegroundServiceState(true)
                if (intent == null && container != null) {
                    // Sticky OS restart: verify user still has wake word enabled
                    serviceScope.launch {
                        val prefs = container.preferencesStore.current()
                        if (prefs.wakeWordEnabled && prefs.microphoneEnabled) {
                            container.voiceConversationManager.startWakeWordMonitoring()
                        } else {
                            container.voiceConversationManager.setForegroundServiceState(false)
                            stopForeground(STOP_FOREGROUND_REMOVE)
                            stopSelf()
                        }
                    }
                } else {
                    container?.voiceConversationManager?.startWakeWordMonitoring()
                }
            }
        }
        return START_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        val container = (application as? MayraApplication)?.container
        container?.voiceConversationManager?.stopListeningOnly()
        container?.voiceConversationManager?.setForegroundServiceState(false)
        overlayManager?.hideOverlay()
        stopSelf()
    }

    private fun startForegroundWithNotification() {
        ensureChannel()
        val notification = buildNotification("MAYRA Always-On Assistant", "Listening for \"Hey MAYRA\" / \"হে মায়রা\"")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(title: String, text: String) {
        val mgr = getSystemService(NotificationManager::class.java)
        mgr.notify(NOTIFICATION_ID, buildNotification(title, text))
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.voice_channel_name),
                NotificationManager.IMPORTANCE_LOW
            )
            mgr.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(title: String, text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stopListenIntent = PendingIntent.getService(
            this,
            10,
            Intent(this, MayraVoiceForegroundService::class.java).apply { action = ACTION_STOP_LISTENING },
            PendingIntent.FLAG_IMMUTABLE
        )
        val stopAllIntent = PendingIntent.getService(
            this,
            11,
            Intent(this, MayraVoiceForegroundService::class.java).apply { action = ACTION_STOP_ASSISTANT },
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.stop_listening), stopListenIntent)
            .addAction(0, getString(R.string.stop_assistant), stopAllIntent)
            .build()
    }

    override fun onDestroy() {
        overlayManager?.hideOverlay()
        (application as? MayraApplication)?.container?.voiceConversationManager?.setForegroundServiceState(false)
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "mayra_voice_fgs_channel"
        const val NOTIFICATION_ID = 2001
        const val ACTION_START_ALWAYS_ON = "com.example.voice.START_ALWAYS_ON"
        const val ACTION_STOP_LISTENING = "com.example.voice.STOP_LISTENING"
        const val ACTION_STOP_ASSISTANT = "com.example.voice.STOP_ASSISTANT"

        fun start(context: Context) {
            val intent = Intent(context, MayraVoiceForegroundService::class.java).apply {
                action = ACTION_START_ALWAYS_ON
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, MayraVoiceForegroundService::class.java).apply {
                action = ACTION_STOP_ASSISTANT
            }
            runCatching { context.startService(intent) }
        }
    }
}

class MayraVoiceInteractionService : VoiceInteractionService()

class MayraVoiceInteractionSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession {
        return object : VoiceInteractionSession(this) {
            override fun onHandleAssist(state: AssistState) {
                super.onHandleAssist(state)
                val launch = Intent(context, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    putExtra("from_voice_assist", true)
                }
                context.startActivity(launch)
            }
        }
    }
}
