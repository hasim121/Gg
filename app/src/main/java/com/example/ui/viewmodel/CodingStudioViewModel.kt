package com.example.ui.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.MayraApplication
import com.example.coding.CodeLanguageFormat
import com.example.coding.CodeValidationIssue
import com.example.coding.ProjectTemplateGenerator
import com.example.coding.SyntaxHighlighter
import com.example.core.database.CodingFileEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class CodingStudioViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as MayraApplication).container

    val savedFiles: StateFlow<List<CodingFileEntity>> = container.codingWorkspaceRepository.allFiles
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _selectedFormat = MutableStateFlow(CodeLanguageFormat.KOTLIN)
    val selectedFormat: StateFlow<CodeLanguageFormat> = _selectedFormat.asStateFlow()

    private val _projectName = MutableStateFlow("MayraStudioApp")
    val projectName: StateFlow<String> = _projectName.asStateFlow()

    private val _fileName = MutableStateFlow("Main.kt")
    val fileName: StateFlow<String> = _fileName.asStateFlow()

    private val _activeFileId = MutableStateFlow<Long>(0L)

    private val _codeContent = MutableStateFlow(
        ProjectTemplateGenerator.generateStarterTemplate(CodeLanguageFormat.KOTLIN, "MayraStudioApp")
    )
    val codeContent: StateFlow<String> = _codeContent.asStateFlow()

    private val _validationIssues = MutableStateFlow<List<CodeValidationIssue>>(emptyList())
    val validationIssues: StateFlow<List<CodeValidationIssue>> = _validationIssues.asStateFlow()

    private val _aiOutput = MutableStateFlow<String?>(null)
    val aiOutput: StateFlow<String?> = _aiOutput.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>("Ready (13 formats supported)")
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val _isAiBusy = MutableStateFlow(false)
    val isAiBusy: StateFlow<Boolean> = _isAiBusy.asStateFlow()

    val canUndo: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val canRedo: MutableStateFlow<Boolean> = MutableStateFlow(false)

    fun highlightedPreview() = SyntaxHighlighter.highlight(_codeContent.value, _selectedFormat.value)

    fun updateCode(newText: String) {
        container.codeEditorOperations.recordChange(_codeContent.value, newText)
        _codeContent.value = newText
        syncUndoRedoFlags()
    }

    fun selectLanguageFormat(format: CodeLanguageFormat, loadTemplate: Boolean = true) {
        _selectedFormat.value = format
        _fileName.value = ProjectTemplateGenerator.defaultFileName(format)
        if (loadTemplate) {
            val template = ProjectTemplateGenerator.generateStarterTemplate(format, _projectName.value)
            container.codeEditorOperations.recordChange(_codeContent.value, template)
            _codeContent.value = template
            _activeFileId.value = 0L
        }
        syncUndoRedoFlags()
        validateCurrentCode()
    }

    fun updateProjectName(name: String) {
        _projectName.value = name.ifBlank { "MayraStudioApp" }
    }

    fun updateFileName(name: String) {
        _fileName.value = name.ifBlank { ProjectTemplateGenerator.defaultFileName(_selectedFormat.value) }
    }

    fun openSavedFile(file: CodingFileEntity) {
        val fmt = CodeLanguageFormat.entries.firstOrNull { it.id == file.languageId } ?: CodeLanguageFormat.KOTLIN
        _activeFileId.value = file.id
        _projectName.value = file.projectName
        _fileName.value = file.fileName
        _selectedFormat.value = fmt
        container.codeEditorOperations.clearHistory()
        _codeContent.value = file.content
        syncUndoRedoFlags()
        validateCurrentCode()
    }

    fun saveCurrentFile() {
        viewModelScope.launch {
            val id = container.codingWorkspaceRepository.saveFile(
                CodingFileEntity(
                    id = _activeFileId.value,
                    projectName = _projectName.value,
                    fileName = _fileName.value,
                    languageId = _selectedFormat.value.id,
                    content = _codeContent.value
                )
            )
            _activeFileId.value = id
            _statusBanner.value = "Saved ${_fileName.value} to workspace"
        }
    }

    fun undo() {
        container.codeEditorOperations.undo(_codeContent.value)?.let {
            _codeContent.value = it
            syncUndoRedoFlags()
        }
    }

    fun redo() {
        container.codeEditorOperations.redo(_codeContent.value)?.let {
            _codeContent.value = it
            syncUndoRedoFlags()
        }
    }

    fun findAndReplace(find: String, replace: String) {
        val updated = container.codeEditorOperations.replaceAll(_codeContent.value, find, replace)
        updateCode(updated)
        _statusBanner.value = "Replaced occurrences of '$find'"
    }

    fun validateCurrentCode() {
        _validationIssues.value = container.codeValidationEngine.validate(_codeContent.value, _selectedFormat.value)
    }

    fun generateWithAi(prompt: String) {
        if (prompt.isBlank()) return
        viewModelScope.launch {
            _isAiBusy.value = true
            val res = container.aiCodingEngine.generateCode(prompt, _selectedFormat.value, _codeContent.value)
            res.onSuccess { generated ->
                val cleaned = stripCodeFences(generated)
                updateCode(cleaned)
                validateCurrentCode()
                _statusBanner.value = "AI generated ${_selectedFormat.value.displayName} code"
            }.onFailure { err ->
                _aiOutput.value = err.localizedMessage ?: "AI generation failed"
            }
            _isAiBusy.value = false
        }
    }

    fun reviewAndDebugWithAi() {
        viewModelScope.launch {
            _isAiBusy.value = true
            val res = container.aiCodingEngine.reviewAndDebugCode(_codeContent.value, _selectedFormat.value)
            _aiOutput.value = res.getOrElse { it.localizedMessage ?: "Code review failed" }
            _isAiBusy.value = false
        }
    }

    fun exportProjectZipToUri(uri: Uri) {
        viewModelScope.launch {
            val projectFiles = savedFiles.value.filter { it.projectName == _projectName.value }
                .ifEmpty {
                    listOf(
                        CodingFileEntity(
                            projectName = _projectName.value,
                            fileName = _fileName.value,
                            languageId = _selectedFormat.value.id,
                            content = _codeContent.value
                        )
                    )
                }
            val res = container.safProjectBridge.exportProjectToUri(uri, projectFiles)
            _statusBanner.value = res.fold(
                onSuccess = { count -> "Exported $count file(s) as ZIP" },
                onFailure = { err -> "Export error: ${err.localizedMessage}" }
            )
        }
    }

    fun importProjectFromUri(uri: Uri) {
        viewModelScope.launch {
            val res = container.safProjectBridge.importProjectFromUri(uri)
            res.onSuccess { imported ->
                imported.forEach { file -> container.codingWorkspaceRepository.saveFile(file) }
                imported.firstOrNull()?.let(::openSavedFile)
                _statusBanner.value = "Imported ${imported.size} file(s)"
            }.onFailure { err ->
                _statusBanner.value = "Import error: ${err.localizedMessage}"
            }
        }
    }

    private fun syncUndoRedoFlags() {
        canUndo.value = container.codeEditorOperations.canUndo()
        canRedo.value = container.codeEditorOperations.canRedo()
    }

    private fun stripCodeFences(raw: String): String {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("```")) return trimmed
        val lines = trimmed.lines()
        val dropFirst = if (lines.firstOrNull()?.startsWith("```") == true) lines.drop(1) else lines
        val dropLast = if (dropFirst.lastOrNull()?.trim() == "```") dropFirst.dropLast(1) else dropFirst
        return dropLast.joinToString("\n")
    }
}
