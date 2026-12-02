package com.example.device

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class InstalledAppInfo(
    val packageName: String,
    val label: String,
    val versionName: String,
    val isSystemApp: Boolean,
    val launchable: Boolean
)

enum class AppFilterMode { ALL, USER_ONLY, SYSTEM_ONLY }
enum class AppSortMode { NAME_ASC, NAME_DESC, PACKAGE_ASC }

open class ApplicationDiscoveryEngine(private val context: Context?) {

    open suspend fun discoverApps(
        query: String = "",
        filter: AppFilterMode = AppFilterMode.ALL,
        sort: AppSortMode = AppSortMode.NAME_ASC
    ): List<InstalledAppInfo> = withContext(Dispatchers.IO) {
        val pm = context?.packageManager ?: return@withContext emptyList()
        val launchIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolveList = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(launchIntent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(launchIntent, 0)
        }

        val seenPackages = HashSet<String>()
        val apps = resolveList.mapNotNull { info ->
            val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
            if (!seenPackages.add(pkg)) return@mapNotNull null
            val appInfo = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0L))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getApplicationInfo(pkg, 0)
                }
            }.getOrNull()
            val pkgInfo = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0L))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(pkg, 0)
                }
            }.getOrNull()

            val label = info.loadLabel(pm)?.toString()?.trim().takeUnless { it.isNullOrBlank() } ?: pkg
            val isSys = appInfo != null && ((appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0)
            InstalledAppInfo(
                packageName = pkg,
                label = label,
                versionName = pkgInfo?.versionName ?: "1.0",
                isSystemApp = isSys,
                launchable = true
            )
        }

        val filtered = apps.filter { app ->
            val matchesFilter = when (filter) {
                AppFilterMode.ALL -> true
                AppFilterMode.USER_ONLY -> !app.isSystemApp
                AppFilterMode.SYSTEM_ONLY -> app.isSystemApp
            }
            val q = query.trim().lowercase()
            val matchesQuery = q.isEmpty() ||
                app.label.lowercase().contains(q) ||
                app.packageName.lowercase().contains(q)
            matchesFilter && matchesQuery
        }

        when (sort) {
            AppSortMode.NAME_ASC -> filtered.sortedBy { it.label.lowercase() }
            AppSortMode.NAME_DESC -> filtered.sortedByDescending { it.label.lowercase() }
            AppSortMode.PACKAGE_ASC -> filtered.sortedBy { it.packageName.lowercase() }
        }
    }

    open suspend fun getAppDetails(packageNameOrQuery: String): InstalledAppInfo? {
        val apps = discoverApps()
        val norm = packageNameOrQuery.trim().lowercase()
        return apps.firstOrNull { it.packageName.lowercase() == norm }
            ?: apps.firstOrNull { it.label.lowercase() == norm }
            ?: apps.firstOrNull { it.label.lowercase().contains(norm) || it.packageName.lowercase().contains(norm) }
    }
}
