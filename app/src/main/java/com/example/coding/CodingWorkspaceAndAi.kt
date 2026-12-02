package com.example.coding

import android.content.Context
import android.net.Uri
import com.example.brain.GeminiApiService
import com.example.brain.GeminiChatTurn
import com.example.core.database.CodingFileEntity
import com.example.core.security.SecureApiKeyStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class WorkspaceStorageAndZipEngine {
    fun createZipBytes(files: List<CodingFileEntity>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            files.forEach { file ->
                val entryName = "${file.projectName}/${file.fileName}"
                zos.putNextEntry(ZipEntry(entryName))
                zos.write(file.content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    fun readZipEntries(zipBytes: ByteArray): List<CodingFileEntity> {
        val imported = mutableListOf<CodingFileEntity>()
        ZipInputStream(zipBytes.inputStream()).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val pathParts = entry.name.split('/').filter { it.isNotBlank() }
                    val fileName = pathParts.lastOrNull() ?: "imported.txt"
                    val projectName = if (pathParts.size > 1) pathParts.first() else "ImportedProject"
                    val ext = fileName.substringAfterLast('.', "").lowercase()
                    val format = CodeLanguageFormat.entries.firstOrNull { it.extension == ext }
                        ?: CodeLanguageFormat.KOTLIN
                    val content = zis.readBytes().toString(Charsets.UTF_8)
                    imported.add(
                        CodingFileEntity(
                            projectName = projectName,
                            fileName = fileName,
                            languageId = format.id,
                            content = content
                        )
                    )
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return imported
    }
}

class AndroidSafProjectBridge(
    private val context: Context,
    private val zipEngine: WorkspaceStorageAndZipEngine
) {
    suspend fun exportProjectToUri(uri: Uri, files: List<CodingFileEntity>): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = zipEngine.createZipBytes(files)
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(bytes)
            } ?: throw IllegalStateException("Unable to open destination file.")
            files.size
        }
    }

    suspend fun importProjectFromUri(uri: Uri): Result<List<CodingFileEntity>> = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IllegalStateException("Unable to read selected file.")
            if (uri.toString().endsWith(".zip", ignoreCase = true) || isZipHeader(bytes)) {
                zipEngine.readZipEntries(bytes)
            } else {
                val text = bytes.toString(Charsets.UTF_8)
                listOf(
                    CodingFileEntity(
                        projectName = "ImportedFile",
                        fileName = "imported_snippet.kt",
                        languageId = CodeLanguageFormat.KOTLIN.id,
                        content = text
                    )
                )
            }
        }
    }

    private fun isZipHeader(bytes: ByteArray): Boolean {
        return bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()
    }
}

class AiCodingEngine(
    private val apiService: GeminiApiService,
    private val keyStore: SecureApiKeyStore
) {
    suspend fun generateCode(prompt: String, format: CodeLanguageFormat, existingCode: String): Result<String> {
        val key = keyStore.getActiveApiKey()
            ?: return Result.failure(IllegalStateException("Configure Gemini API key in Settings first."))
        val model = keyStore.getSelectedModel()
        val sys = "You are MAYRA AI Coding Studio. Output clean, production-grade ${format.displayName} code without unnecessary markdown fences unless requested."
        val userTurn = buildString {
            appendLine("Language: ${format.displayName}")
            appendLine("Task: $prompt")
            if (existingCode.isNotBlank()) {
                appendLine("Current file content:")
                appendLine(existingCode.take(4000))
            }
        }
        return apiService.generateContent(key, model, listOf(GeminiChatTurn("user", userTurn)), sys)
    }

    suspend fun reviewAndDebugCode(code: String, format: CodeLanguageFormat): Result<String> {
        val key = keyStore.getActiveApiKey()
            ?: return Result.failure(IllegalStateException("Configure Gemini API key in Settings first."))
        val model = keyStore.getSelectedModel()
        val sys = "You are a senior code reviewer and debugger. Identify bugs, edge cases, security risks, and concrete fixes concisely."
        val userTurn = "Review and debug this ${format.displayName} code:\n\n${code.take(6000)}"
        return apiService.generateContent(key, model, listOf(GeminiChatTurn("user", userTurn)), sys)
    }
}
