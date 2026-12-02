package com.example.brain

import kotlinx.serialization.json.JsonObject

data class GeminiModelInfo(
    val id: String,
    val displayName: String,
    val description: String = "",
    val supportedMethods: List<String> = emptyList(),
    val supportsGenerateContent: Boolean = false,
    val supportsTts: Boolean = false,
    val supportsLiveApi: Boolean = false
)

sealed interface GeminiAuthResult {
    data class Valid(
        val models: List<GeminiModelInfo>,
        val message: String = "Authenticated with Google Gemini API"
    ) : GeminiAuthResult

    data class EmptyKey(val message: String = "API key is empty.") : GeminiAuthResult
    data class InvalidCredentials(val httpCode: Int, val message: String) : GeminiAuthResult
    data class PermissionRestricted(val httpCode: Int, val message: String) : GeminiAuthResult
    data class ApiConfigurationError(val httpCode: Int, val message: String) : GeminiAuthResult
    data class ModelUnavailable(val httpCode: Int, val message: String) : GeminiAuthResult
    data class QuotaExceeded429(val message: String) : GeminiAuthResult
    data class NetworkFailure(val message: String) : GeminiAuthResult
    data class Timeout(val message: String) : GeminiAuthResult
    data class UnknownError(val httpCode: Int, val message: String) : GeminiAuthResult
}

data class GeminiFunctionCall(
    val name: String,
    val args: JsonObject
)

sealed interface GeminiStreamEvent {
    data class TextDelta(val text: String) : GeminiStreamEvent
    data class FunctionCall(val call: GeminiFunctionCall) : GeminiStreamEvent
    data object Completed : GeminiStreamEvent
    data class Error(val message: String, val authFailure: GeminiAuthResult? = null) : GeminiStreamEvent
}

data class GeminiChatTurn(
    val role: String, // "user" or "model"
    val text: String,
    val functionCall: GeminiFunctionCall? = null,
    val functionResponseName: String? = null,
    val functionResponseResult: String? = null
)

data class GeminiTtsAudioResult(
    val audioBytes: ByteArray,
    val mimeType: String,
    val sampleRateHz: Int
)

enum class CommandExecutionStage {
    COMMAND_RECEIVED,
    COMMAND_UNDERSTOOD,
    COMMAND_EXECUTED,
    EXECUTION_FAILED
}

data class ToolDispatchOutcome(
    val stage: CommandExecutionStage,
    val toolName: String,
    val message: String,
    val success: Boolean,
    val timestampMs: Long = System.currentTimeMillis()
)
