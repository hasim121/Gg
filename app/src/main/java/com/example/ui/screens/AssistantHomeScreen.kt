package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AddComment
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.brain.LiveSessionStatus
import com.example.core.database.MessageEntity
import com.example.ui.viewmodel.AssistantViewModel
import com.example.voice.VoicePipelinePhase

@Composable
fun AssistantHomeScreen(
    viewModel: AssistantViewModel,
    onOpenGeminiSettings: () -> Unit,
    onOpenScreenTab: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val apiKeys by viewModel.activeApiKeySummary.collectAsStateWithLifecycle()
    val selectedModel by viewModel.selectedModel.collectAsStateWithLifecycle()
    val voiceState by viewModel.voiceState.collectAsStateWithLifecycle()
    val ttsState by viewModel.ttsState.collectAsStateWithLifecycle()
    val liveState by viewModel.liveState.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val streamingDraft by viewModel.streamingDraft.collectAsStateWithLifecycle()
    val toolBanner by viewModel.toolStatusBanner.collectAsStateWithLifecycle()
    val errorBanner by viewModel.errorBanner.collectAsStateWithLifecycle()

    var inputText by remember { mutableStateOf("") }
    var pendingVoiceAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            pendingVoiceAction?.invoke()
        }
        pendingVoiceAction = null
    }

    fun withMicPermission(action: () -> Unit) {
        val hasPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (hasPerm) action()
        else {
            pendingVoiceAction = action
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val listState = rememberLazyListState()
    LaunchedEffect(messages.size, streamingDraft) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem((messages.size - 1).coerceAtLeast(0))
        }
    }

    val hasApiKey = apiKeys.isNotEmpty()
    val isLiveConnected = liveState.status != LiveSessionStatus.DISCONNECTED &&
        liveState.status != LiveSessionStatus.ERROR

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp)
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            // Top Assistant Header & Live/Wake Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MayraMiniOrb(
                        isActive = voiceState.phase != VoicePipelinePhase.IDLE || isLiveConnected || ttsState.isSpeaking,
                        modifier = Modifier.size(38.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "MAYRA AI",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = if (isLiveConnected) "Live API • gemini-3.8-live" else "Model • $selectedModel",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(
                        onClick = { viewModel.startNewConversation() },
                        modifier = Modifier.testTag("new_chat_button")
                    ) {
                        Icon(Icons.Default.AddComment, contentDescription = "New chat")
                    }
                    FilterChip(
                        selected = isLiveConnected,
                        onClick = {
                            if (isLiveConnected) viewModel.stopLiveApiConversation()
                            else withMicPermission { viewModel.startLiveApiConversation() }
                        },
                        label = { Text(if (isLiveConnected) "End Live" else "Live Voice") },
                        leadingIcon = {
                            Icon(Icons.Default.GraphicEq, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        modifier = Modifier.testTag("live_api_toggle_chip")
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            // Quick Status Strip: Always-On Wake Word + Voice Playback Controls
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = settings.wakeWordEnabled && voiceState.foregroundServiceRunning,
                    onClick = {
                        val next = !settings.wakeWordEnabled
                        if (next) withMicPermission { viewModel.toggleAlwaysOnService(true) }
                        else viewModel.toggleAlwaysOnService(false)
                    },
                    label = { Text(if (settings.wakeWordEnabled) "Hey MAYRA: ON" else "Hey MAYRA: OFF") },
                    leadingIcon = {
                        Icon(Icons.Default.RecordVoiceOver, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                    modifier = Modifier.testTag("hey_mayra_toggle_chip")
                )

                AssistChip(
                    onClick = { withMicPermission { viewModel.simulateWakePhrase() } },
                    label = { Text("Trigger Wake") },
                    leadingIcon = { Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    modifier = Modifier.testTag("trigger_wake_chip")
                )

                if (ttsState.isSpeaking || ttsState.isPaused ||
                    voiceState.phase == VoicePipelinePhase.COMMAND_LISTENING ||
                    voiceState.phase == VoicePipelinePhase.THINKING ||
                    voiceState.phase == VoicePipelinePhase.WAKE_DETECTED
                ) {
                    AssistChip(
                        onClick = { if (ttsState.isPaused) viewModel.resumeVoice() else viewModel.pauseVoice() },
                        label = { Text(if (ttsState.isPaused) "Resume" else "Pause") },
                        leadingIcon = {
                            Icon(
                                if (ttsState.isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        modifier = Modifier.testTag("pause_resume_voice_chip")
                    )
                    AssistChip(
                        onClick = { viewModel.stopVoiceAndTts() },
                        label = { Text("Stop") },
                        leadingIcon = { Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        modifier = Modifier.testTag("stop_voice_chip")
                    )
                }
            }

            // Non-blocking Missing API Key Prompt
            AnimatedVisibility(visible = !hasApiKey) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Gemini API not configured",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            Text(
                                "Add your API key in Settings → AI Configuration → Gemini API to unlock full Gemini chat, TTS, and Live voice.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = onOpenGeminiSettings,
                            modifier = Modifier.testTag("configure_api_key_banner_button")
                        ) {
                            Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Configure")
                        }
                    }
                }
            }

            // Live API Control Card when connected
            AnimatedVisibility(visible = isLiveConnected) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "Gemini 3.8 Live Session",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Text(
                                    liveState.statusMessage,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilledIconButton(
                                    onClick = { withMicPermission { viewModel.toggleLiveMic() } },
                                    modifier = Modifier.testTag("live_mic_stream_button")
                                ) {
                                    Icon(
                                        if (liveState.isMicStreaming) Icons.Default.Mic else Icons.Default.MicOff,
                                        contentDescription = "Toggle Live Microphone"
                                    )
                                }
                                Button(
                                    onClick = { viewModel.stopLiveApiConversation() },
                                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                                    modifier = Modifier.testTag("live_end_button")
                                ) {
                                    Text("End")
                                }
                            }
                        }
                        if (liveState.userTranscript.isNotBlank() || liveState.modelTranscript.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            if (liveState.userTranscript.isNotBlank()) {
                                Text(
                                    "You: ${liveState.userTranscript}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (liveState.modelTranscript.isNotBlank()) {
                                Text(
                                    "MAYRA: ${liveState.modelTranscript}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            // Active status / tool / error banner
            if (toolBanner != null || voiceState.phase != VoicePipelinePhase.IDLE) {
                Text(
                    text = toolBanner ?: "${voiceState.statusText}${if (voiceState.partialTranscript.isNotBlank()) ": ${voiceState.partialTranscript}" else ""}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }

            if (errorBanner != null) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.16f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = errorBanner.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { viewModel.dismissError() }) { Text("Dismiss") }
                    }
                }
            }

            // Messages or Welcome Empty State
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (messages.isEmpty() && streamingDraft == null) {
                    item {
                        AssistantEmptyWelcomeCard(
                            onSuggestionClick = { prompt -> viewModel.sendMessage(prompt, speakReply = false) },
                            onOpenScreen = onOpenScreenTab
                        )
                    }
                } else {
                    items(messages, key = { it.id }) { msg ->
                        ChatBubble(
                            message = msg,
                            onSpeakClick = { viewModel.speakMessage(msg.content) }
                        )
                    }
                    if (streamingDraft != null) {
                        item {
                            ChatBubble(
                                message = MessageEntity(
                                    conversationId = 0,
                                    role = "model",
                                    content = streamingDraft.orEmpty().ifBlank { "Thinking..." },
                                    modelUsed = selectedModel
                                ),
                                onSpeakClick = {}
                            )
                        }
                    }
                }
            }

            // Bottom Composer Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledIconButton(
                    onClick = {
                        withMicPermission {
                            if (voiceState.phase == VoicePipelinePhase.COMMAND_LISTENING) {
                                viewModel.stopVoiceAndTts()
                            } else {
                                viewModel.startVoiceTurn()
                            }
                        }
                    },
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = if (voiceState.phase == VoicePipelinePhase.COMMAND_LISTENING)
                            MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.surfaceVariant
                    ),
                    modifier = Modifier
                        .size(50.dp)
                        .testTag("assistant_mic_button")
                ) {
                    Icon(
                        imageVector = if (voiceState.phase == VoicePipelinePhase.COMMAND_LISTENING)
                            Icons.Default.Stop else Icons.Default.Mic,
                        contentDescription = "Voice Input"
                    )
                }

                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("assistant_chat_input"),
                    placeholder = { Text("Ask MAYRA in বাংলা or English...") },
                    maxLines = 4,
                    shape = RoundedCornerShape(24.dp)
                )

                FilledIconButton(
                    onClick = {
                        val toSend = inputText
                        inputText = ""
                        viewModel.sendMessage(toSend, speakReply = settings.voiceResponseEnabled)
                    },
                    enabled = inputText.isNotBlank(),
                    modifier = Modifier
                        .size(50.dp)
                        .testTag("assistant_send_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send Message")
                }
            }
        }
    }
}

@Composable
private fun AssistantEmptyWelcomeCard(
    onSuggestionClick: (String) -> Unit,
    onOpenScreen: () -> Unit
) {
    val suggestions = listOf(
        "হেই মায়রা, আমার ফোনের অবস্থা বলো",
        "Open YouTube",
        "আমার স্ক্রিনটা দেখো",
        "Explain how quantum computing works simply"
    )
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            MayraMiniOrb(isActive = true, modifier = Modifier.size(72.dp))
            Spacer(Modifier.height(14.dp))
            Text(
                "Say \"Hey MAYRA\" or \"হেই মায়রা\"",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Conversational Bengali & English assistant with real-time Gemini 3.8 Live voice, neural TTS, screen understanding, app control, and AI Coding Studio.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(16.dp))
            suggestions.forEach { suggestion ->
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .clip(MaterialTheme.shapes.small)
                        .clickable { onSuggestionClick(suggestion) },
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Text(
                        text = suggestion,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onOpenScreen) {
                Text("Open Screen Understanding Dashboard")
            }
        }
    }
}

@Composable
private fun ChatBubble(
    message: MessageEntity,
    onSpeakClick: () -> Unit
) {
    val isUser = message.role == "user"
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .border(
                    width = 1.dp,
                    color = if (isUser) MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
                    else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(18.dp)
                ),
            shape = RoundedCornerShape(18.dp),
            color = if (isUser) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
            else MaterialTheme.colorScheme.surface
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(
                    text = message.content,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (!isUser && message.content.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = message.modelUsed.ifBlank { "MAYRA" },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        IconButton(
                            onClick = onSpeakClick,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                Icons.Default.VolumeUp,
                                contentDescription = "Speak response",
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MayraMiniOrb(isActive: Boolean, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "orb")
    val pulse by transition.animateFloat(
        initialValue = 0.88f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "orb_pulse"
    )
    val c1 = MaterialTheme.colorScheme.primary
    val c2 = MaterialTheme.colorScheme.secondary
    val c3 = MaterialTheme.colorScheme.tertiary

    Canvas(modifier = modifier) {
        val radius = (size.minDimension / 2f) * (if (isActive) pulse else 0.92f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color.White.copy(alpha = 0.85f), c1, c2, c3.copy(alpha = 0.4f), Color.Transparent),
                center = Offset(size.width / 2f, size.height / 2f),
                radius = radius
            ),
            radius = radius
        )
    }
}
