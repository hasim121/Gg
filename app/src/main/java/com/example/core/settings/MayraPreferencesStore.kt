package com.example.core.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.mayraPrefsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "mayra_assistant_preferences"
)

enum class AssistantLanguage(val label: String, val bcp47: String) {
    AUTO("Auto (Bengali + English)", "auto"),
    ENGLISH("English (US)", "en-US"),
    BENGALI("বাংলা (Bangladesh)", "bn-BD")
}

enum class TtsEngineMode(val label: String) {
    HYBRID_GEMINI_AND_SYSTEM("Hybrid (Gemini 3.8 Flash TTS + System Fallback)"),
    GEMINI_3_8_FLASH_TTS("Gemini 3.8 Flash TTS (Neural Cloud)"),
    ON_DEVICE_SYSTEM("On-Device Android TTS")
}

enum class RgbAnimationStyle(val label: String) {
    AURORA_FLOW("Aurora Prism Flow"),
    CYBER_PULSE("Cyber Particle Pulse"),
    MINIMAL_GLOW("Minimal Edge Halo")
}

enum class RootAccessMode(val label: String, val description: String) {
    READ_ONLY("READ_ONLY", "Diagnostics & read-only status checks only"),
    CONTROLLED("CONTROLLED", "Allowlisted safe commands with confirmation"),
    ADVANCED("ADVANCED", "Extended allowlisted system tools with confirmation + audit")
}

data class MayraSettingsState(
    val darkTheme: Boolean = true,
    val preferredLanguage: AssistantLanguage = AssistantLanguage.AUTO,
    val ttsEngineMode: TtsEngineMode = TtsEngineMode.HYBRID_GEMINI_AND_SYSTEM,
    val geminiTtsVoiceName: String = "Kore",
    val systemTtsVoiceName: String = "",
    val ttsSpeed: Float = 1.0f,
    val ttsPitch: Float = 1.0f,
    val voiceResponseEnabled: Boolean = true,
    val microphoneEnabled: Boolean = true,
    val continuousConversation: Boolean = true,
    val voiceInterruptionEnabled: Boolean = true,
    val wakeWordEnabled: Boolean = false,
    val wakeWordSensitivity: Float = 0.65f,
    val batteryAwareListening: Boolean = true,
    val rgbEnabled: Boolean = true,
    val rgbStyle: RgbAnimationStyle = RgbAnimationStyle.AURORA_FLOW,
    val rgbSpeed: Float = 1.0f,
    val rgbThicknessDp: Float = 2.5f,
    val rgbOpacity: Float = 0.85f,
    val rgbAmbientIdle: Boolean = false,
    val screenRedactionEnabled: Boolean = true,
    val requirePrivilegedConfirmation: Boolean = true,
    val saveConversationHistory: Boolean = true,
    val rootAccessMode: RootAccessMode = RootAccessMode.READ_ONLY,
    val liveApiModelId: String = "gemini-3.8-live"
)

interface PreferencesProvider {
    suspend fun current(): MayraSettingsState
}

class MayraPreferencesStore(private val context: Context) : PreferencesProvider {
    private object Keys {
        val DARK_THEME = booleanPreferencesKey("dark_theme")
        val PREFERRED_LANGUAGE = stringPreferencesKey("preferred_language")
        val TTS_ENGINE_MODE = stringPreferencesKey("tts_engine_mode")
        val GEMINI_TTS_VOICE = stringPreferencesKey("gemini_tts_voice")
        val SYSTEM_TTS_VOICE = stringPreferencesKey("system_tts_voice")
        val TTS_SPEED = floatPreferencesKey("tts_speed")
        val TTS_PITCH = floatPreferencesKey("tts_pitch")
        val VOICE_RESPONSE = booleanPreferencesKey("voice_response")
        val MICROPHONE_ENABLED = booleanPreferencesKey("microphone_enabled")
        val CONTINUOUS_CONVO = booleanPreferencesKey("continuous_conversation")
        val VOICE_INTERRUPTION = booleanPreferencesKey("voice_interruption")
        val WAKE_WORD_ENABLED = booleanPreferencesKey("wake_word_enabled")
        val WAKE_WORD_SENSITIVITY = floatPreferencesKey("wake_word_sensitivity")
        val BATTERY_AWARE = booleanPreferencesKey("battery_aware_listening")
        val RGB_ENABLED = booleanPreferencesKey("rgb_enabled")
        val RGB_STYLE = stringPreferencesKey("rgb_style")
        val RGB_SPEED = floatPreferencesKey("rgb_speed")
        val RGB_THICKNESS = floatPreferencesKey("rgb_thickness_dp")
        val RGB_OPACITY = floatPreferencesKey("rgb_opacity")
        val RGB_AMBIENT_IDLE = booleanPreferencesKey("rgb_ambient_idle")
        val SCREEN_REDACTION = booleanPreferencesKey("screen_redaction_enabled")
        val PRIV_CONFIRM = booleanPreferencesKey("require_privileged_confirmation")
        val SAVE_HISTORY = booleanPreferencesKey("save_conversation_history")
        val ROOT_MODE = stringPreferencesKey("root_access_mode")
        val LIVE_MODEL_ID = stringPreferencesKey("live_api_model_id")
    }

    val settingsFlow: Flow<MayraSettingsState> = context.mayraPrefsDataStore.data.map { p ->
        MayraSettingsState(
            darkTheme = p[Keys.DARK_THEME] ?: true,
            preferredLanguage = enumOrDefault(p[Keys.PREFERRED_LANGUAGE], AssistantLanguage.AUTO),
            ttsEngineMode = enumOrDefault(p[Keys.TTS_ENGINE_MODE], TtsEngineMode.HYBRID_GEMINI_AND_SYSTEM),
            geminiTtsVoiceName = p[Keys.GEMINI_TTS_VOICE] ?: "Kore",
            systemTtsVoiceName = p[Keys.SYSTEM_TTS_VOICE] ?: "",
            ttsSpeed = (p[Keys.TTS_SPEED] ?: 1.0f).coerceIn(0.5f, 2.0f),
            ttsPitch = (p[Keys.TTS_PITCH] ?: 1.0f).coerceIn(0.5f, 2.0f),
            voiceResponseEnabled = p[Keys.VOICE_RESPONSE] ?: true,
            microphoneEnabled = p[Keys.MICROPHONE_ENABLED] ?: true,
            continuousConversation = p[Keys.CONTINUOUS_CONVO] ?: true,
            voiceInterruptionEnabled = p[Keys.VOICE_INTERRUPTION] ?: true,
            wakeWordEnabled = p[Keys.WAKE_WORD_ENABLED] ?: false,
            wakeWordSensitivity = (p[Keys.WAKE_WORD_SENSITIVITY] ?: 0.65f).coerceIn(0.1f, 1.0f),
            batteryAwareListening = p[Keys.BATTERY_AWARE] ?: true,
            rgbEnabled = p[Keys.RGB_ENABLED] ?: true,
            rgbStyle = enumOrDefault(p[Keys.RGB_STYLE], RgbAnimationStyle.AURORA_FLOW),
            rgbSpeed = (p[Keys.RGB_SPEED] ?: 1.0f).coerceIn(0.4f, 2.0f),
            rgbThicknessDp = (p[Keys.RGB_THICKNESS] ?: 2.5f).coerceIn(1.2f, 4.5f),
            rgbOpacity = (p[Keys.RGB_OPACITY] ?: 0.85f).coerceIn(0.2f, 1.0f),
            rgbAmbientIdle = p[Keys.RGB_AMBIENT_IDLE] ?: false,
            screenRedactionEnabled = p[Keys.SCREEN_REDACTION] ?: true,
            requirePrivilegedConfirmation = p[Keys.PRIV_CONFIRM] ?: true,
            saveConversationHistory = p[Keys.SAVE_HISTORY] ?: true,
            rootAccessMode = enumOrDefault(p[Keys.ROOT_MODE], RootAccessMode.READ_ONLY),
            liveApiModelId = p[Keys.LIVE_MODEL_ID] ?: "gemini-3.8-live"
        )
    }

    override suspend fun current(): MayraSettingsState = settingsFlow.first()

    suspend fun updateDarkTheme(enabled: Boolean) = edit { it[Keys.DARK_THEME] = enabled }
    suspend fun updatePreferredLanguage(lang: AssistantLanguage) = edit { it[Keys.PREFERRED_LANGUAGE] = lang.name }
    suspend fun updateTtsEngineMode(mode: TtsEngineMode) = edit { it[Keys.TTS_ENGINE_MODE] = mode.name }
    suspend fun updateGeminiTtsVoice(voice: String) = edit { it[Keys.GEMINI_TTS_VOICE] = voice }
    suspend fun updateSystemTtsVoice(voice: String) = edit { it[Keys.SYSTEM_TTS_VOICE] = voice }
    suspend fun updateTtsSpeed(speed: Float) = edit { it[Keys.TTS_SPEED] = speed.coerceIn(0.5f, 2.0f) }
    suspend fun updateTtsPitch(pitch: Float) = edit { it[Keys.TTS_PITCH] = pitch.coerceIn(0.5f, 2.0f) }
    suspend fun updateVoiceResponse(enabled: Boolean) = edit { it[Keys.VOICE_RESPONSE] = enabled }
    suspend fun updateMicrophoneEnabled(enabled: Boolean) = edit { it[Keys.MICROPHONE_ENABLED] = enabled }
    suspend fun updateContinuousConversation(enabled: Boolean) = edit { it[Keys.CONTINUOUS_CONVO] = enabled }
    suspend fun updateVoiceInterruption(enabled: Boolean) = edit { it[Keys.VOICE_INTERRUPTION] = enabled }
    suspend fun updateWakeWordEnabled(enabled: Boolean) = edit { it[Keys.WAKE_WORD_ENABLED] = enabled }
    suspend fun updateWakeWordSensitivity(value: Float) = edit { it[Keys.WAKE_WORD_SENSITIVITY] = value.coerceIn(0.1f, 1.0f) }
    suspend fun updateBatteryAwareListening(enabled: Boolean) = edit { it[Keys.BATTERY_AWARE] = enabled }
    suspend fun updateRgbEnabled(enabled: Boolean) = edit { it[Keys.RGB_ENABLED] = enabled }
    suspend fun updateRgbStyle(style: RgbAnimationStyle) = edit { it[Keys.RGB_STYLE] = style.name }
    suspend fun updateRgbSpeed(speed: Float) = edit { it[Keys.RGB_SPEED] = speed.coerceIn(0.4f, 2.0f) }
    suspend fun updateRgbThickness(thickness: Float) = edit { it[Keys.RGB_THICKNESS] = thickness.coerceIn(1.2f, 4.5f) }
    suspend fun updateRgbOpacity(opacity: Float) = edit { it[Keys.RGB_OPACITY] = opacity.coerceIn(0.2f, 1.0f) }
    suspend fun updateRgbAmbientIdle(enabled: Boolean) = edit { it[Keys.RGB_AMBIENT_IDLE] = enabled }
    suspend fun updateScreenRedaction(enabled: Boolean) = edit { it[Keys.SCREEN_REDACTION] = enabled }
    suspend fun updateRequirePrivilegedConfirmation(enabled: Boolean) = edit { it[Keys.PRIV_CONFIRM] = enabled }
    suspend fun updateSaveConversationHistory(enabled: Boolean) = edit { it[Keys.SAVE_HISTORY] = enabled }
    suspend fun updateRootAccessMode(mode: RootAccessMode) = edit { it[Keys.ROOT_MODE] = mode.name }
    suspend fun updateLiveModelId(modelId: String) = edit { it[Keys.LIVE_MODEL_ID] = modelId }

    private suspend fun edit(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.mayraPrefsDataStore.edit(block)
    }

    private inline fun <reified T : Enum<T>> enumOrDefault(raw: String?, fallback: T): T {
        if (raw.isNullOrBlank()) return fallback
        return runCatching { enumValueOf<T>(raw) }.getOrDefault(fallback)
    }
}
