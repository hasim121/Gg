package com.example.ui.viewmodel

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.MayraApplication
import com.example.device.AppFilterMode
import com.example.device.AppLaunchResult
import com.example.device.AppSortMode
import com.example.device.DeviceTelemetrySnapshot
import com.example.device.InstalledAppInfo
import com.example.screen.AccessibilityBridge
import com.example.screen.AccessibilitySnapshot
import com.example.screen.ScreenCaptureState
import com.example.screen.ScreenIntelligenceReport
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class DeviceAndScreenViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as MayraApplication).container

    private val _apps = MutableStateFlow<List<InstalledAppInfo>>(emptyList())
    val apps: StateFlow<List<InstalledAppInfo>> = _apps.asStateFlow()

    private val _appQuery = MutableStateFlow("")
    val appQuery: StateFlow<String> = _appQuery.asStateFlow()

    private val _filterMode = MutableStateFlow(AppFilterMode.ALL)
    val filterMode: StateFlow<AppFilterMode> = _filterMode.asStateFlow()

    private val _sortMode = MutableStateFlow(AppSortMode.NAME_ASC)
    val sortMode: StateFlow<AppSortMode> = _sortMode.asStateFlow()

    private val _telemetry = MutableStateFlow(container.deviceController.getDeviceTelemetry())
    val telemetry: StateFlow<DeviceTelemetrySnapshot> = _telemetry.asStateFlow()

    private val _deviceStatusMessage = MutableStateFlow<String?>(null)
    val deviceStatusMessage: StateFlow<String?> = _deviceStatusMessage.asStateFlow()

    val screenCaptureState: StateFlow<ScreenCaptureState> = container.screenCaptureController.state
    val accessibilitySnapshot: StateFlow<AccessibilitySnapshot> = AccessibilityBridge.snapshot
    val screenReport: StateFlow<ScreenIntelligenceReport> = container.screenVisualCoordinator.latestReport

    private val _screenQaAnswer = MutableStateFlow<String?>(null)
    val screenQaAnswer: StateFlow<String?> = _screenQaAnswer.asStateFlow()

    private val _isAnalyzingScreen = MutableStateFlow(false)
    val isAnalyzingScreen: StateFlow<Boolean> = _isAnalyzingScreen.asStateFlow()

    init {
        refreshInstalledApps()
        refreshTelemetry()
    }

    fun updateAppSearch(query: String) {
        _appQuery.value = query
        refreshInstalledApps()
    }

    fun updateFilter(filter: AppFilterMode) {
        _filterMode.value = filter
        refreshInstalledApps()
    }

    fun updateSort(sort: AppSortMode) {
        _sortMode.value = sort
        refreshInstalledApps()
    }

    fun refreshInstalledApps() {
        viewModelScope.launch {
            _apps.value = container.applicationDiscoveryEngine.discoverApps(
                query = _appQuery.value,
                filter = _filterMode.value,
                sort = _sortMode.value
            )
        }
    }

    fun refreshTelemetry() {
        _telemetry.value = container.deviceController.getDeviceTelemetry()
    }

    fun launchApp(app: InstalledAppInfo) {
        val res = container.applicationLaunchEngine.launchPackage(app.packageName, app.label)
        _deviceStatusMessage.value = when (res) {
            is AppLaunchResult.Launched -> "Launched ${res.appName}"
            is AppLaunchResult.NotFound -> "App not found"
            is AppLaunchResult.Failed -> res.reason
        }
    }

    fun openSettings(target: String) {
        _deviceStatusMessage.value = container.deviceController.openSystemSettings(target)
            .getOrElse { it.localizedMessage ?: "Failed to open settings" }
    }

    fun adjustVolume(direction: String) {
        _deviceStatusMessage.value = container.deviceController.adjustVolume(direction)
        refreshTelemetry()
    }

    fun controlMedia(cmd: String) {
        _deviceStatusMessage.value = container.deviceController.controlMediaPlayback(cmd)
    }

    // --- Screen Understanding & Touch Control ---
    fun createScreenCaptureConsentIntent(): Intent =
        container.screenCaptureController.createConsentIntent()

    fun onScreenCaptureConsentResult(resultCode: Int, data: Intent?) {
        container.screenCaptureController.onConsentResult(resultCode, data)
    }

    fun stopScreenSharing() {
        container.screenCaptureController.stopSharing()
    }

    fun toggleTouchControlPause() {
        val paused = !AccessibilityBridge.snapshot.value.isControlPaused
        AccessibilityBridge.setControlPaused(paused)
    }

    fun analyzeScreenNow() {
        viewModelScope.launch {
            _isAnalyzingScreen.value = true
            container.screenVisualCoordinator.analyzeCurrentScreen()
            _isAnalyzingScreen.value = false
        }
    }

    fun askGeminiAboutScreen(question: String) {
        viewModelScope.launch {
            _isAnalyzingScreen.value = true
            val screenText = container.screenUnderstandingTool.readScreenForAssistant()
            val key = container.secureApiKeyStore.getActiveApiKey()
            if (key.isNullOrBlank()) {
                _screenQaAnswer.value = "Extracted screen content (configure Gemini API key in Settings for AI Q&A):\n\n$screenText"
                _isAnalyzingScreen.value = false
                return@launch
            }
            val model = container.secureApiKeyStore.getSelectedModel()
            val prompt = "User question about their phone screen: $question\n\n$screenText"
            val res = container.geminiApiService.generateContent(
                apiKey = key,
                modelId = model,
                turns = listOf(com.example.brain.GeminiChatTurn("user", prompt)),
                systemInstruction = "Answer concisely based strictly on the provided redacted OCR and Accessibility UI snapshot. Respond in the user's language (Bengali or English)."
            )
            _screenQaAnswer.value = res.getOrElse { it.localizedMessage ?: "Screen Q&A failed" }
            _isAnalyzingScreen.value = false
        }
    }

    fun performScreenClick(label: String, confirmed: Boolean) {
        val res = AccessibilityBridge.clickElementMatching(label, confirmed)
        _screenQaAnswer.value = res.getOrElse { it.localizedMessage ?: "Click failed" }
    }

    fun scrollScreen(direction: String) {
        val res = AccessibilityBridge.scrollScreen(direction)
        _screenQaAnswer.value = res.getOrElse { it.localizedMessage ?: "Scroll failed" }
    }
}
