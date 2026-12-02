package com.example.screen

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AccessibleUiNode(
    val index: Int,
    val text: String,
    val contentDescription: String,
    val className: String,
    val viewId: String,
    val isClickable: Boolean,
    val isEditable: Boolean,
    val isPasswordRedacted: Boolean
)

data class AccessibilitySnapshot(
    val isServiceConnected: Boolean = false,
    val isSystemSettingEnabled: Boolean = false,
    val isControlPaused: Boolean = false,
    val activePackage: String = "",
    val isSensitiveOrSecureScreen: Boolean = false,
    val visibleNodes: List<AccessibleUiNode> = emptyList(),
    val lastActionStatus: String = "Idle"
)

object AccessibilityBridge {
    private val _snapshot = MutableStateFlow(AccessibilitySnapshot())
    val snapshot: StateFlow<AccessibilitySnapshot> = _snapshot.asStateFlow()

    @Volatile
    private var activeService: MayraAccessibilityService? = null

    private val redactionEngine = ScreenRedactionEngine()

    fun attachService(service: MayraAccessibilityService) {
        activeService = service
        _snapshot.value = _snapshot.value.copy(
            isServiceConnected = true,
            isSystemSettingEnabled = true,
            lastActionStatus = "Accessibility service connected"
        )
        refreshTree()
    }

    fun detachService() {
        activeService = null
        _snapshot.value = _snapshot.value.copy(
            isServiceConnected = false,
            visibleNodes = emptyList(),
            lastActionStatus = "Accessibility service disconnected"
        )
    }

    fun refreshSystemEnabledFlag(context: Context): Boolean {
        val expected = ComponentName(context, MayraAccessibilityService::class.java).flattenToString()
        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty()
        val enabled = enabledServices.split(':').any { it.equals(expected, ignoreCase = true) }
        _snapshot.value = _snapshot.value.copy(isSystemSettingEnabled = enabled)
        return enabled
    }

    fun setControlPaused(paused: Boolean) {
        _snapshot.value = _snapshot.value.copy(
            isControlPaused = paused,
            lastActionStatus = if (paused) "Touch control paused by user" else "Touch control active"
        )
    }

    fun refreshTree() {
        val service = activeService ?: return
        val root = service.rootInActiveWindow ?: return
        val pkg = root.packageName?.toString().orEmpty()
        val isSensitive = redactionEngine.isSensitivePackage(pkg)

        val collected = mutableListOf<AccessibleUiNode>()
        if (!isSensitive) {
            collectNodes(root, collected, maxNodes = 80)
        }
        _snapshot.value = _snapshot.value.copy(
            activePackage = pkg,
            isSensitiveOrSecureScreen = isSensitive,
            visibleNodes = collected
        )
    }

    fun clickElementMatching(query: String, userConfirmed: Boolean): Result<String> {
        val state = _snapshot.value
        if (state.isControlPaused) return Result.failure(IllegalStateException("Screen control is currently paused."))
        if (state.isSensitiveOrSecureScreen) return Result.failure(SecurityException("Blocked on protected/sensitive screen."))
        if (redactionEngine.isSensitiveActionText(query) && !userConfirmed) {
            return Result.failure(SecurityException("Sensitive UI action requires explicit user confirmation."))
        }
        val service = activeService ?: return Result.failure(IllegalStateException("Accessibility service is not enabled."))
        val root = service.rootInActiveWindow ?: return Result.failure(IllegalStateException("No active window available."))

        val clean = query.trim().lowercase()
        val target = findMatchingNode(root) { node ->
            if (node.isPassword) return@findMatchingNode false
            val txt = node.text?.toString()?.lowercase().orEmpty()
            val desc = node.contentDescription?.toString()?.lowercase().orEmpty()
            txt.contains(clean) || desc.contains(clean)
        } ?: return Result.failure(NoSuchElementException("No visible UI element matching \"$query\" found."))

        val clickableTarget = generateSequence(target) { it.parent }
            .firstOrNull { it.isClickable } ?: target

        val ok = clickableTarget.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val label = target.text?.toString() ?: target.contentDescription?.toString() ?: query
        val msg = if (ok) "Clicked \"$label\"" else "Click action declined by \"$label\""
        _snapshot.value = _snapshot.value.copy(lastActionStatus = msg)
        return if (ok) Result.success(msg) else Result.failure(IllegalStateException(msg))
    }

    fun scrollScreen(direction: String): Result<String> {
        val state = _snapshot.value
        if (state.isControlPaused) return Result.failure(IllegalStateException("Screen control is paused."))
        if (state.isSensitiveOrSecureScreen) return Result.failure(SecurityException("Scroll blocked on sensitive screen."))
        val service = activeService ?: return Result.failure(IllegalStateException("Accessibility service is not enabled."))
        val root = service.rootInActiveWindow ?: return Result.failure(IllegalStateException("No active window."))
        val scrollable = findMatchingNode(root) { it.isScrollable }
            ?: return Result.failure(NoSuchElementException("No scrollable container found on screen."))
        val action = when (direction.lowercase()) {
            "up", "back", "উপরে" -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            else -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        }
        val ok = scrollable.performAction(action)
        val msg = if (ok) "Scrolled $direction" else "Unable to scroll $direction"
        _snapshot.value = _snapshot.value.copy(lastActionStatus = msg)
        return if (ok) Result.success(msg) else Result.failure(IllegalStateException(msg))
    }

    fun inputText(text: String, userConfirmed: Boolean): Result<String> {
        val state = _snapshot.value
        if (state.isControlPaused) return Result.failure(IllegalStateException("Screen control is paused."))
        if (state.isSensitiveOrSecureScreen) return Result.failure(SecurityException("Text entry blocked on sensitive screen."))
        if (!userConfirmed) return Result.failure(SecurityException("Text input requires confirmation."))
        val service = activeService ?: return Result.failure(IllegalStateException("Accessibility service is not enabled."))
        val root = service.rootInActiveWindow ?: return Result.failure(IllegalStateException("No active window."))
        val editable = findMatchingNode(root) { it.isEditable && !it.isPassword }
            ?: return Result.failure(NoSuchElementException("No non-password editable field found."))
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val ok = editable.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        val msg = if (ok) "Entered text into selected field" else "Unable to enter text"
        _snapshot.value = _snapshot.value.copy(lastActionStatus = msg)
        return if (ok) Result.success(msg) else Result.failure(IllegalStateException(msg))
    }

    fun navigateBack(): Result<String> {
        val service = activeService ?: return Result.failure(IllegalStateException("Accessibility service is not enabled."))
        val ok = service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        return if (ok) Result.success("Navigated back") else Result.failure(IllegalStateException("Back navigation failed"))
    }

    fun navigateHome(): Result<String> {
        val service = activeService ?: return Result.failure(IllegalStateException("Accessibility service is not enabled."))
        val ok = service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
        return if (ok) Result.success("Navigated home") else Result.failure(IllegalStateException("Home navigation failed"))
    }

    private fun collectNodes(
        node: AccessibilityNodeInfo,
        out: MutableList<AccessibleUiNode>,
        maxNodes: Int
    ) {
        if (out.size >= maxNodes) return
        val isPassword = node.isPassword
        val rawText = if (isPassword) "[REDACTED_PASSWORD]" else node.text?.toString()?.trim().orEmpty()
        val rawDesc = if (isPassword) "" else node.contentDescription?.toString()?.trim().orEmpty()
        if (rawText.isNotEmpty() || rawDesc.isNotEmpty() || node.isClickable || node.isEditable) {
            val sanitizedText = redactionEngine.redact(rawText).sanitizedText
            val sanitizedDesc = redactionEngine.redact(rawDesc).sanitizedText
            if (sanitizedText.isNotEmpty() || sanitizedDesc.isNotEmpty()) {
                out.add(
                    AccessibleUiNode(
                        index = out.size + 1,
                        text = sanitizedText,
                        contentDescription = sanitizedDesc,
                        className = node.className?.toString()?.substringAfterLast('.').orEmpty(),
                        viewId = node.viewIdResourceName?.substringAfterLast('/').orEmpty(),
                        isClickable = node.isClickable,
                        isEditable = node.isEditable,
                        isPasswordRedacted = isPassword
                    )
                )
            }
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collectNodes(child, out, maxNodes)
        }
    }

    private fun findMatchingNode(
        node: AccessibilityNodeInfo,
        predicate: (AccessibilityNodeInfo) -> Boolean
    ): AccessibilityNodeInfo? {
        if (predicate(node)) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val match = findMatchingNode(child, predicate)
            if (match != null) return match
        }
        return null
    }
}

class MayraAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        AccessibilityBridge.attachService(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        AccessibilityBridge.refreshTree()
    }

    override fun onInterrupt() {
        AccessibilityBridge.setControlPaused(true)
    }

    override fun onDestroy() {
        AccessibilityBridge.detachService()
        super.onDestroy()
    }
}
