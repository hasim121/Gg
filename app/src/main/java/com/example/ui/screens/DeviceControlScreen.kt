package com.example.ui.screens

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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Launch
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.VolumeDown
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.device.AppFilterMode
import com.example.device.AppSortMode
import com.example.device.InstalledAppInfo
import com.example.ui.viewmodel.DeviceAndScreenViewModel

@Composable
fun DeviceControlScreen(
    viewModel: DeviceAndScreenViewModel,
    modifier: Modifier = Modifier
) {
    val apps by viewModel.apps.collectAsStateWithLifecycle()
    val query by viewModel.appQuery.collectAsStateWithLifecycle()
    val filter by viewModel.filterMode.collectAsStateWithLifecycle()
    val sort by viewModel.sortMode.collectAsStateWithLifecycle()
    val telemetry by viewModel.telemetry.collectAsStateWithLifecycle()
    val statusMsg by viewModel.deviceStatusMessage.collectAsStateWithLifecycle()

    Column(
        modifier = modifier
            .fillMaxSize()
            .widthIn(max = 760.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Device & App Control", style = MaterialTheme.typography.headlineMedium)
            IconButton(
                onClick = {
                    viewModel.refreshTelemetry()
                    viewModel.refreshInstalledApps()
                },
                modifier = Modifier.testTag("refresh_device_button")
            ) {
                Icon(Icons.Default.Refresh, contentDescription = "Refresh device telemetry and apps")
            }
        }

        if (statusMsg != null) {
            Text(
                text = statusMsg.orEmpty(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(bottom = 6.dp)
            )
        }

        // Telemetry Summary Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "${telemetry.manufacturer} ${telemetry.deviceModel} • Android ${telemetry.androidVersion}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.BatteryChargingFull, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(4.dp))
                        Text("${telemetry.batteryPercent}%${if (telemetry.isCharging) " ⚡" else ""}", style = MaterialTheme.typography.bodyMedium)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Storage, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.secondary)
                        Spacer(Modifier.width(4.dp))
                        Text("${"%.1f".format(telemetry.freeStorageGb)}/${"%.0f".format(telemetry.totalStorageGb)} GB", style = MaterialTheme.typography.bodyMedium)
                    }
                    Text(telemetry.networkStatus, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.tertiary)
                }

                // Quick Device Controls
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AssistChip(onClick = { viewModel.openSettings("wifi") }, label = { Text("Wi-Fi") }, leadingIcon = { Icon(Icons.Default.Wifi, null, Modifier.size(16.dp)) })
                    AssistChip(onClick = { viewModel.openSettings("bluetooth") }, label = { Text("Bluetooth") }, leadingIcon = { Icon(Icons.Default.Bluetooth, null, Modifier.size(16.dp)) })
                    AssistChip(onClick = { viewModel.openSettings("settings") }, label = { Text("Settings") }, leadingIcon = { Icon(Icons.Default.Settings, null, Modifier.size(16.dp)) })
                    AssistChip(onClick = { viewModel.adjustVolume("up") }, label = { Text("Vol +") }, leadingIcon = { Icon(Icons.Default.VolumeUp, null, Modifier.size(16.dp)) })
                    AssistChip(onClick = { viewModel.adjustVolume("down") }, label = { Text("Vol -") }, leadingIcon = { Icon(Icons.Default.VolumeDown, null, Modifier.size(16.dp)) })
                    AssistChip(onClick = { viewModel.controlMedia("toggle") }, label = { Text("Play/Pause") }, leadingIcon = { Icon(Icons.Default.PlayArrow, null, Modifier.size(16.dp)) })
                    AssistChip(onClick = { viewModel.controlMedia("next") }, label = { Text("Next") }, leadingIcon = { Icon(Icons.Default.SkipNext, null, Modifier.size(16.dp)) })
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // App Search & Filters
        OutlinedTextField(
            value = query,
            onValueChange = { viewModel.updateAppSearch(it) },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("app_search_input"),
            placeholder = { Text("Search installed apps (${apps.size})...") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            singleLine = true
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AppFilterMode.entries.forEach { mode ->
                FilterChip(
                    selected = filter == mode,
                    onClick = { viewModel.updateFilter(mode) },
                    label = { Text(mode.name.replace("_", " ")) }
                )
            }
            AppSortMode.entries.forEach { s ->
                FilterChip(
                    selected = sort == s,
                    onClick = { viewModel.updateSort(s) },
                    label = { Text(s.name.replace("_", " ")) }
                )
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(apps, key = { it.packageName }) { app ->
                InstalledAppCard(app = app, onLaunch = { viewModel.launchApp(app) })
            }
        }
    }
}

@Composable
private fun InstalledAppCard(app: InstalledAppInfo, onLaunch: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.Apps, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(app.label, style = MaterialTheme.typography.titleMedium)
                    Text(
                        "${app.packageName} • v${app.versionName}${if (app.isSystemApp) " • System" else ""}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            IconButton(
                onClick = onLaunch,
                modifier = Modifier.testTag("launch_app_${app.packageName}")
            ) {
                Icon(Icons.Default.Launch, contentDescription = "Launch ${app.label}")
            }
        }
    }
}
