package com.example.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AudioOwner {
    IDLE,
    WAKE_DSP,
    SPEECH_RECOGNIZER,
    TTS_SPEAKING,
    LIVE_API
}

data class AudioSessionState(
    val owner: AudioOwner = AudioOwner.IDLE,
    val audioFocusGranted: Boolean = false,
    val speakerAvailable: Boolean = true,
    val bluetoothConnected: Boolean = false,
    val lastDiagnostic: String = "Audio session idle",
    val lastCleanupAtMs: Long = 0L
)

/**
 * Coordinates AudioFocus, speaker/Bluetooth routing checks, and mutual exclusion
 * between WakeWordDspEngine (AudioRecord), SpeechRecognizer, and TTS playback.
 */
class AudioSessionManager(context: Context?) {
    private val audioManager = context?.applicationContext?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private var activeFocusRequest: AudioFocusRequest? = null
    private var onFocusLostCallback: (() -> Unit)? = null

    private val _state = MutableStateFlow(AudioSessionState())
    val state: StateFlow<AudioSessionState> = _state.asStateFlow()

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                _state.value = _state.value.copy(
                    audioFocusGranted = false,
                    lastDiagnostic = "Audio focus lost ($change); yielding playback"
                )
                onFocusLostCallback?.invoke()
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                _state.value = _state.value.copy(audioFocusGranted = true)
            }
        }
    }

    fun acquireForOwner(owner: AudioOwner, onFocusLost: (() -> Unit)? = null): Boolean {
        onFocusLostCallback = onFocusLost
        val route = inspectOutputDevices()
        val am = audioManager
        if (am == null) {
            _state.value = _state.value.copy(
                owner = owner,
                audioFocusGranted = true,
                speakerAvailable = route.first,
                bluetoothConnected = route.second,
                lastDiagnostic = "AudioManager unavailable in test/restricted context"
            )
            return true
        }

        // Ensure normal speaker/media routing rather than stuck communication earpiece
        if (owner == AudioOwner.TTS_SPEAKING && am.mode != AudioManager.MODE_NORMAL) {
            runCatching { am.mode = AudioManager.MODE_NORMAL }
        }

        val gainType = if (owner == AudioOwner.TTS_SPEAKING) {
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
        } else {
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE
        }

        val granted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val req = AudioFocusRequest.Builder(gainType)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener(focusListener)
                .build()
            activeFocusRequest = req
            am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else {
            @Suppress("DEPRECATION")
            am.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, gainType) ==
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }

        _state.value = _state.value.copy(
            owner = owner,
            audioFocusGranted = granted,
            speakerAvailable = route.first,
            bluetoothConnected = route.second,
            lastDiagnostic = "${owner.name} acquired focus=$granted, speaker=${route.first}, bt=${route.second}"
        )
        return granted
    }

    fun releaseOwner(expectedOwner: AudioOwner? = null) {
        val current = _state.value.owner
        if (expectedOwner != null && current != expectedOwner && current != AudioOwner.IDLE) {
            return
        }
        val am = audioManager
        if (am != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                activeFocusRequest?.let { runCatching { am.abandonAudioFocusRequest(it) } }
                activeFocusRequest = null
            } else {
                @Suppress("DEPRECATION")
                runCatching { am.abandonAudioFocus(focusListener) }
            }
        }
        onFocusLostCallback = null
        val route = inspectOutputDevices()
        _state.value = _state.value.copy(
            owner = AudioOwner.IDLE,
            audioFocusGranted = false,
            speakerAvailable = route.first,
            bluetoothConnected = route.second,
            lastCleanupAtMs = System.currentTimeMillis(),
            lastDiagnostic = "Audio session released cleanly"
        )
    }

    fun refreshRouteStatus(): AudioSessionState {
        val route = inspectOutputDevices()
        val updated = _state.value.copy(
            speakerAvailable = route.first,
            bluetoothConnected = route.second
        )
        _state.value = updated
        return updated
    }

    private fun inspectOutputDevices(): Pair<Boolean, Boolean> {
        val am = audioManager ?: return true to false
        return runCatching {
            val devices = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            val hasSpeaker = devices.any {
                it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER ||
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET
            } || devices.isEmpty()
            val hasBt = devices.any {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
            }
            hasSpeaker to hasBt
        }.getOrDefault(true to false)
    }
}
