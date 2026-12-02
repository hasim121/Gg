package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SettingsApplications
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.security.ApiKeySummary
import com.example.ui.viewmodel.SettingsAndPermissionsViewModel

@Composable
fun SettingsHubScreen(
    viewModel: SettingsAndPermissionsViewModel,
    onOpenGeminiApi: () -> Unit,
    onOpenVoiceWake: () -> Unit,
    onOpenRgbLighting: () -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenShizuku: () -> Unit,
    onOpenRoot: () -> Unit,
    onOpenSpeakerAuth: () -> Unit,
    onOpenDiagnosticsPrivacy: () -> Unit,
    onOpenScreenTab: () -> Unit,
    onOpenCodingTab: () -> Unit,
    modifier: Modifier = Modifier
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val apiKeys by viewModel.apiKeys.collectAsStateWithLifecycle()
    val selectedModel by viewModel.selectedModel.collectAsStateWithLifecycle()
    val perms by viewModel.permissionsHealth.collectAsStateWithLifecycle()

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .widthIn(max = 760.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Text("MAYRA Settings", style = MaterialTheme.typography.headlineMedium)
            Text(
                "AI Configuration, Always-On Voice, RGB Edge Lighting, Permissions, Shizuku, Root & Diagnostics",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Dark Cyber-Obsidian Theme", style = MaterialTheme.typography.titleMedium)
                        Text("Toggle dark/light Material 3 appearance", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = settings.darkTheme, onCheckedChange = { viewModel.setDarkTheme(it) })
                }
            }
        }

        item {
            SettingsMenuCard(
                icon = Icons.Default.Key,
                title = "AI Configuration → Gemini API",
                subtitle = if (apiKeys.isEmpty()) "No API key configured • Tap to add & test" else "${apiKeys.size} encrypted key(s) • Model: $selectedModel",
                onClick = onOpenGeminiApi,
                testTag = "settings_gemini_api_card"
            )
        }
        item {
            SettingsMenuCard(
                icon = Icons.Default.RecordVoiceOver,
                title = "Voice Assistant & Always-On Wake Word",
                subtitle = "Hey MAYRA (${if (settings.wakeWordEnabled) "ON" else "OFF"}), ${settings.preferredLanguage.label}, TTS & Diagnostics",
                onClick = onOpenVoiceWake,
                testTag = "settings_voice_wake_card"
            )
        }
        item {
            SettingsMenuCard(
                icon = Icons.Default.Lightbulb,
                title = "RGB Edge Lighting",
                subtitle = "${if (settings.rgbEnabled) "Enabled" else "Disabled"} • ${settings.rgbStyle.label}",
                onClick = onOpenRgbLighting,
                testTag = "settings_rgb_card"
            )
        }
        item {
            SettingsMenuCard(
                icon = Icons.Default.Security,
                title = "Permissions & Background Access",
                subtitle = "Mic=${perms.recordAudioGranted}, Accessibility=${perms.accessibilityEnabled}, Overlay=${perms.overlayGranted}",
                onClick = onOpenPermissions,
                testTag = "settings_permissions_card"
            )
        }
        item {
            SettingsMenuCard(
                icon = Icons.Default.SettingsApplications,
                title = "Screen Understanding & Accessibility Control",
                subtitle = "MediaProjection consent, ML Kit OCR & touch safety controls",
                onClick = onOpenScreenTab,
                testTag = "settings_screen_card"
            )
        }
        item {
            SettingsMenuCard(
                icon = Icons.Default.Terminal,
                title = "Shizuku Management",
                subtitle = "Official Shizuku API binder, permissions & restricted diagnostics",
                onClick = onOpenShizuku,
                testTag = "settings_shizuku_card"
            )
        }
        item {
            SettingsMenuCard(
                icon = Icons.Default.AdminPanelSettings,
                title = "Root Management (MAYRA ROOT MASTER)",
                subtitle = "Mode: ${settings.rootAccessMode.label} • Allowlisted commands & fallback",
                onClick = onOpenRoot,
                testTag = "settings_root_card"
            )
        }
        item {
            SettingsMenuCard(
                icon = Icons.Default.Fingerprint,
                title = "Speaker Authentication & Biometric Gate",
                subtitle = "AES-256-GCM voice profiles & sensitive action verification",
                onClick = onOpenSpeakerAuth,
                testTag = "settings_speaker_auth_card"
            )
        }
        item {
            SettingsMenuCard(
                icon = Icons.Default.Code,
                title = "AI Coding Studio",
                subtitle = "13 code formats, syntax highlighting, ZIP/SAF & Gemini review",
                onClick = onOpenCodingTab,
                testTag = "settings_coding_studio_card"
            )
        }
        item {
            SettingsMenuCard(
                icon = Icons.Default.Shield,
                title = "Privacy, Security & Audit Diagnostics",
                subtitle = "Redaction rules, history privacy & execution audit logs",
                onClick = onOpenDiagnosticsPrivacy,
                testTag = "settings_diagnostics_card"
            )
        }
    }
}

@Composable
private fun SettingsMenuCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    testTag: String
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag(testTag),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GeminiApiSettingsScreen(
    viewModel: SettingsAndPermissionsViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val apiKeys by viewModel.apiKeys.collectAsStateWithLifecycle()
    val selectedModel by viewModel.selectedModel.collectAsStateWithLifecycle()
    val models by viewModel.availableModels.collectAsStateWithLifecycle()
    val feedback by viewModel.apiAuthFeedback.collectAsStateWithLifecycle()
    val isTesting by viewModel.isTestingConnection.collectAsStateWithLifecycle()

    var newLabel by remember { mutableStateOf("Primary Gemini Key") }
    var newKeyInput by remember { mutableStateOf("") }
    var showNewKeyChars by remember { mutableStateOf(false) }
    var editingKey by remember { mutableStateOf<ApiKeySummary?>(null) }
    var editLabel by remember { mutableStateOf("") }
    var editRawKey by remember { mutableStateOf("") }

    if (editingKey != null) {
        val target = editingKey!!
        AlertDialog(
            onDismissRequest = { editingKey = null },
            title = { Text("Edit / Replace Key") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = editLabel, onValueChange = { editLabel = it }, label = { Text("Label") })
                    OutlinedTextField(
                        value = editRawKey,
                        onValueChange = { editRawKey = it },
                        label = { Text("New API Key (leave blank to keep existing)") },
                        visualTransformation = PasswordVisualTransformation()
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.replaceApiKey(target.id, editLabel, editRawKey.ifBlank { null })
                    editingKey = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editingKey = null }) { Text("Cancel") } }
        )
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Gemini API Configuration") },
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
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Official Google Gemini Developer API", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "Keys are encrypted locally with AES-256-GCM (Android Keystore), treated as opaque credentials, verified against generativelanguage.googleapis.com/v1beta/models via x-goog-api-key, and never logged.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(
                            onClick = {
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey"))
                                context.startActivity(intent)
                            },
                            modifier = Modifier.testTag("open_ai_studio_link_button")
                        ) {
                            Icon(Icons.Default.OpenInNew, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Get API Key in Google AI Studio")
                        }
                    }
                }
            }

            if (feedback != null) {
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                        Text(
                            text = feedback.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            }

            // Add New Key Card
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Add Gemini API Key", style = MaterialTheme.typography.titleMedium)
                        OutlinedTextField(
                            value = newLabel,
                            onValueChange = { newLabel = it },
                            label = { Text("Key Label") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = newKeyInput,
                            onValueChange = { newKeyInput = it },
                            label = { Text("Paste Gemini API Key") },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("gemini_api_key_input"),
                            visualTransformation = if (showNewKeyChars) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(onClick = { showNewKeyChars = !showNewKeyChars }) {
                                    Icon(
                                        if (showNewKeyChars) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        contentDescription = "Toggle key visibility"
                                    )
                                }
                            },
                            singleLine = true
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Button(
                                onClick = {
                                    viewModel.addAndTestApiKey(newLabel, newKeyInput)
                                    newKeyInput = ""
                                },
                                enabled = !isTesting,
                                modifier = Modifier.testTag("save_and_test_api_key_button")
                            ) {
                                Text("Save & Test Connection")
                            }
                            if (isTesting) CircularProgressIndicator(modifier = Modifier.size(22.dp))
                        }
                    }
                }
            }

            // Saved Keys List
            if (apiKeys.isNotEmpty()) {
                item { Text("Saved Encrypted Keys", style = MaterialTheme.typography.titleMedium) }
                items(apiKeys, key = { it.id }) { keyItem ->
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                    RadioButton(selected = keyItem.isActive, onClick = { viewModel.setActiveApiKey(keyItem.id) })
                                    Column {
                                        Text("${keyItem.label} (${keyItem.maskedPreview})", style = MaterialTheme.typography.titleMedium)
                                        Text("Status: ${keyItem.lastAuthStatus}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                    }
                                }
                                Row {
                                    IconButton(onClick = { viewModel.testKeyConnection(keyItem.id) }) {
                                        Icon(Icons.Default.Refresh, contentDescription = "Test key")
                                    }
                                    IconButton(onClick = {
                                        editingKey = keyItem
                                        editLabel = keyItem.label
                                        editRawKey = ""
                                    }) {
                                        Icon(Icons.Default.Edit, contentDescription = "Edit key")
                                    }
                                    IconButton(onClick = { viewModel.deleteApiKey(keyItem.id) }) {
                                        Icon(Icons.Default.Delete, contentDescription = "Delete key")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Model Catalog Selection
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Gemini Model Selection", style = MaterialTheme.typography.titleMedium)
                    OutlinedButton(
                        onClick = { viewModel.testActiveConnection() },
                        modifier = Modifier.testTag("refresh_models_button")
                    ) {
                        Icon(Icons.Default.Refresh, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Refresh Catalog")
                    }
                }
            }
            items(models, key = { it.id }) { model ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { viewModel.selectGeminiModel(model.id) },
                    colors = CardDefaults.cardColors(
                        containerColor = if (model.id == selectedModel)
                            MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surface
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(model.displayName, style = MaterialTheme.typography.titleMedium)
                            Text(
                                "${model.id}${if (model.supportsTts) " • TTS" else ""}${if (model.supportsLiveApi) " • Live API" else ""}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        if (model.id == selectedModel) {
                            Icon(Icons.Default.CheckCircle, contentDescription = "Selected model", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
}
