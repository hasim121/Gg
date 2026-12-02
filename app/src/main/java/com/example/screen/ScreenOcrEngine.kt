package com.example.screen

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

data class OcrLineInfo(
    val lineNumber: Int,
    val text: String
)

data class OcrScreenResult(
    val fullText: String,
    val lines: List<OcrLineInfo>,
    val blockCount: Int,
    val error: String? = null
)

class ScreenOcrEngine {
    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    suspend fun recognizeBitmap(bitmap: Bitmap): OcrScreenResult {
        val image = InputImage.fromBitmap(bitmap, 0)
        return suspendCancellableCoroutine { cont ->
            recognizer.process(image)
                .addOnSuccessListener { visionText ->
                    val lines = mutableListOf<OcrLineInfo>()
                    var lineCounter = 1
                    visionText.textBlocks.forEach { block ->
                        block.lines.forEach { line ->
                            val clean = line.text.trim()
                            if (clean.isNotEmpty()) {
                                lines.add(OcrLineInfo(lineCounter++, clean))
                            }
                        }
                    }
                    if (cont.isActive) {
                        cont.resume(
                            OcrScreenResult(
                                fullText = visionText.text.trim(),
                                lines = lines,
                                blockCount = visionText.textBlocks.size
                            )
                        )
                    }
                }
                .addOnFailureListener { err ->
                    if (cont.isActive) {
                        cont.resume(
                            OcrScreenResult(
                                fullText = "",
                                lines = emptyList(),
                                blockCount = 0,
                                error = err.localizedMessage ?: "ML Kit OCR failed"
                            )
                        )
                    }
                }
        }
    }

    fun closeSafely() {
        runCatching { recognizer.close() }
    }
}
