package com.example.ui.screens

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.ScreenShare
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.StopScreenShare
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.screen.AccessibleUiNode
import com.example.ui.viewmodel.DeviceAndScreenViewModel

@Composable
fun LiveScreenDashboard(
    viewModel: DeviceAndScreenViewModel,
    onOpenAccessibilitySettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val captureState by viewModel.screenCaptureState.collectAsStateWithLifecycle()
    val accessSnap by viewModel.accessibilitySnapshot.collectAsStateWithLifecycle()
    val report by viewModel.screenReport.collectAsStateWithLifecycle()
    val qaAnswer by viewModel.screenQaAnswer.collectAsStateWithLifecycle()
    val isAnalyzing by viewModel.isAnalyzingScreen.collectAsStateWithLifecycle()

    var screenQuestion by remember { mutableStateOf("এই স্ক্রিনে কী লেখা আছে এবং কী কী অপশন আছে?") }
    var pendingClickNode by remember { mutableStateOf<AccessibleUiNode?>(null) }

    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        viewModel.onScreenCaptureConsentResult(result.resultCode, result.data)
    }

    if (pendingClickNode != null) {
        val node = pendingClickNode!!
        val label = node.text.ifBlank { node.contentDescription }.ifBlank { "Element #${node.index}" }
        AlertDialog(
            onDismissRequest = { pendingClickNode = null },
            title = { Text("Confirm Screen Interaction") },
            text = { Text("Allow MAYRA AI to tap \"$label\" via Accessibility Service?") },
            confirmButton = {
                Button(onClick = {
                    viewModel.performScreenClick(label, confirmed = true)
                    pendingClickNode = null
                }) { Text("Confirm Tap") }
            },
            dismissButton = {
                TextButton(onClick = { pendingClickNode = null }) { Text("Cancel") }
            }
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .widthIn(max = 760.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("Screen Understanding & Control", style = MaterialTheme.typography.headlineMedium)
            Text(
                "Consent-based MediaProjection OCR + Accessibility UI Tree with automatic OTP/password redaction.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // MediaProjection & Accessibility Status Controls
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text("Consent & Active Controls", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }

                    Text(
                        "Screen Sharing: ${captureState.statusMessage}",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        "Accessibility: ${if (accessSnap.isServiceConnected) "Connected" else if (accessSnap.isSystemSettingEnabled) "Enabled (connecting)" else "Not Enabled"} • Touch Control: ${if (accessSnap.isControlPaused) "PAUSED" else "ACTIVE"}",
                        style = MaterialTheme.typography.bodyMedium
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (!captureState.isSharingActive) {
                            Button(
                                onClick = { mediaProjectionLauncher.launch(viewModel.createScreenCaptureConsentIntent()) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("start_screen_capture_button")
                            ) {
                                Icon(Icons.Default.ScreenShare, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Share Screen")
                            }
                        } else {
                            Button(
                                onClick = { viewModel.stopScreenSharing() },
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("stop_screen_capture_button")
                            ) {
                                Icon(Icons.Default.StopScreenShare, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Stop Sharing")
                            }
                        }

                        OutlinedButton(
                            onClick = { viewModel.toggleTouchControlPause() },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("stop_touch_control_button")
                        ) {
                            Icon(Icons.Default.PauseCircle, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (accessSnap.isControlPaused) "Resume Control" else "Stop Control")
                        }
                    }

                    if (!accessSnap.isServiceConnected) {
                        OutlinedButton(
                            onClick = onOpenAccessibilitySettings,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.AccessibilityNew, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Open Android Accessibility Settings")
                        }
                    }
                }
            }
        }

        // Visual Q&A Card
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Ask Gemini About Current Screen", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = screenQuestion,
                        onValueChange = { screenQuestion = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("screen_question_input"),
                        label = { Text("Screen Question (Bengali / English)") }
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { viewModel.analyzeScreenNow() },
                            modifier = Modifier.testTag("analyze_screen_ocr_button")
                        ) {
                            Text("Run OCR Scan")
                        }
                        Button(
                            onClick = { viewModel.askGeminiAboutScreen(screenQuestion) },
                            modifier = Modifier.testTag("ask_screen_gemini_button")
                        ) {
                            Icon(Icons.Default.AutoAwesome, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Ask MAYRA")
                        }
                    }
                    if (isAnalyzing) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp))
                    }
                    if (qaAnswer != null) {
                        Text(
                            text = qaAnswer.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }

        // OCR Report
        if (report.ocrLines.isNotEmpty() || report.sanitizedOcrText.isNotBlank()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Redacted OCR Output (${report.redactedCount} redacted)", style = MaterialTheme.typography.titleMedium)
                        report.ocrLines.take(20).forEach { line ->
                            Text("${line.lineNumber}. ${line.text}", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }

        // Accessibility UI Elements
        if (accessSnap.visibleNodes.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Detected UI Elements (${accessSnap.visibleNodes.size})", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton(onClick = { viewModel.scrollScreen("up") }) { Text("Scroll Up") }
                        TextButton(onClick = { viewModel.scrollScreen("down") }) { Text("Scroll Down") }
                    }
                }
            }
            items(accessSnap.visibleNodes.take(25)) { node ->
                val label = node.text.ifBlank { node.contentDescription }
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("#${node.index} $label", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            Text("${node.className} ${if (node.isClickable) "• clickable" else ""}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (node.isClickable && !node.isPasswordRedacted) {
                            OutlinedButton(onClick = { pendingClickNode = node }) {
                                Icon(Icons.Default.TouchApp, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Tap")
                            }
                        }
                    }
                }
            }
        }
    }
}
