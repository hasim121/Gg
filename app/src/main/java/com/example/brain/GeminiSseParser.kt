package com.example.brain

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Parses Server-Sent Events (SSE) payloads from Gemini `:streamGenerateContent?alt=sse`.
 * Extracts text deltas, function calls, API errors, and prompt/candidate safety block reasons.
 */
class GeminiSseParser {
    private val json = Json { ignoreUnknownKeys = true }

    fun parseDataLine(rawLine: String): List<GeminiStreamEvent> {
        val trimmed = rawLine.trim()
        if (trimmed.isEmpty() || trimmed.startsWith(":")) return emptyList()
        val payload = if (trimmed.startsWith("data:")) {
            trimmed.removePrefix("data:").trim()
        } else {
            trimmed
        }
        if (payload == "[DONE]" || payload.isEmpty()) return emptyList()

        return parseJsonChunk(payload)
    }

    fun parseJsonChunk(jsonString: String): List<GeminiStreamEvent> {
        val root = runCatching { json.parseToJsonElement(jsonString).jsonObject }.getOrNull() ?: return emptyList()
        val errObj = root["error"] as? JsonObject
        if (errObj != null) {
            val msg = errObj["message"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "Gemini streaming error" }
            return listOf(GeminiStreamEvent.Error(msg))
        }

        val promptFeedback = root["promptFeedback"] as? JsonObject
        val blockReason = promptFeedback?.get("blockReason")?.jsonPrimitive?.contentOrNull
        if (!blockReason.isNullOrBlank()) {
            return listOf(GeminiStreamEvent.Error("Request blocked by Gemini safety filter ($blockReason)."))
        }

        val events = mutableListOf<GeminiStreamEvent>()
        val candidates = root["candidates"]?.jsonArray ?: return emptyList()
        for (candElem in candidates) {
            val cand = candElem as? JsonObject ?: continue
            val finishReason = cand["finishReason"]?.jsonPrimitive?.contentOrNull
            val content = cand["content"] as? JsonObject
            val parts = content?.get("parts")?.jsonArray
            var producedAnyPart = false
            if (parts != null) {
                for (partElem in parts) {
                    val part = partElem as? JsonObject ?: continue
                    val text = part["text"]?.jsonPrimitive?.contentOrNull
                    if (!text.isNullOrEmpty()) {
                        events.add(GeminiStreamEvent.TextDelta(text))
                        producedAnyPart = true
                    }
                    val fc = part["functionCall"] as? JsonObject
                    if (fc != null) {
                        val name = fc["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        if (name.isNotBlank()) {
                            val args = (fc["args"] as? JsonObject) ?: JsonObject(emptyMap())
                            events.add(GeminiStreamEvent.FunctionCall(GeminiFunctionCall(name, args)))
                            producedAnyPart = true
                        }
                    }
                }
            }
            if (!producedAnyPart && !finishReason.isNullOrBlank() && finishReason != "STOP") {
                events.add(GeminiStreamEvent.Error("Gemini stopped generating (reason: $finishReason)."))
            }
        }
        return events
    }
}
