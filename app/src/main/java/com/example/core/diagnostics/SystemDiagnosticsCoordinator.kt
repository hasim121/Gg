package com.example.core.diagnostics

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.example.brain.GeminiApiService
import com.example.brain.GeminiAuthResult
import com.example.brain.ToolDispatcher
import com.example.brain.ToolRegistry
import com.example.core.security.SecureApiKeyStore
import com.example.core.settings.MayraPreferencesStore
import com.example.device.ApplicationDiscoveryEngine
import com.example.privilege.root.RootAuthorizationState
import com.example.privilege.root.RootExecutionEngine
import com.example.privilege.root.RootSessionManager
import com.example.privilege.shizuku.ShizukuBinderManager
import com.example.screen.AccessibilityBridge
import com.example.screen.ScreenCaptureController
import com.example.voice.AudioSessionManager
import com.example.voice.MayraTextToSpeechEngine
import com.example.voice.SpeechRecognitionEngine
import com.example.voice.VoiceConversationManager
import com.example.voice.WakeWordDspEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class DiagnosticStatus(val label: String) {
    WORKING("WORKING"),
    NOT_AVAILABLE("NOT AVAILABLE"),
    NOT_AUTHORIZED("NOT AUTHORIZED"),
    ERROR("ERROR"),
    NOT_TESTED("NOT TESTED")
}

data class DiagnosticComponentReport(
    val id: String,
    val name: String,
    val status: DiagnosticStatus,
    val message: String,
    val timestampMs: Long
)

data class SystemDiagnosticSnapshot(
    val isRunning: Boolean = false,
    val lastFullRunAtMs: Long = 0L,
    val components: List<DiagnosticComponentReport> = emptyList()
)

class SystemDiagnosticsCoordinator(
    private val context: Context,
    private val keyStore: SecureApiKeyStore,
    private val geminiApiService: GeminiApiService,
    private val preferencesStore: MayraPreferencesStore,
    private val ttsEngine: MayraTextToSpeechEngine,
    private val speechEngine: SpeechRecognitionEngine,
    private val wakeDspEngine: WakeWordDspEngine,
    private val voiceManager: VoiceConversationManager,
    private val audioSessionManager: AudioSessionManager,
    private val rootSessionManager: RootSessionManager,
    private val rootEngine: RootExecutionEngine,
    private val shizukuBinderManager: ShizukuBinderManager,
    private val toolRegistry: ToolRegistry,
    private val toolDispatcher: ToolDispatcher,
    private val appDiscovery: ApplicationDiscoveryEngine,
    private val screenCaptureController: ScreenCaptureController
) {
    private val _snapshot = MutableStateFlow(SystemDiagnosticSnapshot())
    val snapshot: StateFlow<SystemDiagnosticSnapshot> = _snapshot.asStateFlow()

    suspend fun runFullDiagnostic(testGeminiNetwork: Boolean = true): SystemDiagnosticSnapshot {
        val start = System.currentTimeMillis()
        _snapshot.value = _snapshot.value.copy(isRunning = true)
        val reports = mutableListOf<DiagnosticComponentReport>()

        // 1. Gemini API
        val activeKey = keyStore.getActiveApiKey()
        val apiReport = if (activeKey.isNullOrBlank()) {
            DiagnosticComponentReport(
                id = "gemini_api",
                name = "Gemini API",
                status = DiagnosticStatus.NOT_AUTHORIZED,
                message = "No active Gemini API key configured in Settings.",
                timestampMs = System.currentTimeMillis()
            )
        } else if (!testGeminiNetwork) {
            DiagnosticComponentReport(
                id = "gemini_api",
                name = "Gemini API",
                status = DiagnosticStatus.NOT_TESTED,
                message = "Encrypted key saved; live network probe skipped.",
                timestampMs = System.currentTimeMillis()
            )
        } else {
            val res = geminiApiService.verifyKeyAndFetchModels(activeKey)
            val status = when (res) {
                is GeminiAuthResult.Valid -> DiagnosticStatus.WORKING
                is GeminiAuthResult.EmptyKey,
                is GeminiAuthResult.InvalidCredentials,
                is GeminiAuthResult.PermissionRestricted -> DiagnosticStatus.NOT_AUTHORIZED
                else -> DiagnosticStatus.ERROR
            }
            DiagnosticComponentReport(
                id = "gemini_api",
                name = "Gemini API",
                status = status,
                message = geminiApiService.describeAuthResult(res),
                timestampMs = System.currentTimeMillis()
            )
        }
        reports.add(apiReport)

        // 2. Gemini Response Engine
        val selectedModel = keyStore.getSelectedModel()
        val modelIncompatible = selectedModel.contains("tts", ignoreCase = true) || selectedModel.contains("live", ignoreCase = true)
        reports.add(
            DiagnosticComponentReport(
                id = "gemini_engine",
                name = "Gemini Response Engine",
                status = when {
                    modelIncompatible -> DiagnosticStatus.ERROR
                    activeKey.isNullOrBlank() -> DiagnosticStatus.NOT_AUTHORIZED
                    apiReport.status == DiagnosticStatus.ERROR -> DiagnosticStatus.ERROR
                    else -> DiagnosticStatus.WORKING
                },
                message = when {
                    modelIncompatible -> "Selected model '$selectedModel' is audio-only; select gemini-2.5-flash or gemini-2.5-pro for chat."
                    activeKey.isNullOrBlank() -> "Cloud AI waiting for API key; local device fast-intents active."
                    else -> "SSE streaming & Tool-Call orchestration ready (model: $selectedModel)."
                },
                timestampMs = System.currentTimeMillis()
            )
        )

        // 3. Text-to-Speech
        val ttsCaps = ttsEngine.ensureSystemTtsReady()
        val ttsStatusState = ttsEngine.status.value
        reports.add(
            DiagnosticComponentReport(
                id = "tts",
                name = "Text-to-Speech",
                status = when {
                    ttsCaps.ready -> DiagnosticStatus.WORKING
                    !activeKey.isNullOrBlank() -> DiagnosticStatus.WORKING
                    else -> DiagnosticStatus.NOT_AVAILABLE
                },
                message = "${ttsCaps.diagnostic} | Active=${ttsStatusState.activeEngineLabel}",
                timestampMs = System.currentTimeMillis()
            )
        )

        // 4. Speech Recognition
        val speechOk = speechEngine.checkAvailability()
        val speechErr = speechEngine.state.value.lastError
        reports.add(
            DiagnosticComponentReport(
                id = "speech_recognition",
                name = "Speech Recognition",
                status = if (speechOk) DiagnosticStatus.WORKING else DiagnosticStatus.NOT_AVAILABLE,
                message = if (speechOk) {
                    "SpeechRecognizer service available${if (speechErr != null) " (last note: $speechErr)" else ""}"
                } else {
                    "No Android SpeechRecognizer service installed on device."
                },
                timestampMs = System.currentTimeMillis()
            )
        )

        // 5. Microphone
        val micGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val prefs = preferencesStore.current()
        reports.add(
            DiagnosticComponentReport(
                id = "microphone",
                name = "Microphone",
                status = when {
                    !micGranted -> DiagnosticStatus.NOT_AUTHORIZED
                    !prefs.microphoneEnabled -> DiagnosticStatus.ERROR
                    else -> DiagnosticStatus.WORKING
                },
                message = when {
                    !micGranted -> "RECORD_AUDIO runtime permission denied."
                    !prefs.microphoneEnabled -> "Microphone master switch is turned OFF in MAYRA settings."
                    else -> "RECORD_AUDIO granted and Microphone switch ON."
                },
                timestampMs = System.currentTimeMillis()
            )
        )

        // 6. Wake Word Detection
        val wakeErr = wakeDspEngine.lastError.value
        val voiceState = voiceManager.state.value
        reports.add(
            DiagnosticComponentReport(
                id = "wake_word",
                name = "Wake Word Detection",
                status = when {
                    !micGranted -> DiagnosticStatus.NOT_AUTHORIZED
                    wakeErr != null && wakeErr.isNotBlank() -> DiagnosticStatus.ERROR
                    prefs.wakeWordEnabled && (wakeDspEngine.isMonitoring.value || voiceState.wakeWordActive) -> DiagnosticStatus.WORKING
                    else -> DiagnosticStatus.NOT_TESTED
                },
                message = when {
                    !micGranted -> "Requires RECORD_AUDIO permission."
                    wakeErr != null -> wakeErr
                    prefs.wakeWordEnabled -> "Wake-word active (${voiceState.phase.name}, sensitivity=${(prefs.wakeWordSensitivity * 100).toInt()}%)"
                    else -> "Always-On Hey MAYRA toggle is OFF."
                },
                timestampMs = System.currentTimeMillis()
            )
        )

        // 7. Foreground Service
        val notifGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else true
        reports.add(
            DiagnosticComponentReport(
                id = "foreground_service",
                name = "Foreground Service",
                status = when {
                    voiceState.foregroundServiceRunning -> DiagnosticStatus.WORKING
                    !notifGranted -> DiagnosticStatus.NOT_AUTHORIZED
                    else -> DiagnosticStatus.NOT_TESTED
                },
                message = if (voiceState.foregroundServiceRunning) {
                    "MayraVoiceForegroundService active (microphone FGS running)."
                } else {
                    "Standby (starts when Always-On Wake Word is enabled). POST_NOTIFICATIONS=$notifGranted."
                },
                timestampMs = System.currentTimeMillis()
            )
        )

        // 8. Audio Session
        val audioState = audioSessionManager.refreshRouteStatus()
        reports.add(
            DiagnosticComponentReport(
                id = "audio_session",
                name = "Audio Session",
                status = if (audioState.speakerAvailable) DiagnosticStatus.WORKING else DiagnosticStatus.ERROR,
                message = "Owner=${audioState.owner.name}, Speaker=${audioState.speakerAvailable}, Bluetooth=${audioState.bluetoothConnected} (${audioState.lastDiagnostic})",
                timestampMs = System.currentTimeMillis()
            )
        )

        // 9–11. Root Availability, Root Authorization, Root Session
        val rootProbe = rootSessionManager.probeRootSafely(prefs.rootAccessMode)
        reports.add(
            DiagnosticComponentReport(
                id = "root_availability",
                name = "Root Availability",
                status = if (rootProbe.suBinaryPresent) DiagnosticStatus.WORKING else DiagnosticStatus.NOT_AVAILABLE,
                message = if (rootProbe.suBinaryPresent) "su found at ${rootProbe.suBinaryPath}" else "No su binary detected on device.",
                timestampMs = System.currentTimeMillis()
            )
        )
        reports.add(
            DiagnosticComponentReport(
                id = "root_authorization",
                name = "Root Authorization",
                status = when (rootProbe.authorizationState) {
                    RootAuthorizationState.ROOT_NOT_AVAILABLE -> DiagnosticStatus.NOT_AVAILABLE
                    RootAuthorizationState.ROOT_AVAILABLE_BUT_NOT_AUTHORIZED -> DiagnosticStatus.NOT_AUTHORIZED
                    RootAuthorizationState.ROOT_AUTHORIZED_AND_WORKING -> DiagnosticStatus.WORKING
                },
                message = rootProbe.lastDiagnostic,
                timestampMs = System.currentTimeMillis()
            )
        )
        reports.add(
            DiagnosticComponentReport(
                id = "root_session",
                name = "Root Session",
                status = when {
                    !rootProbe.suBinaryPresent -> DiagnosticStatus.NOT_AVAILABLE
                    rootProbe.sessionActive && rootProbe.uid == 0 -> DiagnosticStatus.WORKING
                    else -> DiagnosticStatus.NOT_AUTHORIZED
                },
                message = if (rootProbe.sessionActive && rootProbe.uid == 0) {
                    "Active managed root session (uid=0, mode=${rootProbe.currentMode.label})"
                } else {
                    "No verified UID 0 session active."
                },
                timestampMs = System.currentTimeMillis()
            )
        )

        // 12. Shizuku Binder
        val shizuku = shizukuBinderManager.refreshStatus()
        reports.add(
            DiagnosticComponentReport(
                id = "shizuku_binder",
                name = "Shizuku Binder",
                status = when {
                    !shizuku.shizukuAppInstalled || !shizuku.binderAlive -> DiagnosticStatus.NOT_AVAILABLE
                    !shizuku.permissionGranted -> DiagnosticStatus.NOT_AUTHORIZED
                    else -> DiagnosticStatus.WORKING
                },
                message = shizuku.lastDiagnostic,
                timestampMs = System.currentTimeMillis()
            )
        )

        // 13. ToolDispatcher
        val toolsCount = toolRegistry.registeredToolNames().size
        val lastOutcome = toolDispatcher.lastOutcome.value
        reports.add(
            DiagnosticComponentReport(
                id = "tool_dispatcher",
                name = "ToolDispatcher",
                status = if (lastOutcome != null && !lastOutcome.success) DiagnosticStatus.ERROR else DiagnosticStatus.WORKING,
                message = "$toolsCount tools registered. Last dispatch: ${lastOutcome?.let { "${it.toolName} -> ${it.stage.name}: ${it.message}" } ?: "None yet"}",
                timestampMs = System.currentTimeMillis()
            )
        )

        // 14. Application Control
        val apps = runCatching { appDiscovery.discoverApps() }.getOrDefault(emptyList())
        reports.add(
            DiagnosticComponentReport(
                id = "app_control",
                name = "Application Control",
                status = if (apps.isNotEmpty()) DiagnosticStatus.WORKING else DiagnosticStatus.ERROR,
                message = if (apps.isNotEmpty()) "${apps.size} launchable packages discovered via PackageManager." else "No launchable apps returned by PackageManager.",
                timestampMs = System.currentTimeMillis()
            )
        )

        // 15. Screen Understanding
        val accessEnabled = AccessibilityBridge.refreshSystemEnabledFlag(context) || AccessibilityBridge.snapshot.value.isServiceConnected
        val mediaProjActive = screenCaptureController.state.value.isSharingActive
        reports.add(
            DiagnosticComponentReport(
                id = "screen_understanding",
                name = "Screen Understanding",
                status = when {
                    accessEnabled || mediaProjActive -> DiagnosticStatus.WORKING
                    else -> DiagnosticStatus.NOT_AUTHORIZED
                },
                message = "Accessibility=$accessEnabled, MediaProjection=$mediaProjActive",
                timestampMs = System.currentTimeMillis()
            )
        )

        val doneSnapshot = SystemDiagnosticSnapshot(
            isRunning = false,
            lastFullRunAtMs = start,
            components = reports
        )
        _snapshot.value = doneSnapshot
        return doneSnapshot
    }
}
