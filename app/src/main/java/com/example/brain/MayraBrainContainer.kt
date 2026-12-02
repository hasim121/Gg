package com.example.brain

import android.content.Context
import com.example.coding.AiCodingEngine
import com.example.coding.AndroidSafProjectBridge
import com.example.coding.CodeEditorOperations
import com.example.coding.CodeValidationEngine
import com.example.coding.WorkspaceStorageAndZipEngine
import com.example.core.database.AuditLogRepository
import com.example.core.database.CodingWorkspaceRepository
import com.example.core.database.ConversationRepository
import com.example.core.database.MayraDatabase
import com.example.core.diagnostics.SystemDiagnosticsCoordinator
import com.example.core.security.SecureApiKeyStore
import com.example.core.settings.MayraPreferencesStore
import com.example.device.ApplicationDiscoveryEngine
import com.example.device.ApplicationLaunchEngine
import com.example.device.DeviceController
import com.example.privilege.root.AndroidSuProcessAdapter
import com.example.privilege.root.RootCapabilityProvider
import com.example.privilege.root.RootExecutionEngine
import com.example.privilege.root.RootSessionManager
import com.example.privilege.shizuku.RestrictedShizukuCommandExecutor
import com.example.privilege.shizuku.ShizukuBinderManager
import com.example.privilege.shizuku.ShizukuPermissionManager
import com.example.privilege.shizuku.ShizukuServiceAdapter
import com.example.screen.ScreenCaptureBridge
import com.example.screen.ScreenCaptureController
import com.example.screen.ScreenOcrEngine
import com.example.screen.ScreenRedactionEngine
import com.example.screen.ScreenUnderstandingTool
import com.example.screen.ScreenVisualIntelligenceCoordinator
import com.example.voice.AudioSessionManager
import com.example.voice.EncryptedVoiceProfileStore
import com.example.voice.MayraTextToSpeechEngine
import com.example.voice.OnDeviceSpeakerEmbeddingExtractor
import com.example.voice.SpeakerEnrollmentCoordinator
import com.example.voice.SpeakerVerificationEngine
import com.example.voice.SpeechRecognitionEngine
import com.example.voice.VoiceConversationManager
import com.example.voice.WakePhraseMatcher
import com.example.voice.WakeWordCoordinator
import com.example.voice.WakeWordDspEngine

/**
 * Central dependency graph for MAYRA AI.
 * All optional hardware/privileged subsystems initialize lazily or safely so startup never crashes.
 */
class MayraBrainContainer(context: Context) {
    private val appContext = context.applicationContext

    val preferencesStore by lazy { MayraPreferencesStore(appContext) }
    val secureApiKeyStore by lazy { SecureApiKeyStore(appContext) }

    val database by lazy { MayraDatabase.getInstance(appContext) }
    val conversationRepository by lazy { ConversationRepository(database.conversationDao()) }
    val auditLogRepository by lazy { AuditLogRepository(database.auditLogDao()) }
    val codingWorkspaceRepository by lazy { CodingWorkspaceRepository(database.codingFileDao()) }

    val sseParser by lazy { GeminiSseParser() }
    val geminiApiService by lazy { GeminiApiService(sseParser) }
    val geminiLiveClient by lazy { GeminiLiveClient(appContext) }

    val applicationDiscoveryEngine by lazy { ApplicationDiscoveryEngine(appContext) }
    val applicationLaunchEngine by lazy { ApplicationLaunchEngine(appContext, applicationDiscoveryEngine) }
    val deviceController by lazy { DeviceController(appContext) }

    val shizukuBinderManager by lazy {
        ShizukuBinderManager(appContext).apply { initializeSafely() }
    }
    val shizukuPermissionManager by lazy { ShizukuPermissionManager(shizukuBinderManager) }
    val shizukuServiceAdapter by lazy { ShizukuServiceAdapter(shizukuBinderManager) }
    val shizukuCommandExecutor by lazy {
        RestrictedShizukuCommandExecutor(shizukuBinderManager, shizukuServiceAdapter, auditLogRepository)
    }

    val rootSessionManager by lazy { RootSessionManager() }
    val suProcessAdapter by lazy { AndroidSuProcessAdapter() }
    val rootExecutionEngine by lazy {
        RootExecutionEngine(rootSessionManager, suProcessAdapter, preferencesStore, auditLogRepository)
    }
    val rootCapabilityProvider by lazy {
        RootCapabilityProvider(
            rootExecutionEngine,
            rootSessionManager,
            shizukuCommandExecutor,
            shizukuBinderManager,
            deviceController,
            auditLogRepository
        )
    }

    val screenRedactionEngine by lazy { ScreenRedactionEngine() }
    val screenOcrEngine by lazy { ScreenOcrEngine() }
    val screenCaptureController by lazy {
        ScreenCaptureController(appContext).also { ScreenCaptureBridge.controller = it }
    }
    val screenVisualCoordinator by lazy {
        ScreenVisualIntelligenceCoordinator(
            screenCaptureController,
            screenOcrEngine,
            screenRedactionEngine,
            preferencesStore,
            auditLogRepository
        )
    }
    val screenUnderstandingTool by lazy { ScreenUnderstandingTool(screenVisualCoordinator) }

    val contextManager by lazy { ConversationContextManager() }
    val taskPlanner by lazy { TaskPlanner() }
    val toolRegistry by lazy { ToolRegistry() }
    val toolPermissionManager by lazy { ToolPermissionManager(preferencesStore, screenRedactionEngine) }
    val toolDispatcher by lazy {
        ToolDispatcher(
            applicationDiscoveryEngine,
            applicationLaunchEngine,
            deviceController,
            screenUnderstandingTool,
            rootCapabilityProvider,
            toolPermissionManager,
            auditLogRepository
        )
    }
    val geminiBrainEngine by lazy {
        GeminiBrainEngine(
            geminiApiService,
            secureApiKeyStore,
            preferencesStore,
            contextManager,
            taskPlanner,
            toolRegistry,
            toolDispatcher
        )
    }

    val audioSessionManager by lazy { AudioSessionManager(appContext) }
    val speechRecognitionEngine by lazy { SpeechRecognitionEngine(appContext, audioSessionManager) }
    val textToSpeechEngine by lazy {
        MayraTextToSpeechEngine(appContext, geminiApiService, secureApiKeyStore, preferencesStore, audioSessionManager)
    }
    val wakePhraseMatcher by lazy { WakePhraseMatcher() }
    val wakeWordDspEngine by lazy { WakeWordDspEngine(appContext, audioSessionManager) }
    val wakeWordCoordinator by lazy {
        WakeWordCoordinator(wakeWordDspEngine, speechRecognitionEngine, wakePhraseMatcher, preferencesStore)
    }
    val voiceConversationManager by lazy {
        VoiceConversationManager(
            speechRecognitionEngine,
            textToSpeechEngine,
            wakeWordCoordinator,
            geminiBrainEngine,
            conversationRepository,
            preferencesStore,
            auditLogRepository
        )
    }

    val systemDiagnosticsCoordinator by lazy {
        SystemDiagnosticsCoordinator(
            context = appContext,
            keyStore = secureApiKeyStore,
            geminiApiService = geminiApiService,
            preferencesStore = preferencesStore,
            ttsEngine = textToSpeechEngine,
            speechEngine = speechRecognitionEngine,
            wakeDspEngine = wakeWordDspEngine,
            voiceManager = voiceConversationManager,
            audioSessionManager = audioSessionManager,
            rootSessionManager = rootSessionManager,
            rootEngine = rootExecutionEngine,
            shizukuBinderManager = shizukuBinderManager,
            toolRegistry = toolRegistry,
            toolDispatcher = toolDispatcher,
            appDiscovery = applicationDiscoveryEngine,
            screenCaptureController = screenCaptureController
        )
    }

    val speakerEmbeddingExtractor by lazy { OnDeviceSpeakerEmbeddingExtractor() }
    val encryptedVoiceProfileStore by lazy { EncryptedVoiceProfileStore(appContext) }
    val speakerEnrollmentCoordinator by lazy {
        SpeakerEnrollmentCoordinator(speakerEmbeddingExtractor, encryptedVoiceProfileStore)
    }
    val speakerVerificationEngine by lazy {
        SpeakerVerificationEngine(appContext, speakerEmbeddingExtractor, encryptedVoiceProfileStore)
    }

    val codeEditorOperations by lazy { CodeEditorOperations() }
    val codeValidationEngine by lazy { CodeValidationEngine() }
    val workspaceZipEngine by lazy { WorkspaceStorageAndZipEngine() }
    val safProjectBridge by lazy { AndroidSafProjectBridge(appContext, workspaceZipEngine) }
    val aiCodingEngine by lazy { AiCodingEngine(geminiApiService, secureApiKeyStore) }
}
