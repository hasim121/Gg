package com.example.screen

import com.example.core.database.AuditLogRepository
import com.example.core.settings.MayraPreferencesStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ScreenIntelligenceReport(
    val sanitizedOcrText: String = "",
    val ocrLines: List<OcrLineInfo> = emptyList(),
    val visibleElements: List<AccessibleUiNode> = emptyList(),
    val redactedCount: Int = 0,
    val activePackage: String = "",
    val sourceSummary: String = "No screen analyzed yet",
    val timestamp: Long = 0L
)

class ScreenVisualIntelligenceCoordinator(
    private val captureController: ScreenCaptureController,
    private val ocrEngine: ScreenOcrEngine,
    private val redactionEngine: ScreenRedactionEngine,
    private val preferencesStore: MayraPreferencesStore,
    private val auditLogRepository: AuditLogRepository
) {
    private val _latestReport = MutableStateFlow(ScreenIntelligenceReport())
    val latestReport: StateFlow<ScreenIntelligenceReport> = _latestReport.asStateFlow()

    suspend fun analyzeCurrentScreen(): ScreenIntelligenceReport {
        val settings = preferencesStore.current()
        AccessibilityBridge.refreshTree()
        val accessSnap = AccessibilityBridge.snapshot.value

        if (accessSnap.isSensitiveOrSecureScreen) {
            auditLogRepository.log("SCREEN", "ANALYZE_BLOCKED", "Sensitive package ${accessSnap.activePackage}", "DENIED")
            val blocked = ScreenIntelligenceReport(
                activePackage = accessSnap.activePackage,
                sourceSummary = "Blocked: Sensitive or password-protected interface detected.",
                timestamp = System.currentTimeMillis()
            )
            _latestReport.value = blocked
            return blocked
        }

        val captureState = captureController.state.value
        if (captureState.isSharingActive) {
            captureController.requestSingleFrameCapture()
        }

        val bitmap = captureController.state.value.lastCapturedBitmap
        var ocrText = ""
        var ocrLines = emptyList<OcrLineInfo>()
        var redactedCount = 0

        if (bitmap != null) {
            val ocr = ocrEngine.recognizeBitmap(bitmap)
            val redacted = redactionEngine.redact(ocr.fullText, enabled = settings.screenRedactionEnabled)
            ocrText = redacted.sanitizedText
            redactedCount = redacted.redactedItemsCount
            ocrLines = ocr.lines.map { line ->
                line.copy(text = redactionEngine.redact(line.text, enabled = settings.screenRedactionEnabled).sanitizedText)
            }
        }

        val sourceLabel = buildString {
            if (bitmap != null) append("ML Kit OCR (${ocrLines.size} lines)")
            if (accessSnap.isServiceConnected) {
                if (isNotEmpty()) append(" + ")
                append("Accessibility UI (${accessSnap.visibleNodes.size} nodes)")
            }
            if (isEmpty()) append("Enable Screen Capture or Accessibility to read screen")
        }

        val report = ScreenIntelligenceReport(
            sanitizedOcrText = ocrText,
            ocrLines = ocrLines,
            visibleElements = accessSnap.visibleNodes,
            redactedCount = redactedCount,
            activePackage = accessSnap.activePackage,
            sourceSummary = sourceLabel,
            timestamp = System.currentTimeMillis()
        )
        _latestReport.value = report
        auditLogRepository.log("SCREEN", "ANALYZE_SCREEN", sourceLabel, "SUCCESS")
        return report
    }
}

open class ScreenUnderstandingTool(
    private val coordinator: ScreenVisualIntelligenceCoordinator
) {
    open suspend fun readScreenForAssistant(): String {
        val report = coordinator.analyzeCurrentScreen()
        return buildString {
            appendLine("Screen Summary (${report.sourceSummary}):")
            if (report.activePackage.isNotBlank()) {
                appendLine("Active App: ${report.activePackage}")
            }
            if (report.ocrLines.isNotEmpty()) {
                appendLine("OCR Lines:")
                report.ocrLines.take(40).forEach { line ->
                    appendLine("${line.lineNumber}. ${line.text}")
                }
            } else if (report.sanitizedOcrText.isNotBlank()) {
                appendLine(report.sanitizedOcrText)
            }
            if (report.visibleElements.isNotEmpty()) {
                appendLine("Visible Interactive UI Elements:")
                report.visibleElements.take(35).forEach { node ->
                    val label = node.text.ifBlank { node.contentDescription }
                    val flags = buildList {
                        if (node.isClickable) add("clickable")
                        if (node.isEditable) add("editable")
                    }.joinToString(",")
                    appendLine("- #${node.index} [$flags] $label")
                }
            }
            if (report.redactedCount > 0) {
                appendLine("Note: ${report.redactedCount} sensitive item(s) (OTP/password/card) were automatically redacted.")
            }
        }.trim()
    }
}
