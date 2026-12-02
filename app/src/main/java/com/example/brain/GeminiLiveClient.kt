package com.example.brain

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.util.Base64
import androidx.core.content.ContextCompat
import com.example.core.security.SecureApiKeyStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

enum class LiveSessionStatus { DISCONNECTED, CONNECTING, CONNECTED, STREAMING_VOICE, ERROR }

data class LiveSessionState(
    val status: LiveSessionStatus = LiveSessionStatus.DISCONNECTED,
    val modelId: String = GeminiApiService.GEMINI_LIVE_MODEL,
    val isMicStreaming: Boolean = false,
    val isModelSpeaking: Boolean = false,
    val userTranscript: String = "",
    val modelTranscript: String = "",
    val statusMessage: String = "Live API idle"
)

/**
 * Bidirectional real-time voice conversation client for Gemini Live API (`gemini-3.8-live`).
 */
class GeminiLiveClient(
    private val context: Context
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .connectTimeout(20, TimeUnit.SECONDS)
        .build()

    private val _state = MutableStateFlow(LiveSessionState())
    val state: StateFlow<LiveSessionState> = _state.asStateFlow()

    private var webSocket: WebSocket? = null
    private var micJob: Job? = null
    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null

    fun connect(
        rawApiKey: String,
        modelId: String = GeminiApiService.GEMINI_LIVE_MODEL,
        voiceName: String = "Kore",
        systemInstruction: String,
        onTranscriptFinalized: ((role: String, text: String) -> Unit)? = null
    ) {
        val cleanKey = SecureApiKeyStore.normalizeCredential(rawApiKey)
        if (cleanKey == null) {
            _state.value = _state.value.copy(
                status = LiveSessionStatus.ERROR,
                statusMessage = "Configure a Gemini API key in Settings before starting Live API."
            )
            return
        }

        disconnect()
        _state.value = LiveSessionState(
            status = LiveSessionStatus.CONNECTING,
            modelId = modelId,
            statusMessage = "Connecting to $modelId..."
        )

        initAudioTrack()
        val url = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        val request = Request.Builder()
            .url(url)
            .addHeader(GeminiApiService.API_KEY_HEADER, cleanKey)
            .build()

        val modelTranscriptBuf = StringBuilder()
        val userTranscriptBuf = StringBuilder()

        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                val setupMsg = JSONObject().put(
                    "setup",
                    JSONObject().apply {
                        put("model", "models/${modelId.removePrefix("models/")}")
                        put(
                            "generationConfig",
                            JSONObject().apply {
                                put("responseModalities", JSONArray().put("AUDIO"))
                                put(
                                    "speechConfig",
                                    JSONObject().put(
                                        "voiceConfig",
                                        JSONObject().put(
                                            "prebuiltVoiceConfig",
                                            JSONObject().put("voiceName", voiceName)
                                        )
                                    )
                                )
                            }
                        )
                        if (systemInstruction.isNotBlank()) {
                            put(
                                "systemInstruction",
                                JSONObject().put(
                                    "parts",
                                    JSONArray().put(JSONObject().put("text", systemInstruction))
                                )
                            )
                        }
                        put("inputAudioTranscription", JSONObject())
                        put("outputAudioTranscription", JSONObject())
                    }
                )
                ws.send(setupMsg.toString())
                _state.value = _state.value.copy(
                    status = LiveSessionStatus.CONNECTED,
                    statusMessage = "Connected to $modelId"
                )
            }

            override fun onMessage(ws: WebSocket, text: String) {
                handleServerPayload(text, modelTranscriptBuf, userTranscriptBuf, onTranscriptFinalized)
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                stopMicStreaming()
                val msg = if (response != null) {
                    "Live API HTTP ${response.code}: ${t.localizedMessage ?: response.message}"
                } else {
                    "Live API connection error: ${t.localizedMessage ?: "Disconnected"}"
                }
                _state.value = _state.value.copy(
                    status = LiveSessionStatus.ERROR,
                    isMicStreaming = false,
                    isModelSpeaking = false,
                    statusMessage = msg
                )
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                stopMicStreaming()
                _state.value = _state.value.copy(
                    status = LiveSessionStatus.DISCONNECTED,
                    isMicStreaming = false,
                    isModelSpeaking = false,
                    statusMessage = if (reason.isNotBlank()) "Closed: $reason" else "Live session ended"
                )
            }
        })
    }

    fun startMicStreaming() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            _state.value = _state.value.copy(statusMessage = "Microphone permission required for Live voice.")
            return
        }
        val ws = webSocket ?: return
        if (micJob?.isActive == true) return

        val sampleRate = 16000
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(3200)

        val recorder = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf
            )
        }.getOrNull() ?: return

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            return
        }

        audioRecord = recorder
        recorder.startRecording()
        _state.value = _state.value.copy(
            status = LiveSessionStatus.STREAMING_VOICE,
            isMicStreaming = true,
            statusMessage = "Live voice streaming active"
        )

        micJob = scope.launch {
            val buffer = ByteArray(2048)
            while (isActive && _state.value.isMicStreaming) {
                val read = recorder.read(buffer, 0, buffer.size)
                if (read > 0) {
                    val b64 = Base64.encodeToString(buffer.copyOf(read), Base64.NO_WRAP)
                    val frame = JSONObject().put(
                        "realtimeInput",
                        JSONObject().put(
                            "mediaChunks",
                            JSONArray().put(
                                JSONObject()
                                    .put("mimeType", "audio/pcm;rate=16000")
                                    .put("data", b64)
                            )
                        )
                    )
                    ws.send(frame.toString())
                }
            }
        }
    }

    fun stopMicStreaming() {
        micJob?.cancel()
        micJob = null
        runCatching {
            audioRecord?.stop()
            audioRecord?.release()
        }
        audioRecord = null
        if (_state.value.status == LiveSessionStatus.STREAMING_VOICE) {
            _state.value = _state.value.copy(
                status = LiveSessionStatus.CONNECTED,
                isMicStreaming = false,
                statusMessage = "Live mic paused"
            )
        }
    }

    fun sendTextTurn(prompt: String) {
        val ws = webSocket ?: return
        val clean = prompt.trim()
        if (clean.isEmpty()) return
        val msg = JSONObject().put(
            "clientContent",
            JSONObject()
                .put(
                    "turns",
                    JSONArray().put(
                        JSONObject()
                            .put("role", "user")
                            .put("parts", JSONArray().put(JSONObject().put("text", clean)))
                    )
                )
                .put("turnComplete", true)
        )
        ws.send(msg.toString())
    }

    fun disconnect() {
        stopMicStreaming()
        runCatching { webSocket?.close(1000, "User ended Live session") }
        webSocket = null
        runCatching {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.release()
        }
        audioTrack = null
        _state.value = _state.value.copy(
            status = LiveSessionStatus.DISCONNECTED,
            isMicStreaming = false,
            isModelSpeaking = false,
            statusMessage = "Live API disconnected"
        )
    }

    private fun handleServerPayload(
        raw: String,
        modelBuf: StringBuilder,
        userBuf: StringBuilder,
        onTranscriptFinalized: ((String, String) -> Unit)?
    ) {
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return
        if (root.has("setupComplete")) {
            _state.value = _state.value.copy(
                status = LiveSessionStatus.CONNECTED,
                statusMessage = "Live session ready — tap Mic or speak"
            )
            return
        }

        val serverContent = root.optJSONObject("serverContent") ?: return
        if (serverContent.optBoolean("interrupted", false)) {
            runCatching {
                audioTrack?.pause()
                audioTrack?.flush()
                audioTrack?.play()
            }
            _state.value = _state.value.copy(isModelSpeaking = false)
        }

        val inputTrans = serverContent.optJSONObject("inputTranscription")?.optString("text").orEmpty()
        if (inputTrans.isNotEmpty()) {
            userBuf.append(inputTrans)
            _state.value = _state.value.copy(userTranscript = userBuf.toString())
        }

        val outputTrans = serverContent.optJSONObject("outputTranscription")?.optString("text").orEmpty()
        if (outputTrans.isNotEmpty()) {
            modelBuf.append(outputTrans)
            _state.value = _state.value.copy(modelTranscript = modelBuf.toString())
        }

        val modelTurn = serverContent.optJSONObject("modelTurn")
        val parts = modelTurn?.optJSONArray("parts")
        if (parts != null) {
            for (i in 0 until parts.length()) {
                val part = parts.optJSONObject(i) ?: continue
                val text = part.optString("text", "")
                if (text.isNotEmpty()) {
                    modelBuf.append(text)
                    _state.value = _state.value.copy(modelTranscript = modelBuf.toString())
                }
                val inlineData = part.optJSONObject("inlineData")
                val b64 = inlineData?.optString("data", "").orEmpty()
                if (b64.isNotBlank()) {
                    val pcm = runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrNull()
                    if (pcm != null && pcm.isNotEmpty()) {
                        _state.value = _state.value.copy(isModelSpeaking = true)
                        audioTrack?.write(pcm, 0, pcm.size)
                    }
                }
            }
        }

        if (serverContent.optBoolean("turnComplete", false)) {
            if (userBuf.isNotEmpty()) {
                onTranscriptFinalized?.invoke("user", userBuf.toString().trim())
                userBuf.clear()
            }
            if (modelBuf.isNotEmpty()) {
                onTranscriptFinalized?.invoke("model", modelBuf.toString().trim())
                modelBuf.clear()
            }
            _state.value = _state.value.copy(isModelSpeaking = false)
        }
    }

    private fun initAudioTrack() {
        val sampleRate = 24000
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minBuf * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track.play()
        audioTrack = track
    }
}
