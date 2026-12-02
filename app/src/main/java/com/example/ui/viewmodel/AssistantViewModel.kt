package com.example.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.MayraApplication
import com.example.brain.BrainResponseEvent
import com.example.brain.GeminiApiService
import com.example.brain.LiveSessionState
import com.example.core.database.ConversationEntity
import com.example.core.database.MessageEntity
import com.example.core.settings.MayraSettingsState
import com.example.rgb.RgbAssistantState
import com.example.rgb.RgbEdgeStateCoordinator
import com.example.rgb.RgbEdgeUiState
import com.example.voice.MayraVoiceForegroundService
import com.example.voice.TtsStatusState
import com.example.voice.VoiceAssistantUiState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class AssistantViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as MayraApplication).container

    val settings: StateFlow<MayraSettingsState> = container.preferencesStore.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), MayraSettingsState())

    val activeApiKeySummary = container.secureApiKeyStore.apiKeysFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val selectedModel: StateFlow<String> = container.secureApiKeyStore.selectedModelFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "gemini-2.5-flash")

    val voiceState: StateFlow<VoiceAssistantUiState> = container.voiceConversationManager.state
    val ttsState: StateFlow<TtsStatusState> = container.textToSpeechEngine.status
    val liveState: StateFlow<LiveSessionState> = container.geminiLiveClient.state
    val rgbState: StateFlow<RgbEdgeUiState> = RgbEdgeStateCoordinator.uiState

    private val _activeConversationId = MutableStateFlow<Long?>(null)
    val activeConversationId: StateFlow<Long?> = _activeConversationId.asStateFlow()

    val conversations: StateFlow<List<ConversationEntity>> = container.conversationRepository.conversations
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val messages: StateFlow<List<MessageEntity>> = _activeConversationId
        .flatMapLatest { id ->
            if (id == null) flowOf(emptyList())
            else container.conversationRepository.observeMessages(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _streamingDraft = MutableStateFlow<String?>(null)
    val streamingDraft: StateFlow<String?> = _streamingDraft.asStateFlow()

    private val _toolStatusBanner = MutableStateFlow<String?>(null)
    val toolStatusBanner: StateFlow<String?> = _toolStatusBanner.asStateFlow()

    private val _errorBanner = MutableStateFlow<String?>(null)
    val errorBanner: StateFlow<String?> = _errorBanner.asStateFlow()

    init {
        viewModelScope.launch {
            container.textToSpeechEngine.initializeLazily()
            val existing = container.conversationRepository.conversations
            existing.collect { list ->
                if (_activeConversationId.value == null) {
                    val id = list.firstOrNull()?.id ?: container.conversationRepository.createConversation("MAYRA Assistant")
                    _activeConversationId.value = id
                    container.voiceConversationManager.setActiveConversationId(id)
                }
            }
        }
    }

    fun selectConversation(id: Long) {
        _activeConversationId.value = id
        container.voiceConversationManager.setActiveConversationId(id)
    }

    fun startNewConversation() {
        viewModelScope.launch {
            val id = container.conversationRepository.createConversation("New MAYRA Chat")
            _activeConversationId.value = id
            container.voiceConversationManager.setActiveConversationId(id)
        }
    }

    private var activeSendJob: kotlinx.coroutines.Job? = null
    private var lastSentSignature: Pair<String, Long>? = null

    fun sendMessage(text: String, speakReply: Boolean = false) {
        val clean = text.trim()
        if (clean.isEmpty()) return

        // Suppress accidental double-tap duplicates within 600ms
        val now = System.currentTimeMillis()
        val prev = lastSentSignature
        if (prev != null && prev.first == clean && (now - prev.second) < 600L && activeSendJob?.isActive == true) {
            return
        }
        lastSentSignature = clean to now
        _errorBanner.value = null
        activeSendJob?.cancel()

        activeSendJob = viewModelScope.launch {
            val convoId = _activeConversationId.value
                ?: container.conversationRepository.createConversation("MAYRA Assistant").also {
                    _activeConversationId.value = it
                }

            val prefs = container.preferencesStore.current()
            if (prefs.saveConversationHistory) {
                container.conversationRepository.addMessage(convoId, "user", clean, isVoiceInput = speakReply)
            }

            // If Live API session is connected, route directly through Live API!
            val liveStatus = container.geminiLiveClient.state.value.status
            if (liveStatus == com.example.brain.LiveSessionStatus.CONNECTED ||
                liveStatus == com.example.brain.LiveSessionStatus.STREAMING_VOICE
            ) {
                container.geminiLiveClient.sendTextTurn(clean)
                return@launch
            }

            RgbEdgeStateCoordinator.updateAssistantState(RgbAssistantState.THINKING)
            _streamingDraft.value = ""
            val history = container.conversationRepository.getMessagesOnce(convoId)

            var terminalEventReceived = false
            container.geminiBrainEngine.respondStream(clean, history, screenContextAvailable = true).collect { event ->
                when (event) {
                    is BrainResponseEvent.ToolStatus -> _toolStatusBanner.value = event.status
                    is BrainResponseEvent.PartialText -> _streamingDraft.value = event.fullTextSoFar
                    is BrainResponseEvent.FinalText -> {
                        terminalEventReceived = true
                        _streamingDraft.value = null
                        _toolStatusBanner.value = null
                        if (prefs.saveConversationHistory) {
                            container.conversationRepository.addMessage(convoId, "model", event.text, modelUsed = event.modelUsed)
                        }
                        if (speakReply && prefs.voiceResponseEnabled) {
                            RgbEdgeStateCoordinator.updateAssistantState(RgbAssistantState.SPEAKING, 0.85f)
                            container.textToSpeechEngine.speak(event.text) {
                                RgbEdgeStateCoordinator.updateAssistantState(RgbAssistantState.IDLE)
                            }
                        } else {
                            RgbEdgeStateCoordinator.updateAssistantState(RgbAssistantState.IDLE)
                        }
                    }
                    is BrainResponseEvent.Failure -> {
                        terminalEventReceived = true
                        _streamingDraft.value = null
                        _toolStatusBanner.value = null
                        _errorBanner.value = event.message
                        RgbEdgeStateCoordinator.updateAssistantState(RgbAssistantState.ERROR)
                    }
                }
            }
            if (!terminalEventReceived) {
                _streamingDraft.value = null
                _toolStatusBanner.value = null
                _errorBanner.value = "Response stream ended unexpectedly without output."
                RgbEdgeStateCoordinator.updateAssistantState(RgbAssistantState.ERROR)
            }
        }
    }

    fun startVoiceTurn() {
        container.voiceConversationManager.listenForCommand()
    }

    fun simulateWakePhrase() {
        container.voiceConversationManager.onWakePhraseDetected("Hey MAYRA")
    }

    fun stopVoiceAndTts() {
        container.voiceConversationManager.stopListeningOnly()
    }

    fun pauseVoice() = container.voiceConversationManager.pauseVoice()
    fun resumeVoice() = container.voiceConversationManager.resumeVoice()

    fun toggleAlwaysOnService(enable: Boolean) {
        viewModelScope.launch {
            container.preferencesStore.updateWakeWordEnabled(enable)
            if (enable) {
                MayraVoiceForegroundService.start(getApplication())
            } else {
                MayraVoiceForegroundService.stop(getApplication())
            }
        }
    }

    fun startLiveApiConversation() {
        viewModelScope.launch {
            val apiKey = container.secureApiKeyStore.getActiveApiKey()
            if (apiKey.isNullOrBlank()) {
                _errorBanner.value = "Add a Gemini API key in Settings → AI Configuration → Gemini API to start Live API."
                return@launch
            }
            val prefs = container.preferencesStore.current()
            val convoId = _activeConversationId.value
                ?: container.conversationRepository.createConversation("Gemini Live Voice").also {
                    _activeConversationId.value = it
                }
            val sys = container.contextManager.buildSystemInstruction(prefs.preferredLanguage, true)
            RgbEdgeStateCoordinator.updateAssistantState(RgbAssistantState.LISTENING)
            container.geminiLiveClient.connect(
                rawApiKey = apiKey,
                modelId = prefs.liveApiModelId.ifBlank { GeminiApiService.GEMINI_LIVE_MODEL },
                voiceName = prefs.geminiTtsVoiceName,
                systemInstruction = sys,
                onTranscriptFinalized = { role, text ->
                    viewModelScope.launch {
                        if (prefs.saveConversationHistory && text.isNotBlank()) {
                            container.conversationRepository.addMessage(
                                convoId,
                                role,
                                text,
                                modelUsed = GeminiApiService.GEMINI_LIVE_MODEL,
                                isVoiceInput = role == "user"
                            )
                        }
                    }
                }
            )
        }
    }

    fun toggleLiveMic() {
        val current = container.geminiLiveClient.state.value
        if (current.isMicStreaming) {
            container.geminiLiveClient.stopMicStreaming()
            RgbEdgeStateCoordinator.updateAssistantState(RgbAssistantState.IDLE)
        } else {
            container.geminiLiveClient.startMicStreaming()
            RgbEdgeStateCoordinator.updateAssistantState(RgbAssistantState.LISTENING)
        }
    }

    fun stopLiveApiConversation() {
        container.geminiLiveClient.disconnect()
        RgbEdgeStateCoordinator.updateAssistantState(RgbAssistantState.IDLE)
    }

    fun speakMessage(text: String) {
        RgbEdgeStateCoordinator.updateAssistantState(RgbAssistantState.SPEAKING, 0.8f)
        container.textToSpeechEngine.speak(text) {
            RgbEdgeStateCoordinator.updateAssistantState(RgbAssistantState.IDLE)
        }
    }

    fun dismissError() {
        _errorBanner.value = null
        if (RgbEdgeStateCoordinator.uiState.value.state == RgbAssistantState.ERROR) {
            RgbEdgeStateCoordinator.updateAssistantState(RgbAssistantState.IDLE)
        }
    }
}
