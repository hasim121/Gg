package com.example.brain

import com.example.core.database.AuditLogRepository
import com.example.core.database.MessageEntity
import com.example.core.security.ApiKeyProvider
import com.example.core.settings.AssistantLanguage
import com.example.core.settings.PreferencesProvider
import com.example.device.AppLaunchResult
import com.example.device.ApplicationDiscoveryEngine
import com.example.device.ApplicationLaunchEngine
import com.example.device.DeviceController
import com.example.privilege.root.RootCapabilityProvider
import com.example.screen.AccessibilityBridge
import com.example.screen.ScreenRedactionEngine
import com.example.screen.ScreenUnderstandingTool
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ConversationContextManager {
    fun buildSystemInstruction(language: AssistantLanguage, screenContextAvailable: Boolean): String {
        val langDirective = when (language) {
            AssistantLanguage.BENGALI -> "Respond primarily in natural, warm, conversational Bengali unless the user explicitly asks for English."
            AssistantLanguage.ENGLISH -> "Respond in natural, clear, conversational English."
            AssistantLanguage.AUTO -> "Detect the user's language (Bengali, English, or mixed Banglish) and respond naturally in the same language and tone."
        }
        return buildString {
            appendLine("You are MAYRA AI, a natural-speaking, highly capable Android voice and device assistant.")
            appendLine(langDirective)
            appendLine("Remember previous turns in the conversation and understand follow-up references like 'এবার বলো কী করতে হবে' or 'click that button'.")
            appendLine("Use registered tools whenever the user asks to open/search apps, check battery/device info, tell the time, change volume, open settings, or inspect/interact with the screen.")
            appendLine("Never claim a command succeeded unless the tool output actually reported success. Never claim to bypass Android security, passwords, OTPs, or FLAG_SECURE protections.")
            if (screenContextAvailable) {
                appendLine("Screen understanding is currently available via read_screen_ocr if the user asks about their screen.")
            }
        }.trim()
    }

    fun selectContextWindow(
        messages: List<MessageEntity>,
        maxTokenBudget: Int = 6000
    ): List<GeminiChatTurn> {
        var remaining = maxTokenBudget
        val selected = mutableListOf<GeminiChatTurn>()
        for (msg in messages.asReversed()) {
            if (msg.role != "user" && msg.role != "model") continue
            val cost = (msg.content.length / 4).coerceAtLeast(1)
            if (selected.isNotEmpty() && remaining - cost < 0) break
            remaining -= cost
            selected.add(GeminiChatTurn(msg.role, msg.content))
        }
        return selected.asReversed()
    }
}

class TaskPlanner {
    fun detectFastLocalIntent(userInput: String): PlannedIntent? {
        val clean = userInput.trim()
        val low = clean.lowercase()

        val openPatterns = listOf(
            Regex("""^(?:hey\s+mayra\s*,?\s*)?(?:open|launch|start)\s+(.+)$""", RegexOption.IGNORE_CASE),
            Regex("""^(?:মায়রা\s*,?\s*|হে\s+মায়রা\s*,?\s*|হেই\s+মায়রা\s*,?\s*)?(.+?)\s+(?:খোলো|খুলো|ওপেন করো|চালু করো)$""")
        )
        for (rx in openPatterns) {
            val m = rx.find(clean)
            if (m != null) {
                val target = m.groupValues[1].trim()
                if (target.isNotEmpty() && target.length <= 40) {
                    return if (target.lowercase() in listOf("settings", "সেটিংস", "wifi settings", "bluetooth settings")) {
                        PlannedIntent.OpenSettings(target)
                    } else {
                        PlannedIntent.OpenApp(target)
                    }
                }
            }
        }

        if (low.contains("what time is it") || low.contains("current time") || low.contains("কয়টা বাজে") || low.contains("সময় কত")) {
            return PlannedIntent.QueryTime
        }
        if (low.contains("battery percentage") || low.contains("battery level") || low.contains("ব্যাটারি কত")) {
            return PlannedIntent.QueryBattery
        }
        if (low.contains("increase volume") || low.contains("volume up") || low.contains("ভলিউম বাড়াও")) {
            return PlannedIntent.AdjustVolume("up")
        }
        if (low.contains("decrease volume") || low.contains("volume down") || low.contains("ভলিউম কমাও")) {
            return PlannedIntent.AdjustVolume("down")
        }
        if (low.contains("আমার স্ক্রিন") || low.contains("স্ক্রিনে কী") || low.contains("what is on my screen") || low.contains("read my screen") || low.contains("explain the current screen")) {
            return PlannedIntent.InspectScreen(clean)
        }
        return null
    }

    sealed interface PlannedIntent {
        data class OpenApp(val appQuery: String) : PlannedIntent
        data class OpenSettings(val target: String) : PlannedIntent
        data object QueryTime : PlannedIntent
        data object QueryBattery : PlannedIntent
        data class AdjustVolume(val direction: String) : PlannedIntent
        data class InspectScreen(val originalQuery: String) : PlannedIntent
    }
}

class ToolRegistry {
    /**
     * All 12 registered MAYRA AI tools exposed to Gemini Function Calling.
     */
    fun registeredToolNames(): List<String> = listOf(
        "open_app",
        "search_apps",
        "get_device_info",
        "get_current_time",
        "open_system_settings",
        "volume_control",
        "media_control",
        "read_screen_ocr",
        "click_screen_element",
        "scroll_screen",
        "navigate_back",
        "run_diagnostics_tier"
    )

    fun buildFunctionDeclarations(): JsonArray {
        return buildJsonArray {
            add(tool("open_app", "Launch an installed Android application by English or Bengali name.", mapOf("app_name" to "Application name or package")))
            add(tool("search_apps", "Search installed applications on the phone.", mapOf("query" to "Search keyword")))
            add(tool("get_device_info", "Get battery percentage, charging status, storage, device model, Android version, network, and media volume.", emptyMap()))
            add(tool("get_current_time", "Get the current local device date and time.", emptyMap()))
            add(tool("open_system_settings", "Open an Android system settings page (wifi, bluetooth, accessibility, battery, notifications, overlay, settings).", mapOf("target" to "Settings target name")))
            add(tool("volume_control", "Adjust media volume (up, down, mute, unmute).", mapOf("direction" to "up, down, mute, or unmute")))
            add(tool("media_control", "Control media playback (play, pause, toggle, next, previous).", mapOf("command" to "Media command")))
            add(tool("read_screen_ocr", "Read visible screen text and UI elements using consented OCR & Accessibility.", emptyMap()))
            add(tool("click_screen_element", "Click a visible non-sensitive UI element on screen by label (requires confirmation for sensitive actions).", mapOf("label" to "Button or element text")))
            add(tool("scroll_screen", "Scroll the active screen up or down.", mapOf("direction" to "up or down")))
            add(tool("navigate_back", "Navigate back to the previous screen.", emptyMap()))
            add(tool("run_diagnostics_tier", "Query device battery diagnostics using Root->Shizuku->Standard fallback.", emptyMap()))
        }
    }

    private fun tool(name: String, description: String, params: Map<String, String>): JsonObject {
        return buildJsonObject {
            put("name", name)
            put("description", description)
            if (params.isNotEmpty()) {
                put(
                    "parameters",
                    buildJsonObject {
                        put("type", "OBJECT")
                        put(
                            "properties",
                            buildJsonObject {
                                params.forEach { (k, desc) ->
                                    put(
                                        k,
                                        buildJsonObject {
                                            put("type", "STRING")
                                            put("description", desc)
                                        }
                                    )
                                }
                            }
                        )
                        put(
                            "required",
                            buildJsonArray {
                                params.keys.forEach { add(JsonPrimitive(it)) }
                            }
                        )
                    }
                )
            }
        }
    }
}

class ToolPermissionManager(
    private val preferencesStore: PreferencesProvider,
    private val redactionEngine: ScreenRedactionEngine
) {
    suspend fun checkToolExecutionAllowed(toolName: String, args: JsonObject, userConfirmed: Boolean): Result<Unit> {
        if (toolName == "click_screen_element") {
            val label = args["label"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (redactionEngine.isSensitiveActionText(label) && !userConfirmed) {
                return Result.failure(SecurityException("Action '$label' affects sensitive/payment UI and requires explicit confirmation."))
            }
        }
        if (toolName == "run_diagnostics_tier") {
            val prefs = preferencesStore.current()
            if (prefs.requirePrivilegedConfirmation && !userConfirmed) {
                // Safe: falls back to Shizuku/Standard without root execution
                return Result.success(Unit)
            }
        }
        return Result.success(Unit)
    }
}

class ToolDispatcher(
    private val appDiscovery: ApplicationDiscoveryEngine,
    private val appLauncher: ApplicationLaunchEngine,
    private val deviceController: DeviceController,
    private val screenTool: ScreenUnderstandingTool,
    private val rootCapabilityProvider: RootCapabilityProvider,
    private val permissionManager: ToolPermissionManager,
    private val auditLogRepository: AuditLogRepository
) {
    private val _lastOutcome = MutableStateFlow<ToolDispatchOutcome?>(null)
    val lastOutcome: StateFlow<ToolDispatchOutcome?> = _lastOutcome.asStateFlow()

    suspend fun dispatchWithOutcome(
        call: GeminiFunctionCall,
        userConfirmedSensitive: Boolean = false
    ): ToolDispatchOutcome {
        _lastOutcome.value = ToolDispatchOutcome(
            stage = CommandExecutionStage.COMMAND_RECEIVED,
            toolName = call.name,
            message = "Received ${call.name}",
            success = true
        )

        val permCheck = permissionManager.checkToolExecutionAllowed(call.name, call.args, userConfirmedSensitive)
        if (permCheck.isFailure) {
            val msg = permCheck.exceptionOrNull()?.message ?: "Permission denied"
            auditLogRepository.log("TOOL", call.name, msg, "DENIED")
            val denied = ToolDispatchOutcome(
                stage = CommandExecutionStage.EXECUTION_FAILED,
                toolName = call.name,
                message = msg,
                success = false
            )
            _lastOutcome.value = denied
            return denied
        }

        _lastOutcome.value = ToolDispatchOutcome(
            stage = CommandExecutionStage.COMMAND_UNDERSTOOD,
            toolName = call.name,
            message = "Executing ${call.name}",
            success = true
        )

        val executionResult: Pair<Boolean, String> = withTimeoutOrNull(12_000L) {
            runCatching { executeToolInternal(call, userConfirmedSensitive) }
                .getOrElse { false to "Execution failed (${call.name}): ${it.localizedMessage ?: "Unknown error"}" }
        } ?: (false to "Tool '${call.name}' timed out after 12s.")

        val stage = if (executionResult.first) CommandExecutionStage.COMMAND_EXECUTED else CommandExecutionStage.EXECUTION_FAILED
        val outcome = ToolDispatchOutcome(
            stage = stage,
            toolName = call.name,
            message = executionResult.second,
            success = executionResult.first
        )
        _lastOutcome.value = outcome
        auditLogRepository.log(
            category = "TOOL",
            action = "${call.name}:${stage.name}",
            detail = executionResult.second.take(220),
            outcome = if (executionResult.first) "SUCCESS" else "FAILED"
        )
        return outcome
    }

    suspend fun dispatch(call: GeminiFunctionCall, userConfirmedSensitive: Boolean = false): String {
        val outcome = dispatchWithOutcome(call, userConfirmedSensitive)
        return "[${outcome.stage.name}] ${outcome.message}"
    }

    private suspend fun executeToolInternal(
        call: GeminiFunctionCall,
        userConfirmedSensitive: Boolean
    ): Pair<Boolean, String> {
        return when (call.name) {
            "open_app" -> {
                val name = call.args["app_name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                when (val res = appLauncher.launchAppByNameOrPackage(name)) {
                    is AppLaunchResult.Launched -> true to "Opened ${res.appName} (${res.packageName})."
                    is AppLaunchResult.NotFound -> false to "Could not find an installed app matching '${res.requestedName}'."
                    is AppLaunchResult.Failed -> false to "Failed to open app: ${res.reason}"
                }
            }
            "search_apps" -> {
                val query = call.args["query"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val matches = appDiscovery.discoverApps(query = query).take(10)
                if (matches.isEmpty()) false to "No installed apps matched '$query'."
                else true to matches.joinToString("\n") { "- ${it.label} (${it.packageName})" }
            }
            "get_device_info" -> {
                val t = deviceController.getDeviceTelemetry()
                true to "Device: ${t.manufacturer} ${t.deviceModel}, Android ${t.androidVersion} (SDK ${t.sdkInt}), Battery: ${t.batteryPercent}% (Charging=${t.isCharging}), Storage: ${"%.1f".format(t.freeStorageGb)}/${"%.1f".format(t.totalStorageGb)} GB free, Network: ${t.networkStatus}, Media Volume: ${t.mediaVolumePercent}%."
            }
            "get_current_time" -> {
                val fmt = SimpleDateFormat("EEEE, d MMM yyyy, hh:mm:ss a", Locale.getDefault())
                true to "Current time: ${fmt.format(Date())}"
            }
            "open_system_settings" -> {
                val target = call.args["target"]?.jsonPrimitive?.contentOrNull ?: "settings"
                val res = deviceController.openSystemSettings(target)
                res.isSuccess to res.getOrElse { it.localizedMessage ?: "Failed to open settings" }
            }
            "volume_control" -> {
                val dir = call.args["direction"]?.jsonPrimitive?.contentOrNull ?: "up"
                val msg = deviceController.adjustVolume(dir)
                val ok = !msg.startsWith("Audio service unavailable") && !msg.startsWith("Unsupported")
                ok to msg
            }
            "media_control" -> {
                val cmd = call.args["command"]?.jsonPrimitive?.contentOrNull ?: "toggle"
                val msg = deviceController.controlMediaPlayback(cmd)
                val ok = !msg.startsWith("Audio service unavailable") && !msg.startsWith("Unsupported")
                ok to msg
            }
            "read_screen_ocr" -> {
                val summary = screenTool.readScreenForAssistant()
                val blocked = summary.contains("Enable Screen Capture or Accessibility") || summary.startsWith("Blocked:")
                !blocked to summary
            }
            "click_screen_element" -> {
                val label = call.args["label"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val res = AccessibilityBridge.clickElementMatching(label, userConfirmedSensitive)
                res.isSuccess to res.getOrElse { it.localizedMessage ?: "Click failed" }
            }
            "scroll_screen" -> {
                val dir = call.args["direction"]?.jsonPrimitive?.contentOrNull ?: "down"
                val res = AccessibilityBridge.scrollScreen(dir)
                res.isSuccess to res.getOrElse { it.localizedMessage ?: "Scroll failed" }
            }
            "navigate_back" -> {
                val res = AccessibilityBridge.navigateBack()
                res.isSuccess to res.getOrElse { it.localizedMessage ?: "Back navigation failed" }
            }
            "run_diagnostics_tier" -> {
                val res = rootCapabilityProvider.queryBatteryDiagnosticsWithFallback(userConfirmedSensitive)
                true to "[Tier: ${res.tierUsed}] ${res.output}"
            }
            else -> false to "Unknown tool '${call.name}'."
        }
    }
}

sealed interface BrainResponseEvent {
    data class PartialText(val fullTextSoFar: String) : BrainResponseEvent
    data class ToolStatus(val status: String) : BrainResponseEvent
    data class FinalText(val text: String, val modelUsed: String) : BrainResponseEvent
    data class Failure(val message: String) : BrainResponseEvent
}

class GeminiBrainEngine(
    private val apiService: GeminiApiService,
    private val keyStore: ApiKeyProvider,
    private val preferencesStore: PreferencesProvider,
    private val contextManager: ConversationContextManager,
    private val taskPlanner: TaskPlanner,
    private val toolRegistry: ToolRegistry,
    private val toolDispatcher: ToolDispatcher
) {
    fun respondStream(
        userMessage: String,
        history: List<MessageEntity>,
        screenContextAvailable: Boolean = false
    ): Flow<BrainResponseEvent> = flow {
        val cleanInput = userMessage.trim()
        if (cleanInput.isEmpty()) {
            emit(BrainResponseEvent.Failure("Please say or type a message."))
            return@flow
        }

        // Fast local device execution when Gemini API key isn't configured yet
        val apiKey = keyStore.getActiveApiKey()
        if (apiKey.isNullOrBlank()) {
            val fastIntent = taskPlanner.detectFastLocalIntent(cleanInput)
            val offlineCall = when (fastIntent) {
                is TaskPlanner.PlannedIntent.OpenApp ->
                    GeminiFunctionCall("open_app", JsonObject(mapOf("app_name" to JsonPrimitive(fastIntent.appQuery))))
                is TaskPlanner.PlannedIntent.OpenSettings ->
                    GeminiFunctionCall("open_system_settings", JsonObject(mapOf("target" to JsonPrimitive(fastIntent.target))))
                TaskPlanner.PlannedIntent.QueryTime ->
                    GeminiFunctionCall("get_current_time", JsonObject(emptyMap()))
                TaskPlanner.PlannedIntent.QueryBattery ->
                    GeminiFunctionCall("get_device_info", JsonObject(emptyMap()))
                is TaskPlanner.PlannedIntent.AdjustVolume ->
                    GeminiFunctionCall("volume_control", JsonObject(mapOf("direction" to JsonPrimitive(fastIntent.direction))))
                else -> null
            }
            if (offlineCall != null) {
                val outcome = toolDispatcher.dispatchWithOutcome(offlineCall)
                if (outcome.success) {
                    emit(BrainResponseEvent.FinalText(outcome.message, "local-device-tool"))
                } else {
                    emit(BrainResponseEvent.Failure(outcome.message))
                }
                return@flow
            }
            emit(
                BrainResponseEvent.Failure(
                    "Gemini API key is not configured yet. Open Settings → AI Configuration → Gemini API to add your key."
                )
            )
            return@flow
        }

        val prefs = preferencesStore.current()
        val selectedModel = keyStore.getSelectedModel()

        // Guard against text-chat requests sent to TTS-only or Live-only models without silently switching model
        if (selectedModel.contains("tts", ignoreCase = true) || selectedModel.contains("live", ignoreCase = true)) {
            emit(
                BrainResponseEvent.Failure(
                    "Selected model '$selectedModel' is for TTS/Live audio only. Please select 'gemini-2.5-flash' or 'gemini-2.5-pro' in Settings → AI Configuration → Gemini API."
                )
            )
            return@flow
        }

        val systemInstruction = contextManager.buildSystemInstruction(prefs.preferredLanguage, screenContextAvailable)
        val turns = contextManager.selectContextWindow(history).toMutableList()
        if (turns.lastOrNull()?.role != "user" || turns.lastOrNull()?.text != cleanInput) {
            turns.add(GeminiChatTurn("user", cleanInput))
        }

        // Proactively enrich context with redacted screen snapshot if user asks about screen
        val planned = taskPlanner.detectFastLocalIntent(cleanInput)
        if (planned is TaskPlanner.PlannedIntent.InspectScreen) {
            emit(BrainResponseEvent.ToolStatus("Analyzing screen with privacy redaction..."))
            val screenOutcome = toolDispatcher.dispatchWithOutcome(GeminiFunctionCall("read_screen_ocr", JsonObject(emptyMap())))
            turns[turns.lastIndex] = GeminiChatTurn(
                "user",
                "$cleanInput\n\n[Consented Screen Snapshot (${screenOutcome.stage.name})]\n${screenOutcome.message}"
            )
        }

        val declarations = toolRegistry.buildFunctionDeclarations()
        val accumulated = StringBuilder()
        val pendingToolCalls = mutableListOf<GeminiFunctionCall>()
        var streamError: String? = null

        apiService.streamGenerateContent(
            apiKey = apiKey,
            modelId = selectedModel,
            turns = turns,
            systemInstruction = systemInstruction,
            toolDeclarations = declarations
        ).collect { event ->
            when (event) {
                is GeminiStreamEvent.TextDelta -> {
                    accumulated.append(event.text)
                    emit(BrainResponseEvent.PartialText(accumulated.toString()))
                }
                is GeminiStreamEvent.FunctionCall -> pendingToolCalls.add(event.call)
                is GeminiStreamEvent.Error -> streamError = event.message
                GeminiStreamEvent.Completed -> Unit
            }
        }

        val initialError = streamError
        if (initialError != null && pendingToolCalls.isEmpty()) {
            val partial = accumulated.toString().trim()
            val fullErr = if (partial.isNotEmpty()) "$partial\n\n[Stream interrupted: $initialError]" else initialError
            emit(BrainResponseEvent.Failure(fullErr))
            return@flow
        }

        if (pendingToolCalls.isNotEmpty()) {
            val outcomes = mutableListOf<ToolDispatchOutcome>()
            for (fc in pendingToolCalls) {
                emit(BrainResponseEvent.ToolStatus("Running ${fc.name}..."))
                val out = toolDispatcher.dispatchWithOutcome(fc)
                outcomes.add(out)
                emit(BrainResponseEvent.ToolStatus("${fc.name}: ${out.stage.name}"))
                turns.add(GeminiChatTurn(role = "model", text = "", functionCall = fc))
                turns.add(
                    GeminiChatTurn(
                        role = "user",
                        text = "",
                        functionResponseName = fc.name,
                        functionResponseResult = "[${out.stage.name}] ${out.message}"
                    )
                )
            }

            val followUpBuf = StringBuilder()
            var followUpErr: String? = null
            apiService.streamGenerateContent(
                apiKey = apiKey,
                modelId = selectedModel,
                turns = turns,
                systemInstruction = systemInstruction,
                toolDeclarations = null
            ).collect { event ->
                when (event) {
                    is GeminiStreamEvent.TextDelta -> {
                        followUpBuf.append(event.text)
                        emit(BrainResponseEvent.PartialText(followUpBuf.toString()))
                    }
                    is GeminiStreamEvent.Error -> followUpErr = event.message
                    else -> Unit
                }
            }
            val finalFollow = followUpBuf.toString().trim()
            if (finalFollow.isNotEmpty()) {
                emit(BrainResponseEvent.FinalText(finalFollow, selectedModel))
            } else {
                val summary = outcomes.joinToString("\n") { "${it.stage.name}: ${it.message}" }
                if (outcomes.all { !it.success } && followUpErr != null) {
                    emit(BrainResponseEvent.Failure("$summary\n$followUpErr"))
                } else {
                    emit(BrainResponseEvent.FinalText(summary, selectedModel))
                }
            }
        } else {
            val finalOutput = accumulated.toString().trim()
            if (finalOutput.isNotEmpty()) {
                emit(BrainResponseEvent.FinalText(finalOutput, selectedModel))
            } else {
                emit(BrainResponseEvent.Failure("Gemini returned an empty response."))
            }
        }
    }
}
