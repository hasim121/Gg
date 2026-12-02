package com.example.privilege.root

import com.example.core.database.AuditLogRepository
import com.example.core.settings.PreferencesProvider
import com.example.core.settings.RootAccessMode
import com.example.device.DeviceController
import com.example.privilege.shizuku.RestrictedShizukuCommandExecutor
import com.example.privilege.shizuku.RestrictedShizukuCommandId
import com.example.privilege.shizuku.ShizukuBinderManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

enum class RootAuthorizationState(val label: String) {
    ROOT_NOT_AVAILABLE("ROOT NOT AVAILABLE"),
    ROOT_AVAILABLE_BUT_NOT_AUTHORIZED("ROOT AVAILABLE BUT NOT AUTHORIZED"),
    ROOT_AUTHORIZED_AND_WORKING("ROOT AUTHORIZED AND WORKING")
}

enum class RestrictedRootCommandId(
    val title: String,
    val requiredMode: RootAccessMode,
    val commandTokens: List<String>
) {
    CHECK_ID("Verify privilege identity (id)", RootAccessMode.READ_ONLY, listOf("id")),
    READ_KERNEL_VERSION("Read Linux kernel version", RootAccessMode.READ_ONLY, listOf("uname", "-a")),
    READ_CPU_GOV("Read CPU governor", RootAccessMode.READ_ONLY, listOf("cat", "/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor")),
    TRIM_APP_CACHE("Safe package cache trim (pm trim-caches)", RootAccessMode.CONTROLLED, listOf("pm", "trim-caches", "64M")),
    REFRESH_MEDIA_SCAN("Inspect thermal & battery health", RootAccessMode.ADVANCED, listOf("dumpsys", "battery"))
}

data class RootStatus(
    val authorizationState: RootAuthorizationState = RootAuthorizationState.ROOT_NOT_AVAILABLE,
    val suBinaryPresent: Boolean = false,
    val suBinaryPath: String? = null,
    val rootGranted: Boolean = false,
    val uid: Int? = null,
    val sessionActive: Boolean = false,
    val sessionStartedAtMs: Long? = null,
    val lastVerifiedAtMs: Long? = null,
    val suVersion: String? = null,
    val currentMode: RootAccessMode = RootAccessMode.READ_ONLY,
    val lastDiagnostic: String = "Root probe not run"
)

data class SuIdentityCheckResult(
    val suExecutableFound: Boolean,
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val timedOut: Boolean = false,
    val uidZeroVerified: Boolean = false,
    val suVersion: String? = null,
    val failureReason: String? = null
)

interface SuProcessAdapter {
    suspend fun verifyRootIdentity(suPathHint: String? = null, timeoutSeconds: Long = 20L): SuIdentityCheckResult
    suspend fun executeAllowlisted(
        commandId: RestrictedRootCommandId,
        suPathHint: String? = null,
        timeoutSeconds: Long = 20L
    ): Result<String>
}

class AndroidSuProcessAdapter : SuProcessAdapter {
    override suspend fun verifyRootIdentity(
        suPathHint: String?,
        timeoutSeconds: Long
    ): SuIdentityCheckResult = withContext(Dispatchers.IO) {
        val executable = suPathHint?.takeIf { File(it).exists() } ?: "su"
        val result = runProcessWithTimeout(
            command = listOf(executable, "-c", "id"),
            timeoutSeconds = timeoutSeconds
        )
        if (!result.processStarted) {
            return@withContext SuIdentityCheckResult(
                suExecutableFound = false,
                exitCode = -1,
                stdout = "",
                stderr = result.stderr,
                failureReason = result.stderr.ifBlank { "No su binary available on PATH." }
            )
        }
        if (result.timedOut) {
            return@withContext SuIdentityCheckResult(
                suExecutableFound = true,
                exitCode = -1,
                stdout = result.stdout,
                stderr = result.stderr,
                timedOut = true,
                failureReason = "Timed out (${timeoutSeconds}s) waiting for Magisk/Superuser authorization prompt."
            )
        }
        val uidMatch = Regex("""\buid=0\b""").containsMatchIn(result.stdout)
        if (result.exitCode == 0 && uidMatch) {
            val ver = runProcessWithTimeout(listOf(executable, "-v"), timeoutSeconds = 3L)
                .stdout.trim().takeIf { it.isNotBlank() }
            SuIdentityCheckResult(
                suExecutableFound = true,
                exitCode = 0,
                stdout = result.stdout.trim(),
                stderr = result.stderr.trim(),
                uidZeroVerified = true,
                suVersion = ver
            )
        } else {
            val reason = when {
                result.stderr.contains("permission denied", ignoreCase = true) ||
                    result.stdout.contains("permission denied", ignoreCase = true) ||
                    result.exitCode == 1 || result.exitCode == 13 ->
                    "Root manager (Magisk/SuperSU) denied or has not yet granted root permission (exit=${result.exitCode})."
                result.exitCode == 0 && !uidMatch ->
                    "su exited 0 but did not elevate to uid=0 (${result.stdout.take(120)})."
                else ->
                    "su failed (exit=${result.exitCode}): ${(result.stderr.ifBlank { result.stdout }).take(180)}"
            }
            SuIdentityCheckResult(
                suExecutableFound = true,
                exitCode = result.exitCode,
                stdout = result.stdout.trim(),
                stderr = result.stderr.trim(),
                uidZeroVerified = false,
                failureReason = reason
            )
        }
    }

    override suspend fun executeAllowlisted(
        commandId: RestrictedRootCommandId,
        suPathHint: String?,
        timeoutSeconds: Long
    ): Result<String> = withContext(Dispatchers.IO) {
        val executable = suPathHint?.takeIf { File(it).exists() } ?: "su"
        val res = runProcessWithTimeout(
            command = listOf(executable, "-c", commandId.commandTokens.joinToString(" ")),
            timeoutSeconds = timeoutSeconds
        )
        when {
            !res.processStarted -> Result.failure(IllegalStateException(res.stderr.ifBlank { "Unable to spawn su binary." }))
            res.timedOut -> Result.failure(IllegalStateException("Root command '${commandId.name}' timed out after ${timeoutSeconds}s."))
            res.exitCode == 0 -> Result.success(res.stdout.trim().ifEmpty { "Executed ${commandId.name} (exit 0)" })
            else -> {
                val detail = (res.stderr.ifBlank { res.stdout }).trim().take(200)
                Result.failure(IllegalStateException("su exited with code ${res.exitCode}: $detail"))
            }
        }
    }

    private data class ProcessRunOutcome(
        val processStarted: Boolean,
        val timedOut: Boolean,
        val exitCode: Int,
        val stdout: String,
        val stderr: String
    )

    private fun runProcessWithTimeout(command: List<String>, timeoutSeconds: Long): ProcessRunOutcome {
        val process = try {
            ProcessBuilder(command).start()
        } catch (e: IOException) {
            return ProcessRunOutcome(
                processStarted = false,
                timedOut = false,
                exitCode = -1,
                stdout = "",
                stderr = e.localizedMessage ?: "Cannot run ${command.firstOrNull()}"
            )
        } catch (e: SecurityException) {
            return ProcessRunOutcome(
                processStarted = false,
                timedOut = false,
                exitCode = -1,
                stdout = "",
                stderr = e.localizedMessage ?: "SecurityException executing ${command.firstOrNull()}"
            )
        }

        return try {
            val outBuilder = StringBuilder()
            val errBuilder = StringBuilder()
            val outThread = Thread {
                runCatching { process.inputStream.bufferedReader().use { outBuilder.append(it.readText()) } }
            }.apply { start() }
            val errThread = Thread {
                runCatching { process.errorStream.bufferedReader().use { errBuilder.append(it.readText()) } }
            }.apply { start() }

            val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                outThread.join(300)
                errThread.join(300)
                ProcessRunOutcome(
                    processStarted = true,
                    timedOut = true,
                    exitCode = -1,
                    stdout = outBuilder.toString(),
                    stderr = errBuilder.toString()
                )
            } else {
                outThread.join(1000)
                errThread.join(1000)
                ProcessRunOutcome(
                    processStarted = true,
                    timedOut = false,
                    exitCode = process.exitValue(),
                    stdout = outBuilder.toString(),
                    stderr = errBuilder.toString()
                )
            }
        } finally {
            runCatching { process.destroy() }
        }
    }
}

class RootSessionManager(
    private val customCandidatePaths: List<String>? = null
) {
    private val _status = MutableStateFlow(RootStatus())
    val status: StateFlow<RootStatus> = _status.asStateFlow()

    private val defaultCandidatePaths = listOf(
        "/debug_ramdisk/su",
        "/sbin/su",
        "/system/bin/su",
        "/system/xbin/su",
        "/su/bin/su",
        "/data/local/xbin/su",
        "/data/local/bin/su",
        "/vendor/bin/su",
        "/product/bin/su",
        "/apex/com.android.runtime/bin/su"
    )

    fun findSuBinary(): String? {
        val candidates = (customCandidatePaths ?: defaultCandidatePaths).toMutableList()
        if (customCandidatePaths == null) {
            System.getenv("PATH")?.split(File.pathSeparator)?.forEach { dir ->
                if (dir.isNotBlank()) candidates.add("$dir${File.separator}su")
            }
        }
        return candidates.distinct().firstOrNull { path ->
            runCatching {
                val f = File(path)
                f.exists() && !f.isDirectory
            }.getOrDefault(false)
        }
    }

    /**
     * Non-intrusive probe that detects su binary presence without forcing a prompt,
     * preserving an active verified session if already granted.
     */
    suspend fun probeRootSafely(mode: RootAccessMode): RootStatus = withContext(Dispatchers.IO) {
        val foundPath = findSuBinary()
        val prev = _status.value
        val updated = when {
            foundPath == null && !prev.sessionActive -> RootStatus(
                authorizationState = RootAuthorizationState.ROOT_NOT_AVAILABLE,
                suBinaryPresent = false,
                suBinaryPath = null,
                rootGranted = false,
                uid = null,
                sessionActive = false,
                currentMode = mode,
                lastDiagnostic = "No su binary detected on device."
            )
            prev.sessionActive && prev.rootGranted -> prev.copy(
                suBinaryPresent = true,
                suBinaryPath = foundPath ?: prev.suBinaryPath,
                currentMode = mode
            )
            else -> RootStatus(
                authorizationState = RootAuthorizationState.ROOT_AVAILABLE_BUT_NOT_AUTHORIZED,
                suBinaryPresent = true,
                suBinaryPath = foundPath,
                rootGranted = false,
                uid = null,
                sessionActive = false,
                currentMode = mode,
                lastDiagnostic = "su binary found at $foundPath. Tap 'Request Root Authorization' to trigger Magisk/Superuser prompt."
            )
        }
        _status.value = updated
        updated
    }

    /**
     * Actively invokes `su -c id` so the installed root manager (Magisk/KernelSU/SuperSU)
     * displays its authorization prompt, waits for approval, and verifies UID 0.
     */
    suspend fun requestAndVerifyRootAuthorization(
        suAdapter: SuProcessAdapter,
        mode: RootAccessMode
    ): RootStatus {
        val foundPath = withContext(Dispatchers.IO) { findSuBinary() }
        val idCheck = suAdapter.verifyRootIdentity(suPathHint = foundPath, timeoutSeconds = 20L)
        val now = System.currentTimeMillis()

        val newStatus = when {
            !idCheck.suExecutableFound && foundPath == null -> RootStatus(
                authorizationState = RootAuthorizationState.ROOT_NOT_AVAILABLE,
                suBinaryPresent = false,
                suBinaryPath = null,
                rootGranted = false,
                uid = null,
                sessionActive = false,
                sessionStartedAtMs = null,
                lastVerifiedAtMs = now,
                currentMode = mode,
                lastDiagnostic = idCheck.failureReason ?: "Device is not rooted (su executable not found)."
            )
            idCheck.uidZeroVerified -> RootStatus(
                authorizationState = RootAuthorizationState.ROOT_AUTHORIZED_AND_WORKING,
                suBinaryPresent = true,
                suBinaryPath = foundPath ?: "PATH:su",
                rootGranted = true,
                uid = 0,
                sessionActive = true,
                sessionStartedAtMs = _status.value.sessionStartedAtMs ?: now,
                lastVerifiedAtMs = now,
                suVersion = idCheck.suVersion,
                currentMode = mode,
                lastDiagnostic = "Root authorized and verified (uid=0). ${idCheck.suVersion ?: "su active"}."
            )
            else -> RootStatus(
                authorizationState = RootAuthorizationState.ROOT_AVAILABLE_BUT_NOT_AUTHORIZED,
                suBinaryPresent = true,
                suBinaryPath = foundPath ?: "PATH:su",
                rootGranted = false,
                uid = null,
                sessionActive = false,
                sessionStartedAtMs = null,
                lastVerifiedAtMs = now,
                currentMode = mode,
                lastDiagnostic = idCheck.failureReason
                    ?: "su exists (${foundPath ?: "PATH"}) but root permission was denied or revoked."
            )
        }
        _status.value = newStatus
        return newStatus
    }

    fun markSessionRevoked(mode: RootAccessMode, reason: String) {
        val prev = _status.value
        val hasSu = prev.suBinaryPresent || findSuBinary() != null
        _status.value = prev.copy(
            authorizationState = if (hasSu) {
                RootAuthorizationState.ROOT_AVAILABLE_BUT_NOT_AUTHORIZED
            } else {
                RootAuthorizationState.ROOT_NOT_AVAILABLE
            },
            suBinaryPresent = hasSu,
            rootGranted = false,
            uid = null,
            sessionActive = false,
            lastVerifiedAtMs = System.currentTimeMillis(),
            currentMode = mode,
            lastDiagnostic = reason
        )
    }

    fun updateGranted(granted: Boolean, mode: RootAccessMode, note: String) {
        val now = System.currentTimeMillis()
        val prev = _status.value
        val authState = when {
            granted -> RootAuthorizationState.ROOT_AUTHORIZED_AND_WORKING
            prev.suBinaryPresent || findSuBinary() != null -> RootAuthorizationState.ROOT_AVAILABLE_BUT_NOT_AUTHORIZED
            else -> RootAuthorizationState.ROOT_NOT_AVAILABLE
        }
        _status.value = prev.copy(
            authorizationState = authState,
            rootGranted = granted,
            uid = if (granted) 0 else null,
            sessionActive = granted,
            sessionStartedAtMs = if (granted) (prev.sessionStartedAtMs ?: now) else null,
            lastVerifiedAtMs = now,
            currentMode = mode,
            lastDiagnostic = note
        )
    }
}

class RootExecutionEngine(
    private val sessionManager: RootSessionManager,
    private val suAdapter: SuProcessAdapter,
    private val preferencesStore: PreferencesProvider,
    private val auditLogRepository: AuditLogRepository
) {
    suspend fun requestRootAccess(userInitiated: Boolean = true): RootStatus {
        val mode = preferencesStore.current().rootAccessMode
        if (!userInitiated) {
            return sessionManager.probeRootSafely(mode)
        }
        val status = sessionManager.requestAndVerifyRootAuthorization(suAdapter, mode)
        auditLogRepository.log(
            category = "ROOT_SU",
            action = "REQUEST_AUTH",
            detail = "${status.authorizationState.label}: ${status.lastDiagnostic}",
            outcome = if (status.rootGranted) "SUCCESS" else "DENIED"
        )
        return status
    }

    /**
     * Strictly executes ONLY RestrictedRootCommandId allowlisted commands.
     * Arbitrary AI-generated shell strings are never accepted or executed.
     */
    suspend fun executeRestrictedCommand(
        commandId: RestrictedRootCommandId,
        userConfirmed: Boolean
    ): Result<String> {
        val settings = preferencesStore.current()
        val mode = settings.rootAccessMode

        if (settings.requirePrivilegedConfirmation && !userConfirmed) {
            auditLogRepository.log("ROOT_SU", commandId.name, "User confirmation required", "DENIED")
            return Result.failure(SecurityException("Explicit user confirmation is required before running ${commandId.title}."))
        }

        if (!isModePermitted(mode, commandId.requiredMode)) {
            val msg = "Blocked: ${commandId.title} requires ${commandId.requiredMode.label}, current mode is ${mode.label}."
            auditLogRepository.log("ROOT_SU", commandId.name, msg, "DENIED")
            return Result.failure(SecurityException(msg))
        }

        val currentStatus = if (sessionManager.status.value.sessionActive) {
            sessionManager.status.value
        } else {
            sessionManager.requestAndVerifyRootAuthorization(suAdapter, mode)
        }

        if (currentStatus.authorizationState == RootAuthorizationState.ROOT_NOT_AVAILABLE) {
            auditLogRepository.log("ROOT_SU", commandId.name, "No su binary present", "ERROR")
            return Result.failure(IllegalStateException("ROOT NOT AVAILABLE: su binary not found on this device."))
        }

        if (currentStatus.authorizationState != RootAuthorizationState.ROOT_AUTHORIZED_AND_WORKING) {
            auditLogRepository.log("ROOT_SU", commandId.name, currentStatus.lastDiagnostic, "DENIED")
            return Result.failure(SecurityException("ROOT AVAILABLE BUT NOT AUTHORIZED: ${currentStatus.lastDiagnostic}"))
        }

        val result = suAdapter.executeAllowlisted(commandId, suPathHint = currentStatus.suBinaryPath)
        result.onSuccess { out ->
            sessionManager.updateGranted(true, mode, "Verified root execution (${commandId.name})")
            auditLogRepository.log("ROOT_SU", commandId.name, out.take(300), "SUCCESS")
        }.onFailure { err ->
            val msg = err.message ?: "Root execution failed"
            if (msg.contains("denied", ignoreCase = true) || msg.contains("exit", ignoreCase = true)) {
                sessionManager.markSessionRevoked(mode, "Root authorization revoked or expired: $msg")
            } else {
                sessionManager.updateGranted(false, mode, msg)
            }
            auditLogRepository.log("ROOT_SU", commandId.name, msg, "ERROR")
        }
        return result
    }

    private fun isModePermitted(current: RootAccessMode, required: RootAccessMode): Boolean {
        return current.ordinal >= required.ordinal
    }
}

enum class ExecutionTier { ROOT, SHIZUKU, STANDARD }

data class TieredExecutionResult(
    val tierUsed: ExecutionTier,
    val output: String
)

/**
 * MAYRA ROOT MASTER capability provider implementing safe Root -> Shizuku -> Standard fallback.
 */
open class RootCapabilityProvider(
    private val rootEngine: RootExecutionEngine,
    private val rootSessionManager: RootSessionManager,
    private val shizukuExecutor: RestrictedShizukuCommandExecutor,
    private val shizukuBinderManager: ShizukuBinderManager,
    private val deviceController: DeviceController,
    private val auditLogRepository: AuditLogRepository
) {
    open suspend fun queryBatteryDiagnosticsWithFallback(userConfirmedRoot: Boolean = false): TieredExecutionResult {
        if (userConfirmedRoot && rootSessionManager.status.value.sessionActive) {
            val rootAttempt = rootEngine.executeRestrictedCommand(
                RestrictedRootCommandId.REFRESH_MEDIA_SCAN,
                userConfirmed = true
            )
            if (rootAttempt.isSuccess) {
                return TieredExecutionResult(ExecutionTier.ROOT, rootAttempt.getOrThrow())
            }
        }

        val shizukuStatus = shizukuBinderManager.refreshStatus()
        if (shizukuStatus.binderAlive && shizukuStatus.permissionGranted) {
            val shizukuAttempt = shizukuExecutor.executeRestricted(RestrictedShizukuCommandId.GET_BATTERY_SUMMARY)
            if (shizukuAttempt.isSuccess) {
                return TieredExecutionResult(ExecutionTier.SHIZUKU, shizukuAttempt.getOrThrow())
            }
        }

        val telemetry = deviceController.getDeviceTelemetry()
        val standardSummary = "Battery ${telemetry.batteryPercent}% (Charging=${telemetry.isCharging}, PowerSave=${telemetry.isPowerSaveMode})"
        auditLogRepository.log("TOOL", "FALLBACK_STANDARD_BATTERY", standardSummary, "SUCCESS")
        return TieredExecutionResult(ExecutionTier.STANDARD, standardSummary)
    }
}
