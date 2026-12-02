package com.example.rgb

import com.example.core.settings.RgbAnimationStyle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class RgbAssistantState {
    IDLE,
    WAKE_DETECTED,
    LISTENING,
    THINKING,
    SPEAKING,
    ERROR,
    STOPPED
}

data class RgbEdgeUiState(
    val state: RgbAssistantState = RgbAssistantState.IDLE,
    val enabled: Boolean = true,
    val style: RgbAnimationStyle = RgbAnimationStyle.AURORA_FLOW,
    val speed: Float = 1.0f,
    val thicknessDp: Float = 2.5f,
    val opacity: Float = 0.85f,
    val ambientIdle: Boolean = false,
    val voicePulse: Float = 0.4f
)

object RgbEdgeStateCoordinator {
    private val _uiState = MutableStateFlow(RgbEdgeUiState())
    val uiState: StateFlow<RgbEdgeUiState> = _uiState.asStateFlow()

    fun updateAssistantState(state: RgbAssistantState, voicePulse: Float = 0.5f) {
        _uiState.value = _uiState.value.copy(
            state = state,
            voicePulse = voicePulse.coerceIn(0f, 1f)
        )
    }

    fun applySettings(
        enabled: Boolean,
        style: RgbAnimationStyle,
        speed: Float,
        thicknessDp: Float,
        opacity: Float,
        ambientIdle: Boolean
    ) {
        _uiState.value = _uiState.value.copy(
            enabled = enabled,
            style = style,
            speed = speed,
            thicknessDp = thicknessDp,
            opacity = opacity,
            ambientIdle = ambientIdle
        )
    }
}
