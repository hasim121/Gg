package com.example.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.PowerManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sqrt

data class WakeMatchResult(
    val matched: Boolean,
    val matchedPhrase: String = "",
    val confidence: Float = 0f,
    val trailingCommand: String = ""
)

/**
 * Matches English and Bengali wake phrases ("Hey MAYRA", "হেই মায়রা", "হে মায়রা", etc.)
 * with cooldown deduplication to prevent duplicate triggers.
 */
class WakePhraseMatcher {
    private var lastTriggerAtMs = 0L

    private val wakePhrases = listOf(
        "hey mayra",
        "hello mayra",
        "hi mayra",
        "hey myra",
        "hey maira",
        "হেই মায়রা",
        "হেই মায়রা",
        "হে মায়রা",
        "হে মায়রা",
        "হ্যালো মায়রা",
        "হ্যালো মায়রা",
        "হাই মায়রা",
        "হাই মায়রা",
        "mayra",
        "মায়রা",
        "মায়রা"
    )

    fun match(transcript: String, sensitivity: Float, cooldownMs: Long = 2500L): WakeMatchResult {
        val clean = transcript.trim()
        if (clean.isEmpty()) return WakeMatchResult(false)

        val lower = clean.lowercase()
        val now = System.currentTimeMillis()
        if (now - lastTriggerAtMs < cooldownMs) {
            return WakeMatchResult(false)
        }

        for (phrase in wakePhrases) {
            val idx = lower.indexOf(phrase)
            if (idx >= 0) {
                val baseScore = if (phrase.contains(" ")) 0.92f else 0.78f
                val threshold = (1.0f - sensitivity.coerceIn(0.1f, 1.0f)) * 0.65f + 0.25f
                if (baseScore >= threshold) {
                    lastTriggerAtMs = now
                    val after = clean.substring((idx + phrase.length).coerceAtMost(clean.length))
                        .trimStart(',', ' ', '।', ':', '-')
                        .trim()
                    return WakeMatchResult(
                        matched = true,
                        matchedPhrase = phrase,
                        confidence = baseScore,
                        trailingCommand = after
                    )
                }
            }
        }
        return WakeMatchResult(false)
    }

    fun resetCooldown() {
        lastTriggerAtMs = 0L
    }
}

interface AudioCaptureSource {
    fun hasPermission(): Boolean
    fun open(sampleRate: Int, frameSamples: Int): Boolean
    fun read(buffer: ShortArray): Int
    fun close()
}

class AndroidAudioRecordCaptureSource(private val context: Context?) : AudioCaptureSource {
    private var audioRecord: AudioRecord? = null

    override fun hasPermission(): Boolean {
        val ctx = context ?: return false
        return ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    }

    override fun open(sampleRate: Int, frameSamples: Int): Boolean {
        if (!hasPermission()) return false
        close()
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(frameSamples * 2)

        val recorder = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf
            )
        }.getOrNull() ?: return false

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            return false
        }

        return runCatching {
            recorder.startRecording()
            audioRecord = recorder
            true
        }.getOrElse {
            runCatching { recorder.release() }
            false
        }
    }

    override fun read(buffer: ShortArray): Int {
        val rec = audioRecord ?: return -1
        return runCatching { rec.read(buffer, 0, buffer.size) }.getOrDefault(-1)
    }

    override fun close() {
        runCatching {
            audioRecord?.stop()
            audioRecord?.release()
        }
        audioRecord = null
    }
}

/**
 * Lightweight on-device DSP Voice Activity Detector using 16kHz PCM AudioRecord.
 * Acquires WAKE_DSP ownership cleanly and releases AudioRecord before handing off to SpeechRecognizer.
 */
class WakeWordDspEngine(
    private val context: Context?,
    private val audioSessionManager: AudioSessionManager = AudioSessionManager(context),
    private val captureSource: AudioCaptureSource = AndroidAudioRecordCaptureSource(context),
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private var dspJob: Job? = null

    private val _isMonitoring = MutableStateFlow(false)
    val isMonitoring: StateFlow<Boolean> = _isMonitoring.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    fun startMonitoring(
        sensitivityProvider: () -> Float,
        batteryAwareProvider: () -> Boolean,
        onSpeechBurstDetected: (FloatArray) -> Unit
    ) {
        if (dspJob?.isActive == true) return
        if (!captureSource.hasPermission()) {
            _lastError.value = "RECORD_AUDIO permission not granted"
            _isMonitoring.value = false
            return
        }

        if (!captureSource.open(sampleRate = 16000, frameSamples = 1600)) {
            _lastError.value = "AudioRecord unavailable or microphone in use"
            _isMonitoring.value = false
            return
        }

        audioSessionManager.acquireForOwner(AudioOwner.WAKE_DSP)
        _lastError.value = null
        _isMonitoring.value = true
        val powerManager = runCatching { context?.getSystemService(Context.POWER_SERVICE) as? PowerManager }.getOrNull()

        dspJob = scope.launch {
            val pcm = ShortArray(1600) // 100ms frames
            var consecutiveReadErrors = 0
            while (isActive) {
                val read = captureSource.read(pcm)
                if (read > 0) {
                    consecutiveReadErrors = 0
                    val rms = computeNormalizedRms(pcm, read)
                    val zcr = computeZeroCrossingRate(pcm, read)
                    val threshold = 0.08f - (sensitivityProvider().coerceIn(0.1f, 1.0f) * 0.06f)
                    if (rms > threshold && zcr in 0.015f..0.45f) {
                        val floats = FloatArray(read) { pcm[it] / 32768f }
                        // Release AudioRecord BEFORE invoking SpeechRecognizer to avoid mic conflict
                        stopMonitoringInternal(releaseAudioFocus = false)
                        onSpeechBurstDetected(floats)
                        break
                    }
                } else if (read < 0) {
                    consecutiveReadErrors++
                    if (consecutiveReadErrors >= 5) {
                        _lastError.value = "AudioRecord read interrupted ($read)"
                        stopMonitoringInternal(releaseAudioFocus = true)
                        break
                    }
                }
                if (batteryAwareProvider() && powerManager?.isPowerSaveMode == true) {
                    delay(180L)
                } else {
                    delay(40L)
                }
            }
        }
    }

    fun stopMonitoring() {
        stopMonitoringInternal(releaseAudioFocus = true)
    }

    private fun stopMonitoringInternal(releaseAudioFocus: Boolean) {
        dspJob?.cancel()
        dspJob = null
        captureSource.close()
        if (releaseAudioFocus) {
            audioSessionManager.releaseOwner(AudioOwner.WAKE_DSP)
        }
        _isMonitoring.value = false
    }

    private fun computeNormalizedRms(samples: ShortArray, len: Int): Float {
        var sumSq = 0.0
        for (i in 0 until len) {
            val s = samples[i] / 32768.0
            sumSq += s * s
        }
        return sqrt(sumSq / len.coerceAtLeast(1)).toFloat()
    }

    private fun computeZeroCrossingRate(samples: ShortArray, len: Int): Float {
        if (len < 2) return 0f
        var crossings = 0
        for (i in 1 until len) {
            if ((samples[i - 1] >= 0 && samples[i] < 0) || (samples[i - 1] < 0 && samples[i] >= 0)) {
                crossings++
            }
        }
        return abs(crossings.toFloat() / len)
    }
}
