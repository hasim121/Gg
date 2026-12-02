package com.example

import com.example.brain.BrainResponseEvent
import com.example.brain.ConversationContextManager
import com.example.brain.CommandExecutionStage
import com.example.brain.GeminiApiService
import com.example.brain.GeminiAuthResult
import com.example.brain.GeminiBrainEngine
import com.example.brain.GeminiChatTurn
import com.example.brain.GeminiSseParser
import com.example.brain.TaskPlanner
import com.example.brain.ToolDispatcher
import com.example.brain.ToolPermissionManager
import com.example.brain.ToolRegistry
import com.example.core.database.AuditLogDao
import com.example.core.database.AuditLogEntity
import com.example.core.database.ConversationDao
import com.example.core.database.ConversationEntity
import com.example.core.database.ConversationRepository
import com.example.core.database.AuditLogRepository
import com.example.core.database.MessageEntity
import com.example.core.security.ApiKeyProvider
import com.example.core.settings.AssistantLanguage
import com.example.core.settings.MayraSettingsState
import com.example.core.settings.PreferencesProvider
import com.example.core.settings.RootAccessMode
import com.example.core.settings.TtsEngineMode
import com.example.device.AppFilterMode
import com.example.device.AppLaunchResult
import com.example.device.AppSortMode
import com.example.device.ApplicationDiscoveryEngine
import com.example.device.ApplicationLaunchEngine
import com.example.device.DeviceController
import com.example.device.DeviceTelemetrySnapshot
import com.example.device.InstalledAppInfo
import com.example.privilege.root.ExecutionTier
import com.example.privilege.root.RestrictedRootCommandId
import com.example.privilege.root.RootAuthorizationState
import com.example.privilege.root.RootCapabilityProvider
import com.example.privilege.root.RootExecutionEngine
import com.example.privilege.root.RootSessionManager
import com.example.privilege.root.SuIdentityCheckResult
import com.example.privilege.root.SuProcessAdapter
import com.example.privilege.shizuku.RestrictedShizukuCommandExecutor
import com.example.privilege.shizuku.RestrictedShizukuCommandId
import com.example.privilege.shizuku.ShizukuBinderManager
import com.example.privilege.shizuku.ShizukuServiceAdapter
import com.example.privilege.shizuku.ShizukuStatus
import com.example.rgb.RgbAssistantState
import com.example.rgb.RgbEdgeStateCoordinator
import com.example.screen.ScreenCaptureController
import com.example.screen.ScreenOcrEngine
import com.example.screen.ScreenRedactionEngine
import com.example.screen.ScreenUnderstandingTool
import com.example.screen.ScreenVisualIntelligenceCoordinator
import com.example.voice.AndroidTextToSpeechAdapter
import com.example.voice.AudioCaptureSource
import com.example.voice.AudioOwner
import com.example.voice.AudioSessionManager
import com.example.voice.MayraTextToSpeechEngine
import com.example.voice.SpeechRecognitionEngine
import com.example.voice.SpeechRecognizerBackend
import com.example.voice.TtsEngineCapabilities
import com.example.voice.VoiceConversationManager
import com.example.voice.VoicePipelinePhase
import com.example.voice.WakePhraseMatcher
import com.example.voice.WakeWordCoordinator
import com.example.voice.WakeWordDspEngine
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale

@OptIn(ExperimentalCoroutinesApi::class)
class MayraRepairVerificationTest {

    // ---- Test Fakes ----

    private class FakeApiKeyProvider(
        var key: String? = "AIzaSyTestFakeKey1234567890",
        var model: String = "gemini-2.5-flash"
    ) : ApiKeyProvider {
        override suspend fun getActiveApiKey(): String? = key
        override suspend fun getSelectedModel(): String = model
    }

    private class FakePreferencesProvider(
        var state: MayraSettingsState = MayraSettingsState(
            ttsEngineMode = TtsEngineMode.ON_DEVICE_SYSTEM,
            voiceResponseEnabled = true,
            wakeWordEnabled = true,
            microphoneEnabled = true,
            continuousConversation = true
        )
    ) : PreferencesProvider {
        override suspend fun current(): MayraSettingsState = state
    }

    private class FakeAuditLogDao : AuditLogDao {
        val items = mutableListOf<AuditLogEntity>()
        private val flow = MutableStateFlow<List<AuditLogEntity>>(emptyList())
        override fun observeRecentLogs(limit: Int): Flow<List<AuditLogEntity>> = flow.map { it.take(limit) }
        override suspend fun insertLog(log: AuditLogEntity) {
            items.add(0, log)
            flow.value = items.toList()
        }
        override suspend fun clearAll() {
            items.clear()
            flow.value = emptyList()
        }
    }

    private class FakeConversationDao : ConversationDao {
        private var nextConvId = 1L
        private var nextMsgId = 1L
        val conversations = mutableListOf<ConversationEntity>()
        val messages = mutableListOf<MessageEntity>()
        private val convFlow = MutableStateFlow<List<ConversationEntity>>(emptyList())
        private val msgFlow = MutableStateFlow<List<MessageEntity>>(emptyList())

        override fun observeConversations(): Flow<List<ConversationEntity>> = convFlow
        override suspend fun insertConversation(conversation: ConversationEntity): Long {
            val id = nextConvId++
            conversations.add(0, conversation.copy(id = id))
            convFlow.value = conversations.toList()
            return id
        }
        override suspend fun updateConversationMeta(id: Long, title: String, updatedAt: Long) {
            val idx = conversations.indexOfFirst { it.id == id }
            if (idx >= 0) {
                conversations[idx] = conversations[idx].copy(title = title, updatedAt = updatedAt)
                convFlow.value = conversations.toList()
            }
        }
        override suspend fun deleteConversation(id: Long) {
            conversations.removeAll { it.id == id }
            messages.removeAll { it.conversationId == id }
            convFlow.value = conversations.toList()
            msgFlow.value = messages.toList()
        }
        override fun observeMessages(conversationId: Long): Flow<List<MessageEntity>> =
            msgFlow.map { list -> list.filter { it.conversationId == conversationId } }
        override suspend fun getMessagesOnce(conversationId: Long): List<MessageEntity> =
            messages.filter { it.conversationId == conversationId }
        override suspend fun insertMessage(message: MessageEntity): Long {
            val id = nextMsgId++
            messages.add(message.copy(id = id))
            msgFlow.value = messages.toList()
            return id
        }
        override suspend fun clearConversationMessages(conversationId: Long) {
            messages.removeAll { it.conversationId == conversationId }
            msgFlow.value = messages.toList()
        }
    }

    private class FakeTtsAdapter(
        var ready: Boolean = true,
        var autoCompleteOnSpeak: Boolean = true
    ) : AndroidTextToSpeechAdapter {
        var onStart: ((String) -> Unit)? = null
        var onDone: ((String) -> Unit)? = null
        var onError: ((String, Int) -> Unit)? = null
        var stopCount = 0
        val spokenRequests = mutableListOf<Pair<String, Locale>>()
        var lastUtteranceId: String? = null

        override suspend fun ensureInitialized(timeoutMs: Long): TtsEngineCapabilities {
            return TtsEngineCapabilities(
                ready = ready,
                bengaliAvailable = ready,
                englishAvailable = ready,
                voices = if (ready) listOf("bn-bd-x-default", "en-us-x-default") else emptyList(),
                diagnostic = if (ready) "Fake TTS ready" else "TTS missing"
            )
        }

        override fun setCallbacks(
            onStart: (String) -> Unit,
            onDone: (String) -> Unit,
            onError: (String, Int) -> Unit
        ) {
            this.onStart = onStart
            this.onDone = onDone
            this.onError = onError
        }

        override fun speakUtterance(
            text: String,
            targetLocale: Locale,
            preferredVoiceName: String,
            speed: Float,
            pitch: Float,
            utteranceId: String
        ): Boolean {
            if (!ready) return false
            lastUtteranceId = utteranceId
            spokenRequests.add(text to targetLocale)
            onStart?.invoke(utteranceId)
            if (autoCompleteOnSpeak) {
                onDone?.invoke(utteranceId)
            }
            return true
        }

        fun completeLastUtterance() {
            lastUtteranceId?.let { onDone?.invoke(it) }
        }

        override fun stop() {
            stopCount++
        }

        override fun shutdown() {}
    }

    private class FakeSpeechBackend(
        var available: Boolean = true
    ) : SpeechRecognizerBackend {
        val startLog = mutableListOf<String>()
        var stopCount = 0
        var destroyCount = 0
        var scriptedHandler: ((
            attemptIndex: Int,
            languageTag: String,
            onReady: () -> Unit,
            onPartial: (String) -> Unit,
            onResult: (String) -> Unit,
            onError: (Int, String) -> Unit
        ) -> Unit)? = null

        override fun isAvailable(): Boolean = available

        override fun start(
            languageTag: String,
            onReady: () -> Unit,
            onRms: (Float) -> Unit,
            onPartial: (String) -> Unit,
            onResult: (String) -> Unit,
            onError: (Int, String) -> Unit
        ) {
            val idx = startLog.size
            startLog.add(languageTag)
            scriptedHandler?.invoke(idx, languageTag, onReady, onPartial, onResult, onError)
        }

        override fun stop() {
            stopCount++
        }

        override fun destroy() {
            destroyCount++
        }
    }

    private class FakeAudioCaptureSource(
        var permissionGranted: Boolean = true,
        var openSucceeds: Boolean = true,
        private val speechBurstMode: Boolean = false
    ) : AudioCaptureSource {
        var isOpen = false
        var closeCount = 0
        var openCount = 0
        val eventTimeline = mutableListOf<String>()
        private var reads = 0

        override fun hasPermission(): Boolean = permissionGranted

        override fun open(sampleRate: Int, frameSamples: Int): Boolean {
            if (!permissionGranted || !openSucceeds) return false
            openCount++
            isOpen = true
            eventTimeline.add("AUDIO_OPEN")
            return true
        }

        override fun read(buffer: ShortArray): Int {
            if (!isOpen) return -1
            reads++
            if (speechBurstMode && reads == 1) {
                // Inject loud voiced speech-like PCM waveform (rms > 0.1, zcr in 0.015..0.45)
                for (i in buffer.indices) {
                    buffer[i] = if ((i / 10) % 2 == 0) 9000 else -9000
                }
                return buffer.size
            }
            buffer.fill(0)
            return buffer.size
        }

        override fun close() {
            if (isOpen) {
                isOpen = false
                closeCount++
                eventTimeline.add("AUDIO_CLOSE")
            }
        }
    }

    private class FakeSuAdapter(
        var identityResult: SuIdentityCheckResult = SuIdentityCheckResult(
            suExecutableFound = true,
            exitCode = 0,
            stdout = "uid=0(root) gid=0(root)",
            stderr = "",
            uidZeroVerified = true,
            suVersion = "28.1:MAGISKSU"
        ),
        var commandResult: Result<String> = Result.success("Linux localhost 6.1")
    ) : SuProcessAdapter {
        var verifyCalls = 0
        var executeCalls = 0

        override suspend fun verifyRootIdentity(suPathHint: String?, timeoutSeconds: Long): SuIdentityCheckResult {
            verifyCalls++
            return identityResult
        }

        override suspend fun executeAllowlisted(
            commandId: RestrictedRootCommandId,
            suPathHint: String?,
            timeoutSeconds: Long
        ): Result<String> {
            executeCalls++
            return commandResult
        }
    }

    private fun mockHttpClient(handler: (Request, String) -> Response): OkHttpClient {
        return OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val buf = Buffer()
                req.body?.writeTo(buf)
                handler(req, buf.readUtf8())
            })
            .build()
    }

    private fun buildResponse(req: Request, code: Int, body: String, contentType: String = "application/json"): Response {
        return Response.Builder()
            .request(req)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("HTTP $code")
            .body(body.toResponseBody(contentType.toMediaType()))
            .build()
    }

    // Helper to build ToolDispatcher wired with pure JVM test doubles
    private fun createSimpleToolDispatcher(
        prefs: FakePreferencesProvider = FakePreferencesProvider(),
        auditRepo: AuditLogRepository = AuditLogRepository(FakeAuditLogDao()),
        apps: List<InstalledAppInfo> = listOf(
            InstalledAppInfo("com.google.android.youtube", "YouTube", "19.1", false, true),
            InstalledAppInfo("com.whatsapp", "WhatsApp", "2.24", false, true)
        ),
        shizukuReady: Boolean = false,
        suAdapter: FakeSuAdapter = FakeSuAdapter(
            SuIdentityCheckResult(false, -1, "", "no su", uidZeroVerified = false)
        ),
        rootSessionManager: RootSessionManager = RootSessionManager(emptyList())
    ): Triple<ToolDispatcher, MutableList<String>, RootCapabilityProvider> {
        val discovery = object : ApplicationDiscoveryEngine(null) {
            override suspend fun discoverApps(
                query: String,
                filter: AppFilterMode,
                sort: AppSortMode
            ): List<InstalledAppInfo> {
                val q = query.trim().lowercase()
                return if (q.isEmpty()) apps else apps.filter {
                    it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
                }
            }
        }
        val launched = mutableListOf<String>()
        val launcher = object : ApplicationLaunchEngine(null, discovery) {
            override suspend fun launchAppByNameOrPackage(query: String): AppLaunchResult {
                launched.add(query)
                val m = apps.firstOrNull {
                    it.label.contains(query, ignoreCase = true) || it.packageName.equals(query, ignoreCase = true)
                }
                return if (m != null) AppLaunchResult.Launched(m.label, m.packageName)
                else AppLaunchResult.NotFound(query)
            }
        }
        val device = object : DeviceController(null) {
            override fun getDeviceTelemetry(): DeviceTelemetrySnapshot {
                return DeviceTelemetrySnapshot("Pixel 9 Pro", "Google", "15", 35, 82, true, false, 64.0, 128.0, "Wi-Fi Connected", 65)
            }
            override fun openSystemSettings(target: String) = Result.success("Opened $target settings.")
            override fun adjustVolume(direction: String) = "Adjusted volume $direction."
            override fun controlMediaPlayback(command: String) = "Sent media command: $command"
        }
        val shizukuBinder = object : ShizukuBinderManager(null) {
            override fun refreshStatus(note: String): ShizukuStatus {
                return if (shizukuReady) ShizukuStatus(true, true, true, 2000, 13, "Shizuku ready")
                else ShizukuStatus(false, false, false, -1, -1, "Shizuku not installed")
            }
        }
        val shizukuExec = object : RestrictedShizukuCommandExecutor(shizukuBinder, ShizukuServiceAdapter(shizukuBinder), auditRepo) {
            override suspend fun executeRestricted(commandId: RestrictedShizukuCommandId): Result<String> {
                return if (shizukuReady) Result.success("Shizuku battery level=82")
                else Result.failure(IllegalStateException("Shizuku unavailable"))
            }
        }
        val rootEngine = RootExecutionEngine(rootSessionManager, suAdapter, prefs, auditRepo)
        val rootProvider = RootCapabilityProvider(rootEngine, rootSessionManager, shizukuExec, shizukuBinder, device, auditRepo)
        val dispatcher = ToolDispatcher(
            appDiscovery = discovery,
            appLauncher = launcher,
            deviceController = device,
            screenTool = FakeScreenUnderstandingTool(),
            rootCapabilityProvider = rootProvider,
            permissionManager = ToolPermissionManager(prefs, ScreenRedactionEngine()),
            auditLogRepository = auditRepo
        )
        return Triple(dispatcher, launched, rootProvider)
    }

    private class FakeScreenUnderstandingTool : ScreenUnderstandingTool(
        @Suppress("UNCHECKED_CAST")
        (null as ScreenVisualIntelligenceCoordinator?) ?: createUninitializedCoord()
    ) {
        override suspend fun readScreenForAssistant(): String {
            return "Screen Summary: Settings page visible with Wi-Fi and Bluetooth toggles."
        }
    }

    companion object {
        private fun createUninitializedCoord(): ScreenVisualIntelligenceCoordinator {
            return sun.misc.Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }
                .let { it.get(null) as sun.misc.Unsafe }
                .allocateInstance(ScreenVisualIntelligenceCoordinator::class.java) as ScreenVisualIntelligenceCoordinator
        }
    }

    private data class ToolTestEnv(
        val dispatcher: ToolDispatcher,
        val launchedQueries: MutableList<String>,
        val volumeActions: MutableList<String>,
        val rootProvider: RootCapabilityProvider,
        val rootEngine: RootExecutionEngine,
        val auditRepo: AuditLogRepository
    )

    // ---- TESTS A–R ----

    @Test
    fun testA_geminiTextRequestSseStreamingAndFinalResponse() = runTest {
        var capturedBody = ""
        var capturedUrl = ""
        val ssePayload = buildString {
            appendLine("""data: {"candidates":[{"content":{"parts":[{"text":"Hello! "}]}}]}""")
            appendLine("""data: {"candidates":[{"content":{"parts":[{"text":"I am MAYRA AI."}]},"finishReason":"STOP"}]}""")
        }
        val apiService = GeminiApiService(
            httpClient = mockHttpClient { req, body ->
                capturedUrl = req.url.toString()
                capturedBody = body
                buildResponse(req, 200, ssePayload, "text/event-stream")
            }
        )
        val (dispatcher, _, _) = createSimpleToolDispatcher()
        val brain = GeminiBrainEngine(
            apiService = apiService,
            keyStore = FakeApiKeyProvider(),
            preferencesStore = FakePreferencesProvider(),
            contextManager = ConversationContextManager(),
            taskPlanner = TaskPlanner(),
            toolRegistry = ToolRegistry(),
            toolDispatcher = dispatcher
        )
        val history = listOf(
            MessageEntity(conversationId = 1, role = "user", content = "First question"),
            MessageEntity(conversationId = 1, role = "model", content = "First reply")
        )
        val events = brain.respondStream("Who are you?", history).toList()
        val finals = events.filterIsInstance<BrainResponseEvent.FinalText>()
        assertEquals(1, finals.size)
        assertEquals("Hello! I am MAYRA AI.", finals.first().text)
        assertTrue(capturedUrl.contains("gemini-2.5-flash:streamGenerateContent?alt=sse"))
        assertTrue(capturedBody.contains("functionDeclarations"))
        assertTrue(capturedBody.contains("open_app"))
    }

    @Test
    fun testB_geminiApiErrorsAndMidStreamFailureAreReportedClearly() = runTest {
        val apiService = GeminiApiService(
            httpClient = mockHttpClient { req, _ ->
                buildResponse(
                    req,
                    429,
                    """{"error":{"message":"Quota exceeded for model"}}"""
                )
            }
        )
        val (dispatcher, _, _) = createSimpleToolDispatcher()
        val brain = GeminiBrainEngine(
            apiService,
            FakeApiKeyProvider(),
            FakePreferencesProvider(),
            ConversationContextManager(),
            TaskPlanner(),
            ToolRegistry(),
            dispatcher
        )
        val events = brain.respondStream("Explain quantum physics", emptyList()).toList()
        val failure = events.filterIsInstance<BrainResponseEvent.Failure>().firstOrNull()
        assertNotNull(failure)
        assertTrue(failure!!.message.contains("429"))

        // Verify promptFeedback blockReason & finishReason SAFETY are parsed as SSE errors
        val parser = GeminiSseParser()
        val blocked = parser.parseDataLine("""data: {"promptFeedback":{"blockReason":"SAFETY"}}""")
        assertTrue(blocked.first() is com.example.brain.GeminiStreamEvent.Error)
        val safetyFinish = parser.parseDataLine("""data: {"candidates":[{"finishReason":"SAFETY"}]}""")
        assertTrue(safetyFinish.first() is com.example.brain.GeminiStreamEvent.Error)
    }

    @Test
    fun testC_emptyResponseAndIncompatibleAudioModelProduceExplicitFailure() = runTest {
        val apiService = GeminiApiService(
            httpClient = mockHttpClient { req, _ ->
                buildResponse(req, 200, """data: {"candidates":[{"finishReason":"STOP"}]}""", "text/event-stream")
            }
        )
        val (dispatcher, _, _) = createSimpleToolDispatcher()
        val brain = GeminiBrainEngine(
            apiService,
            FakeApiKeyProvider(model = "gemini-2.5-flash"),
            FakePreferencesProvider(),
            ConversationContextManager(),
            TaskPlanner(),
            ToolRegistry(),
            dispatcher
        )
        val emptyEvents = brain.respondStream("Tell me something", emptyList()).toList()
        val emptyErr = emptyEvents.filterIsInstance<BrainResponseEvent.Failure>().firstOrNull()
        assertNotNull(emptyErr)
        assertTrue(emptyErr!!.message.contains("empty response"))

        // Guard against sending chat to TTS/Live model
        val ttsBrain = GeminiBrainEngine(
            apiService,
            FakeApiKeyProvider(model = "gemini-3.8-flash-tts"),
            FakePreferencesProvider(),
            ConversationContextManager(),
            TaskPlanner(),
            ToolRegistry(),
            dispatcher
        )
        val guardErr = ttsBrain.respondStream("Hi", emptyList()).filterIsInstance<BrainResponseEvent.Failure>().first()
        assertTrue(guardErr.message.contains("TTS/Live audio only"))
    }

    @Test
    fun testD_ttsAwaitsInitAndInvokesCompletionOnlyAfterUtteranceDoneCallback() = runTest(UnconfinedTestDispatcher()) {
        val fakeTts = FakeTtsAdapter(ready = true, autoCompleteOnSpeak = false)
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val engine = MayraTextToSpeechEngine(
            context = null,
            apiService = GeminiApiService(),
            keyStore = FakeApiKeyProvider(),
            preferencesStore = FakePreferencesProvider(),
            audioSessionManager = AudioSessionManager(null),
            ttsAdapter = fakeTts,
            mainDispatcher = dispatcher
        )
        var completed = false
        engine.speak("System diagnostic ready.") { completed = true }

        assertTrue(engine.status.value.systemTtsReady)
        assertTrue(engine.status.value.isSpeaking)
        assertFalse(completed) // MUST NOT mark completed before utterance callback fires!

        fakeTts.completeLastUtterance()
        assertTrue(completed)
        assertFalse(engine.status.value.isSpeaking)
        assertNotNull(engine.status.value.lastCompletedUtteranceId)
    }

    @Test
    fun testE_ttsSelectsBengaliAndEnglishLocalesAndSupportsPauseResumeStop() = runTest(UnconfinedTestDispatcher()) {
        val fakeTts = FakeTtsAdapter(ready = true, autoCompleteOnSpeak = true)
        val engine = MayraTextToSpeechEngine(
            context = null,
            apiService = GeminiApiService(),
            keyStore = FakeApiKeyProvider(),
            preferencesStore = FakePreferencesProvider(),
            audioSessionManager = AudioSessionManager(null),
            ttsAdapter = fakeTts,
            mainDispatcher = UnconfinedTestDispatcher(testScheduler)
        )
        engine.speak("হ্যাঁ, আমি শুনছি।")
        assertEquals("bn", fakeTts.spokenRequests.last().second.language)

        engine.speak("Opening YouTube now.")
        assertEquals("en", fakeTts.spokenRequests.last().second.language)

        // Verify pause/resume/stop state transitions
        fakeTts.autoCompleteOnSpeak = false
        engine.speak("Sentence one. Sentence two.")
        assertTrue(engine.status.value.isSpeaking)
        engine.pauseSpeaking()
        assertTrue(engine.status.value.isPaused)
        assertFalse(engine.status.value.isSpeaking)
        engine.resumeSpeaking()
        assertFalse(engine.status.value.isPaused)
        assertTrue(engine.status.value.isSpeaking)
        engine.stopSpeaking()
        assertFalse(engine.status.value.isSpeaking)
    }

    @Test
    fun testF_ttsInterruptsCurrentSpeechWhenNewCommandArrives() = runTest(UnconfinedTestDispatcher()) {
        val fakeTts = FakeTtsAdapter(ready = true, autoCompleteOnSpeak = false)
        val engine = MayraTextToSpeechEngine(
            context = null,
            apiService = GeminiApiService(),
            keyStore = FakeApiKeyProvider(),
            preferencesStore = FakePreferencesProvider(),
            audioSessionManager = AudioSessionManager(null),
            ttsAdapter = fakeTts,
            mainDispatcher = UnconfinedTestDispatcher(testScheduler)
        )
        var firstDone = false
        var secondDone = false
        engine.speak("First long sentence") { firstDone = true }
        val firstStopCount = fakeTts.stopCount

        engine.speak("Second priority answer") { secondDone = true }
        assertTrue(fakeTts.stopCount > firstStopCount)
        assertFalse(firstDone)

        fakeTts.completeLastUtterance()
        assertFalse(firstDone)
        assertTrue(secondDone)
    }

    @Test
    fun testG_speechRecognitionRetriesBusyMicAndReleasesAudioFocus() = runTest(UnconfinedTestDispatcher()) {
        val backend = FakeSpeechBackend(available = true)
        backend.scriptedHandler = { attempt, _, onReady, onPartial, onResult, onError ->
            if (attempt == 0) {
                onError(android.speech.SpeechRecognizer.ERROR_RECOGNIZER_BUSY, "Recognizer busy")
            } else {
                onReady()
                onPartial("Open")
                onResult("Open YouTube")
            }
        }
        val audioSession = AudioSessionManager(null)
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val stt = SpeechRecognitionEngine(null, audioSession, backend, dispatcher)

        var finalText = ""
        stt.startListening(
            language = AssistantLanguage.AUTO,
            onFinalResult = { finalText = it },
            onError = {}
        )
        testScheduler.advanceUntilIdle()

        assertEquals(2, backend.startLog.size)
        assertTrue(backend.destroyCount >= 1)
        assertEquals("Open YouTube", finalText)
        assertEquals(AudioOwner.IDLE, audioSession.state.value.owner)
    }

    @Test
    fun testH_wakePhraseMatcherDetectsHeyMayraEnglishAndBengaliVariants() {
        val matcher = WakePhraseMatcher()
        val r1 = matcher.match("Hey Mayra what time is it", sensitivity = 0.65f, cooldownMs = 2000L)
        assertTrue(r1.matched)
        assertEquals("hey mayra", r1.matchedPhrase)
        assertEquals("what time is it", r1.trailingCommand)

        matcher.resetCooldown()
        val r2 = matcher.match("হে মায়রা", sensitivity = 0.65f, cooldownMs = 2000L)
        assertTrue(r2.matched)
        assertEquals("হে মায়রা", r2.matchedPhrase)

        matcher.resetCooldown()
        val r3 = matcher.match("হেই মায়রা ইউটিউব খোলো", sensitivity = 0.65f, cooldownMs = 2000L)
        assertTrue(r3.matched)
        assertEquals("ইউটিউব খোলো", r3.trailingCommand)
    }

    @Test
    fun testI_wakeWordHandoffClosesAudioRecordBeforeSpeechRecognizerAndRunsFullVoicePipeline() = runTest(UnconfinedTestDispatcher()) {
        val testDispatcher = UnconfinedTestDispatcher(testScheduler)
        val audioSession = AudioSessionManager(null)
        val captureSource = FakeAudioCaptureSource(permissionGranted = true, openSucceeds = true, speechBurstMode = true)
        val dspEngine = WakeWordDspEngine(null, audioSession, captureSource, testDispatcher)
        val speechBackend = FakeSpeechBackend(available = true)
        val events = mutableListOf<String>()
        speechBackend.scriptedHandler = { attempt, _, onReady, _, onResult, _ ->
            events.add("STT_START_$attempt")
            onReady()
            if (attempt == 0) {
                // Wake recognition burst
                onResult("Hey Mayra")
            } else {
                // Command listening burst
                onResult("What time is it")
            }
        }
        val sttEngine = SpeechRecognitionEngine(null, audioSession, speechBackend, testDispatcher)
        val prefs = FakePreferencesProvider(
            MayraSettingsState(
                ttsEngineMode = TtsEngineMode.ON_DEVICE_SYSTEM,
                voiceResponseEnabled = true,
                wakeWordEnabled = true,
                microphoneEnabled = true,
                continuousConversation = false // stop after 1 turn to inspect clean return to WAKE_LISTENING
            )
        )
        val wakeCoord = WakeWordCoordinator(dspEngine, sttEngine, WakePhraseMatcher(), prefs, testDispatcher)
        val fakeTts = FakeTtsAdapter(ready = true, autoCompleteOnSpeak = true)
        val ttsEngine = MayraTextToSpeechEngine(
            null, GeminiApiService(), FakeApiKeyProvider(key = null), prefs, audioSession, fakeTts, testDispatcher
        )
        val (toolDispatcher, _, _) = createSimpleToolDispatcher(prefs)
        val brain = GeminiBrainEngine(
            GeminiApiService(), FakeApiKeyProvider(key = null), prefs,
            ConversationContextManager(), TaskPlanner(), ToolRegistry(), toolDispatcher
        )
        val convoRepo = ConversationRepository(FakeConversationDao())
        val auditRepo = AuditLogRepository(FakeAuditLogDao())

        val voiceMgr = VoiceConversationManager(
            sttEngine, ttsEngine, wakeCoord, brain, convoRepo, prefs, auditRepo, testDispatcher
        )
        voiceMgr.startWakeWordMonitoring()
        testScheduler.advanceUntilIdle()

        // Prove AudioCaptureSource closed BEFORE SpeechRecognizer started
        assertTrue(captureSource.closeCount >= 1)
        assertTrue(captureSource.eventTimeline.contains("AUDIO_CLOSE"))
        assertTrue(events.contains("STT_START_0"))
        assertTrue(events.contains("STT_START_1"))
        // Spoken ack + spoken time response
        assertTrue(fakeTts.spokenRequests.any { it.first.contains("Yes, I'm listening.") })
        assertTrue(fakeTts.spokenRequests.any { it.first.contains("Current time:") })
        // Check conversation stored
        assertEquals(2, convoRepo.getMessagesOnce(voiceMgr.state.value.activeConversationId!!).size)
        voiceMgr.stopListeningOnly()
    }

    @Test
    fun testJ_microphonePermissionDeniedSetsDiagnosticAndBlocksListeningSafely() = runTest(UnconfinedTestDispatcher()) {
        val testDispatcher = UnconfinedTestDispatcher(testScheduler)
        val captureSource = FakeAudioCaptureSource(permissionGranted = false)
        val dspEngine = WakeWordDspEngine(null, AudioSessionManager(null), captureSource, testDispatcher)

        dspEngine.startMonitoring({ 0.7f }, { true }, {})
        assertFalse(dspEngine.isMonitoring.value)
        assertEquals("RECORD_AUDIO permission not granted", dspEngine.lastError.value)
        assertEquals(0, captureSource.openCount)

        // Also test Microphone master switch OFF in VoiceConversationManager
        val prefs = FakePreferencesProvider(MayraSettingsState(microphoneEnabled = false))
        val stt = SpeechRecognitionEngine(null, AudioSessionManager(null), FakeSpeechBackend(), testDispatcher)
        val tts = MayraTextToSpeechEngine(null, GeminiApiService(), FakeApiKeyProvider(), prefs, AudioSessionManager(null), FakeTtsAdapter(), testDispatcher)
        val wake = WakeWordCoordinator(dspEngine, stt, WakePhraseMatcher(), prefs, testDispatcher)
        val (td, _, _) = createSimpleToolDispatcher(prefs)
        val brain = GeminiBrainEngine(GeminiApiService(), FakeApiKeyProvider(), prefs, ConversationContextManager(), TaskPlanner(), ToolRegistry(), td)
        val vm = VoiceConversationManager(stt, tts, wake, brain, ConversationRepository(FakeConversationDao()), prefs, AuditLogRepository(FakeAuditLogDao()), testDispatcher)

        vm.listenForCommand()
        assertEquals(VoicePipelinePhase.ERROR, vm.state.value.phase)
        assertTrue(vm.state.value.statusText.contains("Microphone"))
    }

    @Test
    fun testK_toolRegistryRegistersAll12ToolsAndGeminiFunctionCallLoopsCleanly() = runTest {
        val registry = ToolRegistry()
        val names = registry.registeredToolNames()
        assertEquals(12, names.size)
        assertTrue(
            names.containsAll(
                listOf(
                    "open_app", "search_apps", "get_device_info", "get_current_time",
                    "open_system_settings", "volume_control", "media_control",
                    "read_screen_ocr", "click_screen_element", "scroll_screen",
                    "navigate_back", "run_diagnostics_tier"
                )
            )
        )
        assertEquals(12, registry.buildFunctionDeclarations().size)

        var callCount = 0
        var followUpRequest = ""
        val apiService = GeminiApiService(
            httpClient = mockHttpClient { req, body ->
                callCount++
                if (callCount == 1) {
                    buildResponse(
                        req,
                        200,
                        """data: {"candidates":[{"content":{"parts":[{"functionCall":{"name":"get_device_info","args":{}}}]}}]}""",
                        "text/event-stream"
                    )
                } else {
                    followUpRequest = body
                    buildResponse(
                        req,
                        200,
                        """data: {"candidates":[{"content":{"parts":[{"text":"Your battery is at 82% and charging."}]},"finishReason":"STOP"}]}""",
                        "text/event-stream"
                    )
                }
            }
        )
        val (dispatcher, _, _) = createSimpleToolDispatcher()
        val brain = GeminiBrainEngine(
            apiService,
            FakeApiKeyProvider(),
            FakePreferencesProvider(),
            ConversationContextManager(),
            TaskPlanner(),
            registry,
            dispatcher
        )
        val events = brain.respondStream("Tell me the battery percentage", emptyList()).toList()
        val finalText = events.filterIsInstance<BrainResponseEvent.FinalText>().first()
        assertEquals("Your battery is at 82% and charging.", finalText.text)
        assertEquals(CommandExecutionStage.COMMAND_EXECUTED, dispatcher.lastOutcome.value?.stage)
        assertTrue(followUpRequest.contains("functionResponse"))
        assertTrue(followUpRequest.contains("Battery: 82%"))
    }

    @Test
    fun testL_toolDispatcherExecutesAppsTimeBatteryVolumeSettingsAndReportsFailures() = runTest {
        val (dispatcher, launched, _) = createSimpleToolDispatcher()

        val ytOutcome = dispatcher.dispatchWithOutcome(
            com.example.brain.GeminiFunctionCall("open_app", kotlinx.serialization.json.JsonObject(mapOf("app_name" to kotlinx.serialization.json.JsonPrimitive("YouTube"))))
        )
        assertTrue(ytOutcome.success)
        assertEquals(CommandExecutionStage.COMMAND_EXECUTED, ytOutcome.stage)
        assertTrue(launched.contains("YouTube"))

        val waOutcome = dispatcher.dispatchWithOutcome(
            com.example.brain.GeminiFunctionCall("open_app", kotlinx.serialization.json.JsonObject(mapOf("app_name" to kotlinx.serialization.json.JsonPrimitive("WhatsApp"))))
        )
        assertTrue(waOutcome.success)

        val missingOutcome = dispatcher.dispatchWithOutcome(
            com.example.brain.GeminiFunctionCall("open_app", kotlinx.serialization.json.JsonObject(mapOf("app_name" to kotlinx.serialization.json.JsonPrimitive("NonExistentAppXYZ"))))
        )
        assertFalse(missingOutcome.success)
        assertEquals(CommandExecutionStage.EXECUTION_FAILED, missingOutcome.stage)

        val timeOutcome = dispatcher.dispatchWithOutcome(
            com.example.brain.GeminiFunctionCall("get_current_time", kotlinx.serialization.json.JsonObject(emptyMap()))
        )
        assertTrue(timeOutcome.success)
        assertTrue(timeOutcome.message.contains("Current time:"))

        val volOutcome = dispatcher.dispatchWithOutcome(
            com.example.brain.GeminiFunctionCall("volume_control", kotlinx.serialization.json.JsonObject(mapOf("direction" to kotlinx.serialization.json.JsonPrimitive("up"))))
        )
        assertTrue(volOutcome.success)

        val settingsOutcome = dispatcher.dispatchWithOutcome(
            com.example.brain.GeminiFunctionCall("open_system_settings", kotlinx.serialization.json.JsonObject(mapOf("target" to kotlinx.serialization.json.JsonPrimitive("wifi"))))
        )
        assertTrue(settingsOutcome.success)

        val searchOutcome = dispatcher.dispatchWithOutcome(
            com.example.brain.GeminiFunctionCall("search_apps", kotlinx.serialization.json.JsonObject(mapOf("query" to kotlinx.serialization.json.JsonPrimitive("You"))))
        )
        assertTrue(searchOutcome.success)
        assertTrue(searchOutcome.message.contains("com.google.android.youtube"))
    }

    @Test
    fun testM_rootDetectionSeparatesAllThreeAuthorizationStates() = runTest {
        // State 1: No su binary
        val mgrNoRoot = RootSessionManager(listOf("/path/does/not/exist/su"))
        val stNoRoot = mgrNoRoot.probeRootSafely(RootAccessMode.READ_ONLY)
        assertEquals(RootAuthorizationState.ROOT_NOT_AVAILABLE, stNoRoot.authorizationState)
        assertFalse(stNoRoot.suBinaryPresent)

        // State 2: su binary present, not yet authorized
        val tempSu = File.createTempFile("fake_su", "")
        tempSu.deleteOnExit()
        val mgrHasSu = RootSessionManager(listOf(tempSu.absolutePath))
        val stNotAuth = mgrHasSu.probeRootSafely(RootAccessMode.READ_ONLY)
        assertEquals(RootAuthorizationState.ROOT_AVAILABLE_BUT_NOT_AUTHORIZED, stNotAuth.authorizationState)
        assertTrue(stNotAuth.suBinaryPresent)
        assertFalse(stNotAuth.rootGranted)

        // State 3: su -c id succeeds with uid=0
        val adapter = FakeSuAdapter(
            SuIdentityCheckResult(
                suExecutableFound = true,
                exitCode = 0,
                stdout = "uid=0(root) gid=0(root)",
                stderr = "",
                uidZeroVerified = true,
                suVersion = "27.0:MAGISKSU"
            )
        )
        val stAuthorized = mgrHasSu.requestAndVerifyRootAuthorization(adapter, RootAccessMode.READ_ONLY)
        assertEquals(RootAuthorizationState.ROOT_AUTHORIZED_AND_WORKING, stAuthorized.authorizationState)
        assertTrue(stAuthorized.rootGranted)
        assertEquals(0, stAuthorized.uid)
        assertTrue(stAuthorized.sessionActive)
    }

    @Test
    fun testN_rootPermissionRequestAndAllowlistPolicyAreEnforcedAndAudited() = runTest {
        val tempSu = File.createTempFile("fake_su_auth", "")
        tempSu.deleteOnExit()
        val sessionMgr = RootSessionManager(listOf(tempSu.absolutePath))
        val suAdapter = FakeSuAdapter()
        val prefs = FakePreferencesProvider(MayraSettingsState(rootAccessMode = RootAccessMode.READ_ONLY, requirePrivilegedConfirmation = true))
        val auditDao = FakeAuditLogDao()
        val auditRepo = AuditLogRepository(auditDao)
        val engine = RootExecutionEngine(sessionMgr, suAdapter, prefs, auditRepo)

        val authStatus = engine.requestRootAccess(userInitiated = true)
        assertEquals(RootAuthorizationState.ROOT_AUTHORIZED_AND_WORKING, authStatus.authorizationState)
        assertTrue(auditDao.items.any { it.category == "ROOT_SU" && it.outcome == "SUCCESS" })

        // Unconfirmed call must be blocked
        val blockedUnconfirmed = engine.executeRestrictedCommand(RestrictedRootCommandId.READ_KERNEL_VERSION, userConfirmed = false)
        assertTrue(blockedUnconfirmed.isFailure)

        // Advanced command must be blocked under READ_ONLY mode
        val blockedMode = engine.executeRestrictedCommand(RestrictedRootCommandId.REFRESH_MEDIA_SCAN, userConfirmed = true)
        assertTrue(blockedMode.isFailure)

        // Confirmed READ_ONLY allowlisted command succeeds
        val ok = engine.executeRestrictedCommand(RestrictedRootCommandId.READ_KERNEL_VERSION, userConfirmed = true)
        assertTrue(ok.isSuccess)
    }

    @Test
    fun testO_rootRevocationTransitionsStateAndReconnectRestoresSession() = runTest {
        val tempSu = File.createTempFile("fake_su_rev", "")
        tempSu.deleteOnExit()
        val sessionMgr = RootSessionManager(listOf(tempSu.absolutePath))
        val suAdapter = FakeSuAdapter()
        val prefs = FakePreferencesProvider(MayraSettingsState(rootAccessMode = RootAccessMode.READ_ONLY, requirePrivilegedConfirmation = true))
        val engine = RootExecutionEngine(sessionMgr, suAdapter, prefs, AuditLogRepository(FakeAuditLogDao()))

        assertEquals(RootAuthorizationState.ROOT_AUTHORIZED_AND_WORKING, engine.requestRootAccess().authorizationState)

        // Simulate user revoking root in Magisk mid-session
        suAdapter.commandResult = Result.failure(IllegalStateException("Permission denied by root manager (exit=1)"))
        val res = engine.executeRestrictedCommand(RestrictedRootCommandId.READ_KERNEL_VERSION, userConfirmed = true)
        assertTrue(res.isFailure)
        assertEquals(RootAuthorizationState.ROOT_AVAILABLE_BUT_NOT_AUTHORIZED, sessionMgr.status.value.authorizationState)
        assertFalse(sessionMgr.status.value.sessionActive)

        // Reconnect restores session
        suAdapter.commandResult = Result.success("6.1.75")
        val reconnected = engine.requestRootAccess(userInitiated = true)
        assertEquals(RootAuthorizationState.ROOT_AUTHORIZED_AND_WORKING, reconnected.authorizationState)
        assertTrue(reconnected.sessionActive)
    }

    @Test
    fun testP_shizukuAndStandardFallbackPreserveStrictTierOrdering() = runTest {
        val prefs = FakePreferencesProvider(MayraSettingsState(rootAccessMode = RootAccessMode.ADVANCED))
        val (_, _, providerWithShizuku) = createSimpleToolDispatcher(prefs = prefs, shizukuReady = true)
        val shizukuResult = providerWithShizuku.queryBatteryDiagnosticsWithFallback(userConfirmedRoot = false)
        assertEquals(ExecutionTier.SHIZUKU, shizukuResult.tierUsed)

        val (_, _, providerStandardOnly) = createSimpleToolDispatcher(prefs = prefs, shizukuReady = false)
        val standardResult = providerStandardOnly.queryBatteryDiagnosticsWithFallback(userConfirmedRoot = false)
        assertEquals(ExecutionTier.STANDARD, standardResult.tierUsed)
        assertTrue(standardResult.output.contains("Battery 82%"))
    }

    @Test
    fun testQ_conversationPersistenceAndMultiTurnRoleNormalizationWorkTogether() = runTest {
        val dao = FakeConversationDao()
        val repo = ConversationRepository(dao)
        val convId = repo.createConversation("Voice Chat")
        repo.addMessage(convId, "user", "Hi Mayra", isVoiceInput = true)
        repo.addMessage(convId, "user", "How is battery?", isVoiceInput = true)
        repo.addMessage(convId, "model", "Battery is 82%.")
        val msgs = repo.getMessagesOnce(convId)
        assertEquals(3, msgs.size)

        val turns = ConversationContextManager().selectContextWindow(msgs, maxTokenBudget = 1000)
        assertEquals(3, turns.size)

        var serializedRequest = ""
        val apiService = GeminiApiService(
            httpClient = mockHttpClient { req, body ->
                serializedRequest = body
                buildResponse(req, 200, """data: {"candidates":[{"content":{"parts":[{"text":"Merged ok"}]}}]}""", "text/event-stream")
            }
        )
        apiService.streamGenerateContent("AIzaSyTest12345", "gemini-2.5-flash", turns, "System").toList()
        // Consecutive user turns should be merged cleanly into one user content block before model turn
        assertTrue(serializedRequest.contains("""Hi Mayra\nHow is battery?"""))
    }

    @Test
    fun testR_audioFocusAndResourcesCleanUpProperlyOnStop() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val audioSession = AudioSessionManager(null)
        val captureSource = FakeAudioCaptureSource(permissionGranted = true, openSucceeds = true, speechBurstMode = false)
        val dspEngine = WakeWordDspEngine(null, audioSession, captureSource, dispatcher)
        val speechBackend = FakeSpeechBackend()
        val stt = SpeechRecognitionEngine(null, audioSession, speechBackend, dispatcher)
        val prefs = FakePreferencesProvider()
        val wakeCoord = WakeWordCoordinator(dspEngine, stt, WakePhraseMatcher(), prefs, dispatcher)
        val tts = MayraTextToSpeechEngine(
            null, GeminiApiService(), FakeApiKeyProvider(), prefs, audioSession, FakeTtsAdapter(autoCompleteOnSpeak = false), dispatcher
        )
        val (td, _, _) = createSimpleToolDispatcher(prefs)
        val brain = GeminiBrainEngine(GeminiApiService(), FakeApiKeyProvider(), prefs, ConversationContextManager(), TaskPlanner(), ToolRegistry(), td)
        val voiceMgr = VoiceConversationManager(stt, tts, wakeCoord, brain, ConversationRepository(FakeConversationDao()), prefs, AuditLogRepository(FakeAuditLogDao()), dispatcher)

        voiceMgr.startWakeWordMonitoring()
        assertTrue(dspEngine.isMonitoring.value)
        assertEquals(AudioOwner.WAKE_DSP, audioSession.state.value.owner)

        voiceMgr.stopListeningOnly()
        assertFalse(dspEngine.isMonitoring.value)
        assertTrue(captureSource.closeCount >= 1)
        assertTrue(speechBackend.stopCount >= 1)
        assertEquals(VoicePipelinePhase.STOPPED, voiceMgr.state.value.phase)
        assertEquals(AudioOwner.IDLE, audioSession.state.value.owner)
        assertTrue(audioSession.state.value.lastCleanupAtMs > 0L)
        assertEquals(RgbAssistantState.STOPPED, RgbEdgeStateCoordinator.uiState.value.state)
    }
}
