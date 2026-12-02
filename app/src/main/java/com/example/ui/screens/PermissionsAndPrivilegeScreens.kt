package com.example.ui.screens

import android.Manifest
import android.os.Build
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.example.core.settings.RootAccessMode
import com.example.privilege.root.RestrictedRootCommandId
import com.example.privilege.shizuku.RestrictedShizukuCommandId
import com.example.ui.viewmodel.SettingsAndPermissionsViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PermissionsDashboardScreen(
    viewModel: SettingsAndPermissionsViewModel,
    onBack: () -> Unit
) {
    val perms by viewModel.permissionsHealth.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) { viewModel.refreshPermissionsSnapshot() }

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        viewModel.refreshPermissionsSnapshot()
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        viewModel.refreshPermissionsSnapshot()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Permissions & Background Access") },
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
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                OutlinedButton(
                    onClick = { viewModel.refreshPermissionsSnapshot() },
                    modifier = Modifier.testTag("refresh_permissions_button")
                ) { Text("Refresh Real Permission Status") }
            }

            item {
                PermissionRowCard(
                    title = "Microphone (RECORD_AUDIO)",
                    granted = perms.recordAudioGranted,
                    detail = "Required for Hey MAYRA wake word, voice commands, and Gemini 3.8 Live voice. Background service running: ${perms.voiceFgsRunning}. In Android App Info → Permissions → Microphone, choose 'Allow only while using the app' (Android requires an active foreground service for background mic).",
                    actionLabel = if (perms.recordAudioGranted) "Open App Settings" else "Request Microphone",
                    onAction = {
                        if (perms.recordAudioGranted) viewModel.openSystemSettings("notifications")
                        else micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                )
            }

            item {
                PermissionRowCard(
                    title = "Notifications (POST_NOTIFICATIONS)",
                    granted = perms.postNotificationsGranted && perms.notificationsEnabledInSystem,
                    detail = "Displays the persistent assistant notification with immediate Stop Listening and Stop Assistant controls.",
                    actionLabel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !perms.postNotificationsGranted)
                        "Grant Notifications" else "Notification Settings",
                    onAction = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !perms.postNotificationsGranted) {
                            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            viewModel.openSystemSettings("notifications")
                        }
                    }
                )
            }

            item {
                PermissionRowCard(
                    title = "Accessibility Service",
                    granted = perms.accessibilityEnabled,
                    detail = "Enables MAYRA AI Screen Assistant to read visible UI labels and perform user-confirmed taps/scrolls. Passwords and OTPs are automatically excluded.",
                    actionLabel = "Open Accessibility Settings",
                    onAction = { viewModel.openSystemSettings("accessibility") }
                )
            }

            item {
                PermissionRowCard(
                    title = "Display Over Other Apps (SYSTEM_ALERT_WINDOW)",
                    granted = perms.overlayGranted,
                    detail = "Required to render ultra-thin RGB edge-light animations over other apps when Hey MAYRA wakes in the background.",
                    actionLabel = "Open Overlay Settings",
                    onAction = { viewModel.openSystemSettings("overlay") }
                )
            }

            item {
                PermissionRowCard(
                    title = "Battery Optimization & Background Access",
                    granted = perms.ignoringBatteryOptimizations && !perms.batterySaverActive,
                    detail = "Battery Saver Active=${perms.batterySaverActive}, Unrestricted Battery=${perms.ignoringBatteryOptimizations}. For Samsung Galaxy A14 5G / One UI, set MAYRA AI Battery to 'Unrestricted' so background wake service is not aggressively suspended.",
                    actionLabel = "Open Battery Settings",
                    onAction = { viewModel.openSystemSettings("battery") }
                )
            }

            item {
                PermissionRowCard(
                    title = "Screen Capture (MediaProjection)",
                    granted = perms.screenCaptureActive,
                    detail = "Granted per session via the Android system screen-sharing dialog on the Screen tab, with a one-tap Stop Sharing control.",
                    actionLabel = "Active: ${perms.screenCaptureActive}",
                    onAction = {}
                )
            }
        }
    }
}

@Composable
private fun PermissionRowCard(
    title: String,
    granted: Boolean,
    detail: String,
    actionLabel: String,
    onAction: () -> Unit
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (granted) Icons.Default.CheckCircle else Icons.Default.Warning,
                    contentDescription = null,
                    tint = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "$title • ${if (granted) "GRANTED / ACTIVE" else "ACTION NEEDED"}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (actionLabel.isNotBlank() && !actionLabel.startsWith("Active:")) {
                OutlinedButton(onClick = onAction) { Text(actionLabel) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShizukuManagementScreen(
    viewModel: SettingsAndPermissionsViewModel,
    onBack: () -> Unit
) {
    val status by viewModel.shizukuStatus.collectAsStateWithLifecycle()
    val cmdOut by viewModel.privilegedCommandOutput.collectAsStateWithLifecycle()

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Shizuku Management") },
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
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Official Shizuku API Status", style = MaterialTheme.typography.titleMedium)
                        Text("Shizuku App Installed: ${status.shizukuAppInstalled}")
                        Text("Binder Alive: ${status.binderAlive}")
                        Text("Permission Granted: ${status.permissionGranted}")
                        Text("Diagnostic: ${status.lastDiagnostic}", style = MaterialTheme.typography.labelSmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { viewModel.refreshShizuku() }) { Text("Refresh Status") }
                            OutlinedButton(onClick = { viewModel.requestShizukuPermission() }) { Text("Request Permission") }
                        }
                    }
                }
            }

            item { Text("Allowlisted Shizuku Diagnostics", style = MaterialTheme.typography.titleMedium) }
            items(RestrictedShizukuCommandId.entries) { cmd ->
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(cmd.name, style = MaterialTheme.typography.titleMedium)
                            Text(cmd.description, style = MaterialTheme.typography.bodyMedium)
                        }
                        OutlinedButton(onClick = { viewModel.runShizukuCommand(cmd) }) { Text("Run") }
                    }
                }
            }

            if (cmdOut != null) {
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                        Text(cmdOut.orEmpty(), modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RootManagementScreen(
    viewModel: SettingsAndPermissionsViewModel,
    onBack: () -> Unit
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val rootStatus by viewModel.rootStatus.collectAsStateWithLifecycle()
    val isRequestingRoot by viewModel.isRequestingRoot.collectAsStateWithLifecycle()
    val cmdOut by viewModel.privilegedCommandOutput.collectAsStateWithLifecycle()
    var pendingConfirm by remember { mutableStateOf<RestrictedRootCommandId?>(null) }

    LaunchedEffect(Unit) { viewModel.probeRoot() }

    if (pendingConfirm != null) {
        val cmd = pendingConfirm!!
        AlertDialog(
            onDismissRequest = { pendingConfirm = null },
            title = { Text("Confirm Allowlisted Root Action") },
            text = { Text("Execute restricted command '${cmd.title}'? Arbitrary AI shell commands are blocked.") },
            confirmButton = {
                Button(onClick = {
                    viewModel.runRootCommand(cmd, confirmed = true)
                    pendingConfirm = null
                }) { Text("Confirm") }
            },
            dismissButton = { TextButton(onClick = { pendingConfirm = null }) { Text("Cancel") } }
        )
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("MAYRA ROOT MASTER") },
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
                        Text("Root Authorization & Managed Session", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            text = "Status: ${rootStatus.authorizationState.label}",
                            style = MaterialTheme.typography.titleMedium,
                            color = when (rootStatus.authorizationState) {
                                com.example.privilege.root.RootAuthorizationState.ROOT_AUTHORIZED_AND_WORKING -> MaterialTheme.colorScheme.primary
                                com.example.privilege.root.RootAuthorizationState.ROOT_AVAILABLE_BUT_NOT_AUTHORIZED -> MaterialTheme.colorScheme.tertiary
                                com.example.privilege.root.RootAuthorizationState.ROOT_NOT_AVAILABLE -> MaterialTheme.colorScheme.error
                            }
                        )
                        Text("su Binary Present: ${rootStatus.suBinaryPresent} ${rootStatus.suBinaryPath ?: ""}")
                        Text("Verified UID: ${rootStatus.uid?.toString() ?: "Not verified"} • Session Active: ${rootStatus.sessionActive}")
                        if (!rootStatus.suVersion.isNullOrBlank()) {
                            Text("Manager Version: ${rootStatus.suVersion}", style = MaterialTheme.typography.labelSmall)
                        }
                        Text("Diagnostic: ${rootStatus.lastDiagnostic}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { viewModel.requestRootAuthorization() },
                                enabled = !isRequestingRoot,
                                modifier = Modifier.testTag("request_root_auth_button")
                            ) {
                                Text(if (rootStatus.sessionActive) "Reconnect Root" else "Request Root Authorization")
                            }
                            OutlinedButton(
                                onClick = { viewModel.probeRoot() },
                                modifier = Modifier.testTag("probe_root_button")
                            ) {
                                Text("Probe Safely")
                            }
                        }

                        Spacer(Modifier.height(4.dp))
                        Text("Privilege Mode", style = MaterialTheme.typography.titleSmall)
                        RootAccessMode.entries.forEach { mode ->
                            FilterChip(
                                selected = settings.rootAccessMode == mode,
                                onClick = { viewModel.setRootMode(mode) },
                                label = { Text("${mode.label} — ${mode.description}") }
                            )
                        }
                    }
                }
            }

            items(RestrictedRootCommandId.entries) { cmd ->
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(cmd.title, style = MaterialTheme.typography.titleMedium)
                            Text("Requires ${cmd.requiredMode.label}", style = MaterialTheme.typography.labelSmall)
                        }
                        OutlinedButton(onClick = { pendingConfirm = cmd }) { Text("Execute") }
                    }
                }
            }

            if (cmdOut != null) {
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                        Text(cmdOut.orEmpty(), modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpeakerAuthScreen(
    viewModel: SettingsAndPermissionsViewModel,
    onBack: () -> Unit
) {
    val profile by viewModel.speakerProfile.collectAsStateWithLifecycle()
    val samplesCount by viewModel.enrollmentSamplesCount.collectAsStateWithLifecycle()
    val statusMsg by viewModel.speakerVerificationStatus.collectAsStateWithLifecycle()
    val perms by viewModel.permissionsHealth.collectAsStateWithLifecycle()
    var ownerName by remember { mutableStateOf("Owner") }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Speaker Authentication") },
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
                        Text("AES-256-GCM Encrypted Voice Profile", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Security Policy: Voice recognition alone never authorizes sensitive device actions. Biometric or device credential confirmation is always required.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text("Biometric Hardware Ready: ${perms.biometricAvailable}", style = MaterialTheme.typography.labelSmall)
                        if (profile != null) {
                            Text("Enrolled Profile: ${profile!!.displayName} (${profile!!.sampleCount} samples)")
                            OutlinedButton(onClick = { viewModel.deleteVoiceProfile() }) { Text("Delete Voice Profile") }
                        } else {
                            Text("No voice profile enrolled yet.")
                        }
                    }
                }
            }

            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Enroll / Verify Speaker Embedding", style = MaterialTheme.typography.titleMedium)
                        OutlinedTextField(
                            value = ownerName,
                            onValueChange = { ownerName = it },
                            label = { Text("Profile Name") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { viewModel.captureVoiceEnrollmentSample() }) {
                                Text("Add Sample ($samplesCount)")
                            }
                            Button(onClick = { viewModel.finalizeVoiceEnrollment(ownerName) }) {
                                Text("Save Encrypted Profile")
                            }
                        }
                        OutlinedButton(onClick = { viewModel.testSpeakerVerification() }) {
                            Text("Run Speaker Similarity Check")
                        }
                        if (statusMsg != null) {
                            Text(statusMsg.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiagnosticsAndPrivacyScreen(
    viewModel: SettingsAndPermissionsViewModel,
    onBack: () -> Unit
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val logs by viewModel.auditLogs.collectAsStateWithLifecycle()
    val diag by viewModel.diagnosticsSnapshot.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        if (diag.components.isEmpty()) {
            viewModel.runFullSystemDiagnostic()
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("System Diagnostics, Privacy & Logs") },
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
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Live Subsystem Diagnostics", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        if (diag.lastFullRunAtMs > 0L) {
                            val fmt = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
                            Text(
                                "Last diagnostic run: ${fmt.format(java.util.Date(diag.lastFullRunAtMs))}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Button(
                            onClick = { viewModel.runFullSystemDiagnostic() },
                            enabled = !diag.isRunning,
                            modifier = Modifier.testTag("run_full_diagnostic_button")
                        ) {
                            Text(if (diag.isRunning) "Running Diagnostics..." else "Run Full Diagnostic")
                        }
                    }
                }
            }

            items(diag.components, key = { it.id }) { report ->
                val statusColor = when (report.status) {
                    com.example.core.diagnostics.DiagnosticStatus.WORKING -> MaterialTheme.colorScheme.primary
                    com.example.core.diagnostics.DiagnosticStatus.NOT_AVAILABLE -> MaterialTheme.colorScheme.onSurfaceVariant
                    com.example.core.diagnostics.DiagnosticStatus.NOT_AUTHORIZED -> MaterialTheme.colorScheme.tertiary
                    com.example.core.diagnostics.DiagnosticStatus.ERROR -> MaterialTheme.colorScheme.error
                    com.example.core.diagnostics.DiagnosticStatus.NOT_TESTED -> MaterialTheme.colorScheme.secondary
                }
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(report.name, style = MaterialTheme.typography.titleMedium)
                            Text(
                                report.status.label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = statusColor
                            )
                        }
                        Text(report.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ToggleSettingRow(
                            title = "Redact Passwords, OTPs & Cards in Screen OCR",
                            checked = settings.screenRedactionEnabled,
                            onCheckedChange = { viewModel.setScreenRedaction(it) }
                        )
                        ToggleSettingRow(
                            title = "Require Confirmation for Privileged / Sensitive Actions",
                            checked = settings.requirePrivilegedConfirmation,
                            onCheckedChange = { viewModel.setRequirePrivilegedConfirmation(it) }
                        )
                        ToggleSettingRow(
                            title = "Save Conversation History Locally (Room)",
                            checked = settings.saveConversationHistory,
                            onCheckedChange = { viewModel.setSaveHistory(it) }
                        )
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Execution Audit Logs (${logs.size})", style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = { viewModel.clearAuditLogs() }) { Text("Clear Logs") }
                }
            }

            items(logs, key = { it.id }) { log ->
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text("[${log.category}] ${log.action} • ${log.outcome}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Text(log.detail, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}
