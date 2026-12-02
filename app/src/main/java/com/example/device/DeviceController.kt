package com.example.device

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.provider.Settings
import android.view.KeyEvent

data class DeviceTelemetrySnapshot(
    val deviceModel: String,
    val manufacturer: String,
    val androidVersion: String,
    val sdkInt: Int,
    val batteryPercent: Int,
    val isCharging: Boolean,
    val isPowerSaveMode: Boolean,
    val freeStorageGb: Double,
    val totalStorageGb: Double,
    val networkStatus: String,
    val mediaVolumePercent: Int
)

open class DeviceController(private val context: Context?) {

    open fun getDeviceTelemetry(): DeviceTelemetrySnapshot {
        val ctx = context ?: return DeviceTelemetrySnapshot(
            deviceModel = "TestDevice",
            manufacturer = "TestOEM",
            androidVersion = "15",
            sdkInt = 35,
            batteryPercent = 85,
            isCharging = false,
            isPowerSaveMode = false,
            freeStorageGb = 32.0,
            totalStorageGb = 128.0,
            networkStatus = "Offline",
            mediaVolumePercent = 50
        )
        val batteryIntent = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val batteryPct = if (level >= 0 && scale > 0) ((level * 100f) / scale).toInt() else -1
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val powerManager = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val isPowerSave = powerManager?.isPowerSaveMode == true

        val statFs = StatFs(Environment.getDataDirectory().path)
        val totalBytes = statFs.totalBytes.toDouble()
        val availBytes = statFs.availableBytes.toDouble()
        val gbDiv = 1024.0 * 1024.0 * 1024.0

        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val networkStatus = runCatching {
            val active = cm?.activeNetwork
            val caps = if (active != null) cm.getNetworkCapabilities(active) else null
            when {
                caps == null -> "Offline"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi Connected"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile Data Connected"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet Connected"
                else -> "Connected"
            }
        }.getOrDefault("Unknown")

        val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val maxVol = audio?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 15
        val curVol = audio?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
        val volPct = (curVol * 100) / maxVol

        return DeviceTelemetrySnapshot(
            deviceModel = Build.MODEL ?: "Android Device",
            manufacturer = Build.MANUFACTURER ?: "Unknown",
            androidVersion = Build.VERSION.RELEASE ?: "Unknown",
            sdkInt = Build.VERSION.SDK_INT,
            batteryPercent = batteryPct,
            isCharging = isCharging,
            isPowerSaveMode = isPowerSave,
            freeStorageGb = availBytes / gbDiv,
            totalStorageGb = totalBytes / gbDiv,
            networkStatus = networkStatus,
            mediaVolumePercent = volPct
        )
    }

    open fun openSystemSettings(target: String): Result<String> {
        val ctx = context ?: return Result.failure(IllegalStateException("Context unavailable"))
        val action = when (target.trim().lowercase()) {
            "wifi", "wi-fi", "ওয়াইফাই" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth", "ব্লুটুথ" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "accessibility", "অ্যাক্সেসিবিলিটি" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            "battery", "ব্যাটারি" -> Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS
            "notifications", "notification", "নোটিফিকেশন" -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    Settings.ACTION_APP_NOTIFICATION_SETTINGS
                } else {
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS
                }
            }
            "overlay", "draw_over_apps" -> Settings.ACTION_MANAGE_OVERLAY_PERMISSION
            "voice_assistant", "assistant" -> Settings.ACTION_VOICE_INPUT_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }

        val intent = Intent(action).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (action == Settings.ACTION_APP_NOTIFICATION_SETTINGS && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
            } else if (action == Settings.ACTION_MANAGE_OVERLAY_PERMISSION || action == Settings.ACTION_APPLICATION_DETAILS_SETTINGS) {
                data = Uri.parse("package:${ctx.packageName}")
            }
        }
        return runCatching {
            ctx.startActivity(intent)
            "Opened $target settings."
        }
    }

    open fun adjustVolume(direction: String): String {
        val audio = context?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return "Audio service unavailable."
        return when (direction.trim().lowercase()) {
            "up", "increase", "বাড়াও" -> {
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                "Increased media volume."
            }
            "down", "decrease", "কমাও" -> {
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                "Decreased media volume."
            }
            "mute", "silent", "মিউট" -> {
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
                "Muted media volume."
            }
            "unmute", "আনমিউট" -> {
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI)
                "Unmuted media volume."
            }
            else -> "Unsupported volume action: $direction"
        }
    }

    open fun controlMediaPlayback(command: String): String {
        val audio = context?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return "Audio service unavailable."
        val keyCode = when (command.trim().lowercase()) {
            "play", "resume", "চালাও" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause", "stop", "থামাও" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "toggle", "play_pause" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "next", "পরের" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous", "prev", "আগের" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            else -> return "Unsupported media command: $command"
        }
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        return "Sent media command: $command"
    }
}
