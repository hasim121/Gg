package com.example.device

import android.content.Context
import android.content.Intent
import android.provider.MediaStore
import android.provider.Settings

sealed interface AppLaunchResult {
    data class Launched(val appName: String, val packageName: String) : AppLaunchResult
    data class NotFound(val requestedName: String) : AppLaunchResult
    data class Failed(val reason: String) : AppLaunchResult
}

open class ApplicationLaunchEngine(
    private val context: Context?,
    private val discoveryEngine: ApplicationDiscoveryEngine
) {
    private val multilingualAliases: Map<String, List<String>> = mapOf(
        "youtube" to listOf("youtube", "ইউটিউব", "ইউ টিউব", "yt"),
        "whatsapp" to listOf("whatsapp", "হোয়াটসঅ্যাপ", "হোয়াটসঅ্যাপ", "ওয়াটসঅ্যাপ"),
        "settings" to listOf("settings", "সেটিংস", "সেটিং"),
        "camera" to listOf("camera", "ক্যামেরা"),
        "gallery" to listOf("gallery", "photos", "গ্যালারি", "ফটো"),
        "phone" to listOf("phone", "dialer", "ফোন", "ডায়ালার", "কল"),
        "messages" to listOf("messages", "sms", "মেসেজ", "এসএমএস"),
        "chrome" to listOf("chrome", "browser", "ক্রোম", "ব্রাউজার"),
        "play store" to listOf("play store", "google play", "প্লে স্টোর"),
        "gmail" to listOf("gmail", "email", "জিমেইল", "ইমেইল"),
        "maps" to listOf("maps", "google maps", "ম্যাপ", "ম্যাপস")
    )

    open suspend fun launchAppByNameOrPackage(query: String): AppLaunchResult {
        val clean = query.trim().lowercase()
        if (clean.isEmpty()) return AppLaunchResult.NotFound(query)

        // Direct system intents for common core phone controls
        if (matchesAlias(clean, "settings")) {
            return startSystemIntent(Intent(Settings.ACTION_SETTINGS), "Settings", "com.android.settings")
        }
        if (matchesAlias(clean, "camera")) {
            val camIntent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
            val resolved = launchIfResolvable(camIntent, "Camera")
            if (resolved != null) return resolved
        }
        if (matchesAlias(clean, "phone")) {
            val dialIntent = Intent(Intent.ACTION_DIAL)
            val resolved = launchIfResolvable(dialIntent, "Phone")
            if (resolved != null) return resolved
        }

        val installed = discoveryEngine.discoverApps()
        val canonicalTarget = resolveAliasKey(clean) ?: clean

        val match = installed.firstOrNull { it.packageName.lowercase() == clean }
            ?: installed.firstOrNull { it.label.lowercase() == clean }
            ?: installed.firstOrNull { it.label.lowercase() == canonicalTarget }
            ?: installed.firstOrNull {
                it.label.lowercase().contains(canonicalTarget) ||
                    it.packageName.lowercase().contains(canonicalTarget)
            }
            ?: installed.firstOrNull {
                it.label.lowercase().contains(clean) ||
                    it.packageName.lowercase().contains(clean)
            }

        if (match == null) {
            return AppLaunchResult.NotFound(query)
        }

        return launchPackage(match.packageName, match.label)
    }

    open fun launchPackage(packageName: String, displayName: String = packageName): AppLaunchResult {
        val ctx = context ?: return AppLaunchResult.Failed("Context unavailable")
        val launchIntent = ctx.packageManager.getLaunchIntentForPackage(packageName)
            ?: return AppLaunchResult.Failed("No launch activity found for $displayName ($packageName).")
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            ctx.startActivity(launchIntent)
            AppLaunchResult.Launched(displayName, packageName)
        }.getOrElse {
            AppLaunchResult.Failed(it.localizedMessage ?: "Failed to launch $displayName.")
        }
    }

    private fun startSystemIntent(intent: Intent, label: String, pkg: String): AppLaunchResult {
        val ctx = context ?: return AppLaunchResult.Failed("Context unavailable")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            ctx.startActivity(intent)
            AppLaunchResult.Launched(label, pkg)
        }.getOrElse {
            AppLaunchResult.Failed(it.localizedMessage ?: "Unable to open $label.")
        }
    }

    private fun launchIfResolvable(intent: Intent, label: String): AppLaunchResult? {
        val ctx = context ?: return null
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val resolved = intent.resolveActivity(ctx.packageManager) ?: return null
        return runCatching {
            ctx.startActivity(intent)
            AppLaunchResult.Launched(label, resolved.packageName)
        }.getOrNull()
    }

    private fun matchesAlias(query: String, canonical: String): Boolean {
        val aliases = multilingualAliases[canonical].orEmpty()
        return aliases.any { query == it || query.contains(it) }
    }

    private fun resolveAliasKey(query: String): String? {
        return multilingualAliases.entries.firstOrNull { (_, aliases) ->
            aliases.any { query == it || query.contains(it) }
        }?.key
    }
}
