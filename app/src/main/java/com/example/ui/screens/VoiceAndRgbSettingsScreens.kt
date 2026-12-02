package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.settings.AssistantLanguage
import com.example.core.settings.RgbAnimationStyle
import com.example.core.settings.TtsEngineMode
import com.example.rgb.RgbAssistantState
import com.example.ui.viewmodel.SettingsAndPermissionsViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceAndWakeSettingsScreen(
    viewModel: SettingsAndPermissionsViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val ttsStatus by viewModel.ttsStatus.collectAsStateWithLifecycle()
    val audioSession by viewModel.audioSessionState.collectAsStateWithLifecycle()
    val perms by viewModel.permissionsHealth.collectAsStateWithLifecycle()

    val micPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.refreshPermissionsSnapshot()
        if (granted) viewModel.setWakeWordEnabled(true)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Voice & Always-On Wake Word") },
            navigationIcon = {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            }
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp)
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Always-On Wake Word (Hey MAYRA / হেই মায়রা)", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Runs local DSP voice-activity detection in a declared microphone foreground service with persistent Stop controls. Android restricts background microphone after force-stop or reboot until re-started.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        ToggleSettingRow(
                            title = "Enable Always-On Wake Word",
                            checked = settings.wakeWordEnabled,
                            onCheckedChange = { want ->
                                if (want && ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                                    micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                } else {
                                    viewModel.setWakeWordEnabled(want)
                                }
                            },
                            testTag = "wake_word_master_switch"
                        )
                        ToggleSettingRow(
                            title = "Microphone Master Switch",
                            checked = settings.microphoneEnabled,
                            onCheckedChange = { viewModel.setMicrophoneEnabled(it) }
                        )
                        ToggleSettingRow(
                            title = "Battery-Aware Listening",
                            checked = settings.batteryAwareListening,
                            onCheckedChange = { viewModel.setBatteryAware(it) }
                        )
                        ToggleSettingRow(
                            title = "Continuous Follow-Up Conversation",
                            checked = settings.continuousConversation,
                            onCheckedChange = { viewModel.setContinuousConversation(it) }
                        )
                        Text("Wake Sensitivity: ${(settings.wakeWordSensitivity * 100).toInt()}%", style = MaterialTheme.typography.bodyMedium)
                        Slider(
                            value = settings.wakeWordSensitivity,
                            onValueChange = { viewModel.setWakeWordSensitivity(it) },
                            valueRange = 0.1f..1.0f
                        )
                        OutlinedButton(onClick = { viewModel.openSystemSettings("voice_assistant") }) {
                            Text("Set MAYRA as Default Digital Assistant")
                        }
                    }
                }
            }

            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Preferred Language & Voice Engine", style = MaterialTheme.typography.titleMedium)
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AssistantLanguage.entries.forEach { lang ->
                                FilterChip(
                                    selected = settings.preferredLanguage == lang,
                                    onClick = { viewModel.setLanguage(lang) },
                                    label = { Text(lang.label) }
                                )
                            }
                        }

                        Text("TTS Output Engine (gemini-3.8-flash-tts)", style = MaterialTheme.typography.titleMedium)
                        TtsEngineMode.entries.forEach { mode ->
                            FilterChip(
                                selected = settings.ttsEngineMode == mode,
                                onClick = { viewModel.setTtsEngineMode(mode) },
                                label = { Text(mode.label) }
                            )
                        }

                        Text("Gemini TTS Neural Voice", style = MaterialTheme.typography.bodyMedium)
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf("Kore", "Aoede", "Puck", "Charon", "Fenrir").forEach { voice ->
                                FilterChip(
                                    selected = settings.geminiTtsVoiceName == voice,
                                    onClick = { viewModel.setGeminiTtsVoice(voice) },
                                    label = { Text(voice) }
                                )
                            }
                        }

                        if (ttsStatus.availableSystemVoices.isNotEmpty()) {
                            Text("System On-Device Voice", style = MaterialTheme.typography.bodyMedium)
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                ttsStatus.availableSystemVoices.take(8).forEach { v ->
                                    FilterChip(
                                        selected = settings.systemTtsVoiceName == v,
                                        onClick = { viewModel.setSystemTtsVoice(v) },
                                        label = { Text(v.take(18)) }
                                    )
                                }
                            }
                        }

                        ToggleSettingRow(
                            title = "Spoken Voice Responses",
                            checked = settings.voiceResponseEnabled,
                            onCheckedChange = { viewModel.setVoiceResponse(it) }
                        )
                        ToggleSettingRow(
                            title = "Allow Voice Interruption (Barge-In)",
                            checked = settings.voiceInterruptionEnabled,
                            onCheckedChange = { viewModel.setVoiceInterruption(it) }
                        )

                        Text("Speaking Speed: ${"%.2f".format(settings.ttsSpeed)}x")
                        Slider(value = settings.ttsSpeed, onValueChange = { viewModel.setTtsSpeed(it) }, valueRange = 0.5f..2.0f)
                        Text("Voice Pitch: ${"%.2f".format(settings.ttsPitch)}x")
                        Slider(value = settings.ttsPitch, onValueChange = { viewModel.setTtsPitch(it) }, valueRange = 0.5f..2.0f)

                        Button(
                            onClick = { viewModel.testTtsPlayback() },
                            modifier = Modifier.testTag("test_tts_playback_button")
                        ) {
                            Text("Test Bilingual Voice Playback")
                        }
                    }
                }
            }

            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Voice Diagnostics", style = MaterialTheme.typography.titleMedium)
                        Text("SpeechRecognizer Available: ${perms.speechRecognitionAvailable}", style = MaterialTheme.typography.bodyMedium)
                        Text("Android TTS Ready: ${ttsStatus.systemTtsReady}", style = MaterialTheme.typography.bodyMedium)
                        Text("Offline Bengali Pack: ${ttsStatus.bengaliPackAvailable}", style = MaterialTheme.typography.bodyMedium)
                        Text("Offline English Pack: ${ttsStatus.englishPackAvailable}", style = MaterialTheme.typography.bodyMedium)
                        Text("Audio Session Owner: ${audioSession.owner.name}", style = MaterialTheme.typography.bodyMedium)
                        Text("Speaker Output: ${if (audioSession.speakerAvailable) "Available" else "Unavailable"} | Bluetooth: ${if (audioSession.bluetoothConnected) "Connected" else "None"}", style = MaterialTheme.typography.bodyMedium)
                        Text("Active Engine: ${ttsStatus.activeEngineLabel}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Text("Diagnostic Note: ${ttsStatus.lastDiagnostic}", style = MaterialTheme.typography.bodyMedium)
                        Text("Audio Route Note: ${audioSession.lastDiagnostic}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RgbSettingsScreen(
    viewModel: SettingsAndPermissionsViewModel,
    onBack: () -> Unit
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val perms by viewModel.permissionsHealth.collectAsStateWithLifecycle()

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("RGB Edge Lighting") },
            navigationIcon = {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            }
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp)
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        ToggleSettingRow(
                            title = "Master RGB Edge Lighting",
                            checked = settings.rgbEnabled,
                            onCheckedChange = { viewModel.setRgbEnabled(it) },
                            testTag = "rgb_master_switch"
                        )
                        ToggleSettingRow(
                            title = "Minimal Ambient Glow When Idle",
                            checked = settings.rgbAmbientIdle,
                            onCheckedChange = { viewModel.setRgbAmbientIdle(it) }
                        )

                        Text("Animation Style", style = MaterialTheme.typography.titleMedium)
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            RgbAnimationStyle.entries.forEach { style ->
                                FilterChip(
                                    selected = settings.rgbStyle == style,
                                    onClick = { viewModel.setRgbStyle(style) },
                                    label = { Text(style.label) }
                                )
                            }
                        }

                        Text("Border Thickness: ${"%.1f".format(settings.rgbThicknessDp)} dp")
                        Slider(value = settings.rgbThicknessDp, onValueChange = { viewModel.setRgbThickness(it) }, valueRange = 1.2f..4.5f)
                        Text("Animation Speed: ${"%.2f".format(settings.rgbSpeed)}x")
                        Slider(value = settings.rgbSpeed, onValueChange = { viewModel.setRgbSpeed(it) }, valueRange = 0.4f..2.0f)
                        Text("Glow Opacity: ${(settings.rgbOpacity * 100).toInt()}%")
                        Slider(value = settings.rgbOpacity, onValueChange = { viewModel.setRgbOpacity(it) }, valueRange = 0.2f..1.0f)
                    }
                }
            }

            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Test RGB Assistant States", style = MaterialTheme.typography.titleMedium)
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(
                                RgbAssistantState.WAKE_DETECTED,
                                RgbAssistantState.LISTENING,
                                RgbAssistantState.THINKING,
                                RgbAssistantState.SPEAKING,
                                RgbAssistantState.ERROR,
                                RgbAssistantState.IDLE
                            ).forEach { state ->
                                OutlinedButton(
                                    onClick = { viewModel.previewRgbState(state) },
                                    modifier = Modifier.testTag("rgb_preview_${state.name.lowercase()}")
                                ) {
                                    Text(state.name)
                                }
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "System Overlay Permission (for showing over other apps): ${if (perms.overlayGranted) "GRANTED" else "NOT GRANTED"}",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        if (!perms.overlayGranted) {
                            Button(onClick = { viewModel.openSystemSettings("overlay") }) {
                                Text("Grant Display Over Other Apps")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ToggleSettingRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = if (testTag != null) Modifier.testTag(testTag) else Modifier
        )
    }
}
