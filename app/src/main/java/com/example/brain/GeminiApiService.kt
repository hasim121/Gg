package com.example.brain

import android.util.Base64
import com.example.core.security.SecureApiKeyStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

class GeminiApiService(
    private val sseParser: GeminiSseParser = GeminiSseParser(),
    val httpClient: OkHttpClient = defaultHttpClient()
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun verifyKeyAndFetchModels(rawApiKey: String): GeminiAuthResult = withContext(Dispatchers.IO) {
        val apiKey = SecureApiKeyStore.normalizeCredential(rawApiKey)
            ?: return@withContext GeminiAuthResult.EmptyKey("Please enter a Gemini API key.")

        val request = Request.Builder()
            .url("${BASE_URL}models?pageSize=100")
            .get()
            .addHeader(API_KEY_HEADER, apiKey)
            .build()

        try {
            httpClient.newCall(request).execute().use { response ->
                val bodyString = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext classifyHttpError(response.code, bodyString)
                }
                val models = parseModelCatalog(bodyString)
                GeminiAuthResult.Valid(
                    models = models,
                    message = "Connected (${models.size} compatible models available)"
                )
            }
        } catch (e: SocketTimeoutException) {
            GeminiAuthResult.Timeout("Request timed out while contacting Gemini API: ${e.message}")
        } catch (e: UnknownHostException) {
            GeminiAuthResult.NetworkFailure("No internet connection or DNS lookup failed.")
        } catch (e: IOException) {
            GeminiAuthResult.NetworkFailure("Network error: ${e.localizedMessage ?: "Connection failed"}")
        } catch (e: Exception) {
            GeminiAuthResult.UnknownError(-1, e.localizedMessage ?: "Unexpected verification error")
        }
    }

    fun streamGenerateContent(
        apiKey: String,
        modelId: String,
        turns: List<GeminiChatTurn>,
        systemInstruction: String,
        toolDeclarations: JsonArray? = null
    ): Flow<GeminiStreamEvent> = callbackFlow {
        val cleanKey = SecureApiKeyStore.normalizeCredential(apiKey)
        if (cleanKey == null) {
            trySend(GeminiStreamEvent.Error("Gemini API key is missing.", GeminiAuthResult.EmptyKey()))
            close()
            return@callbackFlow
        }

        val cleanModel = modelId.trim().removePrefix("models/")
        val payload = buildGenerateRequestBody(turns, systemInstruction, toolDeclarations)
        val request = Request.Builder()
            .url("${BASE_URL}models/$cleanModel:streamGenerateContent?alt=sse")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .addHeader(API_KEY_HEADER, cleanKey)
            .addHeader("Accept", "text/event-stream")
            .build()

        val call = httpClient.newCall(request)
        try {
            withContext(Dispatchers.IO) {
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        val errBody = response.body?.string().orEmpty()
                        val classified = classifyHttpError(response.code, errBody)
                        trySend(GeminiStreamEvent.Error(describeAuthResult(classified), classified))
                        return@use
                    }
                    val source = response.body?.source()
                    if (source == null) {
                        trySend(GeminiStreamEvent.Error("Empty response stream from Gemini."))
                        return@use
                    }
                    while (!source.exhausted()) {
                        val line = source.readUtf8Line() ?: break
                        val events = sseParser.parseDataLine(line)
                        events.forEach { trySend(it) }
                    }
                    trySend(GeminiStreamEvent.Completed)
                }
            }
        } catch (e: SocketTimeoutException) {
            trySend(GeminiStreamEvent.Error("Gemini request timed out.", GeminiAuthResult.Timeout("Request timed out")))
        } catch (e: UnknownHostException) {
            trySend(GeminiStreamEvent.Error("No internet connection.", GeminiAuthResult.NetworkFailure("DNS failure")))
        } catch (e: IOException) {
            if (!call.isCanceled()) {
                trySend(
                    GeminiStreamEvent.Error(
                        "Network error: ${e.localizedMessage ?: "Connection interrupted"}",
                        GeminiAuthResult.NetworkFailure(e.localizedMessage ?: "IO error")
                    )
                )
            }
        } catch (e: Exception) {
            trySend(GeminiStreamEvent.Error(e.localizedMessage ?: "Gemini streaming error"))
        }

        close()
        awaitClose { call.cancel() }
    }

    suspend fun generateContent(
        apiKey: String,
        modelId: String,
        turns: List<GeminiChatTurn>,
        systemInstruction: String
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleanKey = SecureApiKeyStore.normalizeCredential(apiKey)
            ?: return@withContext Result.failure(IllegalStateException("Gemini API key is not configured."))

        val cleanModel = modelId.trim().removePrefix("models/")
        val payload = buildGenerateRequestBody(turns, systemInstruction, null)
        val request = Request.Builder()
            .url("${BASE_URL}models/$cleanModel:generateContent")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .addHeader(API_KEY_HEADER, cleanKey)
            .build()

        runCatching {
            httpClient.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val classified = classifyHttpError(response.code, body)
                    throw IllegalStateException(describeAuthResult(classified))
                }
                val parsed = sseParser.parseJsonChunk(body)
                val err = parsed.filterIsInstance<GeminiStreamEvent.Error>().firstOrNull()
                val text = parsed.filterIsInstance<GeminiStreamEvent.TextDelta>().joinToString("") { it.text }.trim()
                if (text.isNotEmpty()) text
                else throw IllegalStateException(err?.message ?: "Model returned empty response.")
            }
        }
    }

    /**
     * Generates neural speech audio using model `gemini-3.8-flash-tts` via Gemini Developer API.
     */
    suspend fun synthesizeSpeechWithGeminiTts(
        apiKey: String,
        text: String,
        voiceName: String = "Kore",
        modelId: String = GEMINI_TTS_MODEL
    ): Result<GeminiTtsAudioResult> = withContext(Dispatchers.IO) {
        val cleanKey = SecureApiKeyStore.normalizeCredential(apiKey)
            ?: return@withContext Result.failure(IllegalStateException("API key missing"))
        val cleanText = text.trim()
        if (cleanText.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Text is empty"))
        }

        val payload = buildJsonObject {
            put(
                "contents",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put("parts", buildJsonArray { add(buildJsonObject { put("text", cleanText) }) })
                        }
                    )
                }
            )
            put(
                "generationConfig",
                buildJsonObject {
                    put("responseModalities", buildJsonArray { add(JsonPrimitive("AUDIO")) })
                    put(
                        "speechConfig",
                        buildJsonObject {
                            put(
                                "voiceConfig",
                                buildJsonObject {
                                    put(
                                        "prebuiltVoiceConfig",
                                        buildJsonObject { put("voiceName", voiceName) }
                                    )
                                }
                            )
                        }
                    )
                }
            )
        }

        val request = Request.Builder()
            .url("${BASE_URL}models/$modelId:generateContent")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .addHeader(API_KEY_HEADER, cleanKey)
            .build()

        runCatching {
            httpClient.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val classified = classifyHttpError(response.code, body)
                    throw IllegalStateException(describeAuthResult(classified))
                }
                val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
                val root = json.parseToJsonElement(body) as? JsonObject
                val candidates = root?.get("candidates") as? JsonArray
                val parts = candidates?.firstOrNull()
                    ?.let { (it as? JsonObject)?.get("content") as? JsonObject }
                    ?.get("parts") as? JsonArray
                    ?: throw IllegalStateException("No audio parts returned by $modelId")

                for (elem in parts) {
                    val inlineData = (elem as? JsonObject)?.get("inlineData") as? JsonObject ?: continue
                    val b64 = (inlineData["data"] as? JsonPrimitive)?.content.orEmpty()
                    val mime = (inlineData["mimeType"] as? JsonPrimitive)?.content
                        ?: "audio/L16;codec=pcm;rate=24000"
                    if (b64.isNotBlank()) {
                        val bytes = Base64.decode(b64, Base64.DEFAULT)
                        val rate = extractRateFromMime(mime) ?: 24000
                        return@use GeminiTtsAudioResult(bytes, mime, rate)
                    }
                }
                throw IllegalStateException("No inline audio data found in TTS response.")
            }
        }
    }

    private fun buildGenerateRequestBody(
        turns: List<GeminiChatTurn>,
        systemInstruction: String,
        toolDeclarations: JsonArray?
    ): JsonObject {
        data class NormalizedTurn(
            val role: String,
            val textParts: MutableList<String> = mutableListOf(),
            val functionCall: GeminiFunctionCall? = null,
            val functionResponseName: String? = null,
            val functionResponseResult: String? = null
        )

        val normalized = mutableListOf<NormalizedTurn>()
        turns.forEach { turn ->
            val targetRole = if (turn.role == "model") "model" else "user"
            when {
                turn.functionCall != null -> normalized.add(
                    NormalizedTurn(role = targetRole, functionCall = turn.functionCall)
                )
                turn.functionResponseName != null -> normalized.add(
                    NormalizedTurn(
                        role = targetRole,
                        functionResponseName = turn.functionResponseName,
                        functionResponseResult = turn.functionResponseResult.orEmpty()
                    )
                )
                else -> {
                    val last = normalized.lastOrNull()
                    if (last != null && last.role == targetRole &&
                        last.functionCall == null && last.functionResponseName == null
                    ) {
                        last.textParts.add(turn.text)
                    } else {
                        normalized.add(NormalizedTurn(role = targetRole, textParts = mutableListOf(turn.text)))
                    }
                }
            }
        }

        return buildJsonObject {
            if (systemInstruction.isNotBlank()) {
                put(
                    "systemInstruction",
                    buildJsonObject {
                        put("parts", buildJsonArray { add(buildJsonObject { put("text", systemInstruction) }) })
                    }
                )
            }
            put(
                "contents",
                buildJsonArray {
                    normalized.forEach { item ->
                        add(
                            buildJsonObject {
                                put("role", item.role)
                                put(
                                    "parts",
                                    buildJsonArray {
                                        when {
                                            item.functionCall != null -> {
                                                add(
                                                    buildJsonObject {
                                                        put(
                                                            "functionCall",
                                                            buildJsonObject {
                                                                put("name", item.functionCall.name)
                                                                put("args", item.functionCall.args)
                                                            }
                                                        )
                                                    }
                                                )
                                            }
                                            item.functionResponseName != null -> {
                                                add(
                                                    buildJsonObject {
                                                        put(
                                                            "functionResponse",
                                                            buildJsonObject {
                                                                put("name", item.functionResponseName)
                                                                put(
                                                                    "response",
                                                                    buildJsonObject {
                                                                        put("result", item.functionResponseResult.orEmpty())
                                                                    }
                                                                )
                                                            }
                                                        )
                                                    }
                                                )
                                            }
                                            else -> {
                                                add(buildJsonObject { put("text", item.textParts.joinToString("\n")) })
                                            }
                                        }
                                    }
                                )
                            }
                        )
                    }
                }
            )
            if (toolDeclarations != null && toolDeclarations.isNotEmpty()) {
                put(
                    "tools",
                    buildJsonArray {
                        add(buildJsonObject { put("functionDeclarations", toolDeclarations) })
                    }
                )
            }
            put(
                "generationConfig",
                buildJsonObject {
                    put("temperature", 0.7)
                    put("maxOutputTokens", 2048)
                }
            )
        }
    }

    private fun parseModelCatalog(body: String): List<GeminiModelInfo> {
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val root = runCatching { json.parseToJsonElement(body) as? kotlinx.serialization.json.JsonObject }.getOrNull()
            ?: return recommendedFallbackCatalog()
        val arr = root["models"] as? kotlinx.serialization.json.JsonArray ?: return recommendedFallbackCatalog()
        val parsed = mutableListOf<GeminiModelInfo>()
        for (elem in arr) {
            val obj = elem as? kotlinx.serialization.json.JsonObject ?: continue
            val rawName = (obj["name"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: ""
            val id = rawName.removePrefix("models/")
            if (id.isBlank()) continue
            val methodsArr = obj["supportedGenerationMethods"] as? kotlinx.serialization.json.JsonArray
            val methods = methodsArr?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }.orEmpty()
            val supportsGen = methods.any { it.equals("generateContent", ignoreCase = true) }
            val supportsBidi = methods.any { it.equals("bidiGenerateContent", ignoreCase = true) }
            val isTts = id.contains("tts", ignoreCase = true)
            val isLive = id.contains("live", ignoreCase = true) || supportsBidi
            if (supportsGen || isTts || isLive) {
                parsed.add(
                    GeminiModelInfo(
                        id = id,
                        displayName = (obj["displayName"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: id,
                        description = (obj["description"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: "",
                        supportedMethods = methods,
                        supportsGenerateContent = supportsGen,
                        supportsTts = isTts,
                        supportsLiveApi = isLive
                    )
                )
            }
        }
        return parsed.sortedWith(
            compareByDescending<GeminiModelInfo> { it.id == "gemini-2.5-flash" }
                .thenByDescending { it.id == "gemini-2.5-pro" }
                .thenByDescending { it.id == GEMINI_TTS_MODEL }
                .thenByDescending { it.id == GEMINI_LIVE_MODEL }
                .thenBy { it.id }
        )
    }

    fun classifyHttpError(code: Int, rawBody: String): GeminiAuthResult {
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val parsedMsg = runCatching {
            val root = json.parseToJsonElement(rawBody) as? kotlinx.serialization.json.JsonObject
            val errObj = root?.get("error") as? kotlinx.serialization.json.JsonObject
            (errObj?.get("message") as? kotlinx.serialization.json.JsonPrimitive)?.content
        }.getOrNull().orEmpty().ifBlank { "HTTP $code from Gemini API" }

        val low = parsedMsg.lowercase()
        return when (code) {
            400 -> {
                if (low.contains("api key not valid") || low.contains("api_key_invalid")) {
                    GeminiAuthResult.InvalidCredentials(code, parsedMsg)
                } else {
                    GeminiAuthResult.ApiConfigurationError(code, parsedMsg)
                }
            }
            401 -> GeminiAuthResult.InvalidCredentials(code, parsedMsg)
            403 -> {
                if (low.contains("api has not been used") || low.contains("disabled") || low.contains("billing")) {
                    GeminiAuthResult.ApiConfigurationError(code, parsedMsg)
                } else {
                    GeminiAuthResult.PermissionRestricted(code, parsedMsg)
                }
            }
            404 -> GeminiAuthResult.ModelUnavailable(code, parsedMsg)
            429 -> GeminiAuthResult.QuotaExceeded429(parsedMsg)
            else -> GeminiAuthResult.UnknownError(code, parsedMsg)
        }
    }

    fun describeAuthResult(result: GeminiAuthResult): String = when (result) {
        is GeminiAuthResult.Valid -> result.message
        is GeminiAuthResult.EmptyKey -> result.message
        is GeminiAuthResult.InvalidCredentials -> "Invalid credentials (${result.httpCode}): ${result.message}"
        is GeminiAuthResult.PermissionRestricted -> "Permission restricted (${result.httpCode}): ${result.message}"
        is GeminiAuthResult.ApiConfigurationError -> "API configuration error (${result.httpCode}): ${result.message}"
        is GeminiAuthResult.ModelUnavailable -> "Model unavailable (${result.httpCode}): ${result.message}"
        is GeminiAuthResult.QuotaExceeded429 -> "Quota exceeded (HTTP 429): ${result.message}"
        is GeminiAuthResult.NetworkFailure -> "Network failure: ${result.message}"
        is GeminiAuthResult.Timeout -> "Request timeout: ${result.message}"
        is GeminiAuthResult.UnknownError -> "Error (${result.httpCode}): ${result.message}"
    }

    private fun extractRateFromMime(mime: String): Int? {
        val match = Regex("""rate=(\d+)""").find(mime) ?: return null
        return match.groupValues[1].toIntOrNull()
    }

    companion object {
        const val BASE_URL = "https://generativelanguage.googleapis.com/v1beta/"
        const val API_KEY_HEADER = "x-goog-api-key"
        const val GEMINI_TTS_MODEL = "gemini-3.8-flash-tts"
        const val GEMINI_LIVE_MODEL = "gemini-3.8-live"

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()

        fun recommendedFallbackCatalog(): List<GeminiModelInfo> = listOf(
            GeminiModelInfo("gemini-2.5-flash", "Gemini 2.5 Flash", "Fast multimodal assistant model", listOf("generateContent"), supportsGenerateContent = true),
            GeminiModelInfo("gemini-2.5-pro", "Gemini 2.5 Pro", "Advanced reasoning & coding model", listOf("generateContent"), supportsGenerateContent = true),
            GeminiModelInfo(GEMINI_TTS_MODEL, "Gemini 3.8 Flash TTS", "Neural expressive speech synthesis", listOf("generateContent"), supportsGenerateContent = true, supportsTts = true),
            GeminiModelInfo(GEMINI_LIVE_MODEL, "Gemini 3.8 Live", "Real-time bidirectional voice conversation", listOf("bidiGenerateContent"), supportsGenerateContent = false, supportsLiveApi = true)
        )
    }
}
