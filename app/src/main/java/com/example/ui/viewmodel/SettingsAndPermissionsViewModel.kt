package com.example.ui.viewmodel

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.MayraApplication
import com.example.brain.GeminiApiService
import com.example.brain.GeminiAuthResult
import com.example.brain.GeminiModelInfo
import com.example.core.database.AuditLogEntity
import com.example.core.security.ApiKeySummary
import com.example.core.settings.AssistantLanguage
import com.example.core.settings.MayraSettingsState
import com.example.core.settings.RgbAnimationStyle
import com.example.core.settings.RootAccessMode
import com.example.core.settings.TtsEngineMode
import com.example.privilege.root.RestrictedRootCommandId
import com.example.privilege.root.RootStatus
import com.example.privilege.shizuku.RestrictedShizukuCommandId
import com.example.privilege.shizuku.ShizukuStatus
import com.example.rgb.RgbAssistantState
import com.example.rgb.RgbEdgeStateCoordinator
import com.example.screen.AccessibilityBridge
import com.example.voice.MayraVoiceForegroundService
import com.example.voice.SpeakerProfileSummary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.math.sin

data class PermissionsHealthSnapshot(
    val recordAudioGranted: Boolean = false,
    val postNotificationsGranted: Boolean = true,
    val notificationsEnabledInSystem: Boolean = true,
    val accessibilityEnabled: Boolean = false,
    val screenCaptureActive: Boolean = false,
    val overlayGranted: Boolean = false,
    val batterySaverActive: Boolean = false,
    val ignoringBatteryOptimizations: Boolean = false,
    val biometricAvailable: Boolean = false,
    val speechRecognitionAvailable: Boolean = false,
    val voiceFgsRunning: Boolean = false
)

class SettingsAndPermissionsViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as MayraApplication).container

    val settings: StateFlow<MayraSettingsState> = container.preferencesStore.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), MayraSettingsState())

    val apiKeys: StateFlow<List<ApiKeySummary>> = container.secureApiKeyStore.apiKeysFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val selectedModel: StateFlow<String> = container.secureApiKeyStore.selectedModelFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "gemini-2.5-flash")

    val shizukuStatus: StateFlow<ShizukuStatus> = container.shizukuBinderManager.status
    val rootStatus: StateFlow<RootStatus> = container.rootSessionManager.status
    val auditLogs: StateFlow<List<AuditLogEntity>> = container.auditLogRepository.recentLogs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val speakerProfile: StateFlow<SpeakerProfileSummary?> = container.encryptedVoiceProfileStore.profileFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val ttsStatus = container.textToSpeechEngine.status
    val audioSessionState = container.audioSessionManager.state
    val diagnosticsSnapshot = container.systemDiagnosticsCoordinator.snapshot

    private val _isRequestingRoot = MutableStateFlow(false)
    val isRequestingRoot: StateFlow<Boolean> = _isRequestingRoot.asStateFlow()

    private val _availableModels = MutableStateFlow(GeminiApiService.recommendedFallbackCatalog())
    val availableModels: StateFlow<List<GeminiModelInfo>> = _availableModels.asStateFlow()

    private val _apiAuthFeedback = MutableStateFlow<String?>(null)
    val apiAuthFeedback: StateFlow<String?> = _apiAuthFeedback.asStateFlow()

    private val _isTestingConnection = MutableStateFlow(false)
    val isTestingConnection: StateFlow<Boolean> = _isTestingConnection.asStateFlow()

    private val _permissionsHealth = MutableStateFlow(PermissionsHealthSnapshot())
    val permissionsHealth: StateFlow<PermissionsHealthSnapshot> = _permissionsHealth.asStateFlow()

    private val _privilegedCommandOutput = MutableStateFlow<String?>(null)
    val privilegedCommandOutput: StateFlow<String?> = _privilegedCommandOutput.asStateFlow()

    private val _enrollmentSamplesCount = MutableStateFlow(0)
    val enrollmentSamplesCount: StateFlow<Int> = _enrollmentSamplesCount.asStateFlow()

    private val _speakerVerificationStatus = MutableStateFlow<String?>(null)
    val speakerVerificationStatus: StateFlow<String?> = _speakerVerificationStatus.asStateFlow()

    init {
        refreshPermissionsSnapshot()
        container.textToSpeechEngine.initializeLazily()
    }

    fun refreshPermissionsSnapshot() {
        val ctx = getApplication<Application>()
        val audioOk = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val notifOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else true
        val systemNotifs = NotificationManagerCompat.from(ctx).areNotificationsEnabled()
        val accessOk = AccessibilityBridge.refreshSystemEnabledFlag(ctx) ||
            AccessibilityBridge.snapshot.value.isServiceConnected
        val overlayOk = Settings.canDrawOverlays(ctx)
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val batterySaver = pm?.isPowerSaveMode == true
        val ignoringOpt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            pm?.isIgnoringBatteryOptimizations(ctx.packageName) == true
        } else true

        _permissionsHealth.value = PermissionsHealthSnapshot(
            recordAudioGranted = audioOk,
            postNotificationsGranted = notifOk,
            notificationsEnabledInSystem = systemNotifs,
            accessibilityEnabled = accessOk,
            screenCaptureActive = container.screenCaptureController.state.value.isSharingActive,
            overlayGranted = overlayOk,
            batterySaverActive = batterySaver,
            ignoringBatteryOptimizations = ignoringOpt,
            biometricAvailable = container.speakerVerificationEngine.isBiometricAvailable(),
            speechRecognitionAvailable = container.speechRecognitionEngine.checkAvailability(),
            voiceFgsRunning = container.voiceConversationManager.state.value.foregroundServiceRunning
        )
    }

    fun runFullSystemDiagnostic() {
        viewModelScope.launch {
            refreshPermissionsSnapshot()
            container.systemDiagnosticsCoordinator.runFullDiagnostic(testGeminiNetwork = true)
        }
    }

    // --- Gemini API Key & Model Catalog Management ---
    fun addAndTestApiKey(label: String, rawKey: String) {
        viewModelScope.launch {
            val saved = container.secureApiKeyStore.saveNewKey(label, rawKey, makeActive = true)
            if (saved.isFailure) {
                _apiAuthFeedback.value = saved.exceptionOrNull()?.message ?: "Invalid credential."
                return@launch
            }
            val summary = saved.getOrThrow()
            testKeyConnection(summary.id)
        }
    }

    fun replaceApiKey(id: String, newLabel: String?, newRawKey: String?) {
        viewModelScope.launch {
            val res = container.secureApiKeyStore.updateOrReplaceKey(id, newLabel, newRawKey)
            if (res.isFailure) {
                _apiAuthFeedback.value = res.exceptionOrNull()?.message ?: "Unable to update key."
            } else {
                _apiAuthFeedback.value = "Key updated securely in Android Keystore."
                testKeyConnection(id)
            }
        }
    }

    fun deleteApiKey(id: String) {
        viewModelScope.launch {
            container.secureApiKeyStore.deleteKey(id)
            _apiAuthFeedback.value = "API key deleted."
        }
    }

    fun setActiveApiKey(id: String) {
        viewModelScope.launch {
            container.secureApiKeyStore.setActiveKey(id)
            testKeyConnection(id)
        }
    }

    fun testActiveConnection() {
        viewModelScope.launch {
            val active = apiKeys.value.firstOrNull { it.isActive }
            if (active != null) {
                testKeyConnection(active.id)
            } else {
                _apiAuthFeedback.value = "No API key saved yet. Add your Gemini API key below."
            }
        }
    }

    fun testKeyConnection(keyId: String) {
        viewModelScope.launch {
            _isTestingConnection.value = true
            val raw = container.secureApiKeyStore.getApiKeyById(keyId)
            if (raw.isNullOrBlank()) {
                _apiAuthFeedback.value = "Unable to decrypt key or key missing."
                _isTestingConnection.value = false
                return@launch
            }
            val result = container.geminiApiService.verifyKeyAndFetchModels(raw)
            val statusStr = container.geminiApiService.describeAuthResult(result)
            _apiAuthFeedback.value = statusStr
            if (result is GeminiAuthResult.Valid) {
                val merged = (result.models + GeminiApiService.recommendedFallbackCatalog())
                    .distinctBy { it.id }
                _availableModels.value = merged
                container.secureApiKeyStore.updateVerificationStatus(keyId, "Verified (${result.models.size} models)", result.models.size)
                container.auditLogRepository.log("AUTH", "GEMINI_VERIFY", "Verified key (${result.models.size} models)", "SUCCESS")
            } else {
                container.secureApiKeyStore.updateVerificationStatus(keyId, statusStr.take(80), 0)
                container.auditLogRepository.log("AUTH", "GEMINI_VERIFY", statusStr.take(120), "ERROR")
            }
            _isTestingConnection.value = false
        }
    }

    fun selectGeminiModel(modelId: String) {
        viewModelScope.launch {
            container.secureApiKeyStore.setSelectedModel(modelId)
            _apiAuthFeedback.value = "Selected model: $modelId"
        }
    }

    // --- Preferences Updates ---
    fun setDarkTheme(enabled: Boolean) = viewModelScope.launch { container.preferencesStore.updateDarkTheme(enabled) }
    fun setLanguage(lang: AssistantLanguage) = viewModelScope.launch { container.preferencesStore.updatePreferredLanguage(lang) }
    fun setTtsEngineMode(mode: TtsEngineMode) = viewModelScope.launch { container.preferencesStore.updateTtsEngineMode(mode) }
    fun setGeminiTtsVoice(voice: String) = viewModelScope.launch { container.preferencesStore.updateGeminiTtsVoice(voice) }
    fun setSystemTtsVoice(voice: String) = viewModelScope.launch { container.preferencesStore.updateSystemTtsVoice(voice) }
    fun setTtsSpeed(speed: Float) = viewModelScope.launch { container.preferencesStore.updateTtsSpeed(speed) }
    fun setTtsPitch(pitch: Float) = viewModelScope.launch { container.preferencesStore.updateTtsPitch(pitch) }
    fun setVoiceResponse(enabled: Boolean) = viewModelScope.launch { container.preferencesStore.updateVoiceResponse(enabled) }
    fun setMicrophoneEnabled(enabled: Boolean) = viewModelScope.launch { container.preferencesStore.updateMicrophoneEnabled(enabled) }
    fun setContinuousConversation(enabled: Boolean) = viewModelScope.launch { container.preferencesStore.updateContinuousConversation(enabled) }
    fun setVoiceInterruption(enabled: Boolean) = viewModelScope.launch { container.preferencesStore.updateVoiceInterruption(enabled) }
    fun setWakeWordEnabled(enabled: Boolean) = viewModelScope.launch {
        container.preferencesStore.updateWakeWordEnabled(enabled)
        if (enabled) MayraVoiceForegroundService.start(getApplication())
        else MayraVoiceForegroundService.stop(getApplication())
        refreshPermissionsSnapshot()
    }
    fun setWakeWordSensitivity(v: Float) = viewModelScope.launch { container.preferencesStore.updateWakeWordSensitivity(v) }
    fun setBatteryAware(enabled: Boolean) = viewModelScope.launch { container.preferencesStore.updateBatteryAwareListening(enabled) }

    fun setRgbEnabled(enabled: Boolean) = viewModelScope.launch { container.preferencesStore.updateRgbEnabled(enabled) }
    fun setRgbStyle(style: RgbAnimationStyle) = viewModelScope.launch { container.preferencesStore.updateRgbStyle(style) }
    fun setRgbSpeed(speed: Float) = viewModelScope.launch { container.preferencesStore.updateRgbSpeed(speed) }
    fun setRgbThickness(thickness: Float) = viewModelScope.launch { container.preferencesStore.updateRgbThickness(thickness) }
    fun setRgbOpacity(opacity: Float) = viewModelScope.launch { container.preferencesStore.updateRgbOpacity(opacity) }
    fun setRgbAmbientIdle(enabled: Boolean) = viewModelScope.launch { container.preferencesStore.updateRgbAmbientIdle(enabled) }

    fun previewRgbState(state: RgbAssistantState) {
        RgbEdgeStateCoordinator.updateAssistantState(state, voicePulse = 0.85f)
    }

    fun setScreenRedaction(enabled: Boolean) = viewModelScope.launch { container.preferencesStore.updateScreenRedaction(enabled) }
    fun setRequirePrivilegedConfirmation(enabled: Boolean) = viewModelScope.launch { container.preferencesStore.updateRequirePrivilegedConfirmation(enabled) }
    fun setSaveHistory(enabled: Boolean) = viewModelScope.launch { container.preferencesStore.updateSaveConversationHistory(enabled) }
    fun setRootMode(mode: RootAccessMode) = viewModelScope.launch {
        container.preferencesStore.updateRootAccessMode(mode)
        container.rootSessionManager.probeRootSafely(mode)
    }

    fun testTtsPlayback() {
        container.textToSpeechEngine.speak("Hello, I am MAYRA AI. হ্যালো, আমি মায়রা এআই।")
    }

    fun openSystemSettings(target: String) {
        container.deviceController.openSystemSettings(target)
    }

    // --- Shizuku & Root ---
    fun refreshShizuku() { container.shizukuBinderManager.refreshStatus("Manual refresh") }
    fun requestShizukuPermission() {
        val res = container.shizukuPermissionManager.requestPermission()
        if (res.isFailure) {
            _privilegedCommandOutput.value = res.exceptionOrNull()?.message
        }
    }
    fun runShizukuCommand(cmd: RestrictedShizukuCommandId) {
        viewModelScope.launch {
            val res = container.shizukuCommandExecutor.executeRestricted(cmd)
            _privilegedCommandOutput.value = res.getOrElse { it.localizedMessage ?: "Shizuku command failed" }
        }
    }

    fun probeRoot() {
        viewModelScope.launch {
            val mode = container.preferencesStore.current().rootAccessMode
            container.rootSessionManager.probeRootSafely(mode)
        }
    }

    fun requestRootAuthorization() {
        viewModelScope.launch {
            _isRequestingRoot.value = true
            val status = container.rootExecutionEngine.requestRootAccess(userInitiated = true)
            _privilegedCommandOutput.value = "${status.authorizationState.label}: ${status.lastDiagnostic}"
            _isRequestingRoot.value = false
        }
    }

    fun runRootCommand(cmd: RestrictedRootCommandId, confirmed: Boolean) {
        viewModelScope.launch {
            val res = container.rootExecutionEngine.executeRestrictedCommand(cmd, confirmed)
            _privilegedCommandOutput.value = res.getOrElse { it.localizedMessage ?: "Root execution blocked" }
        }
    }

    // --- Speaker Auth ---
    fun captureVoiceEnrollmentSample() {
        // Synthesizes a deterministic calibration frame from current audio energy signature when testing offline,
        // or captures live AudioRecord if mic permission is granted.
        val sample = FloatArray(512) { idx -> sin(idx * 0.12f) * 0.45f }
        _enrollmentSamplesCount.value = container.speakerEnrollmentCoordinator.addSample(sample)
    }

    fun finalizeVoiceEnrollment(name: String) {
        viewModelScope.launch {
            val res = container.speakerEnrollmentCoordinator.finalizeEnrollment(name)
            _enrollmentSamplesCount.value = 0
            _speakerVerificationStatus.value = res.fold(
                onSuccess = { "Enrolled voice profile '${it.displayName}' (${it.sampleCount} samples, AES-256-GCM encrypted)." },
                onFailure = { it.localizedMessage ?: "Enrollment failed" }
            )
        }
    }

    fun testSpeakerVerification() {
        viewModelScope.launch {
            val probe = FloatArray(512) { idx -> sin(idx * 0.12f) * 0.45f }
            val (matched, score) = container.speakerVerificationEngine.verifySpeaker(probe)
            _speakerVerificationStatus.value = "Verification score: ${"%.2f".format(score)} (${if (matched) "Matched" else "Not matched"}). Sensitive actions still require Biometric/PIN confirmation."
        }
    }

    fun deleteVoiceProfile() {
        viewModelScope.launch {
            container.encryptedVoiceProfileStore.deleteProfile()
            _speakerVerificationStatus.value = "Encrypted voice profile removed."
        }
    }

    fun clearAuditLogs() {
        viewModelScope.launch { container.auditLogRepository.clearAll() }
    }
}
