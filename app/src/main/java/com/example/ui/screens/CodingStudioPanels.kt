package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.FindReplace
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Redo
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.coding.CodeLanguageFormat
import com.example.coding.CodeValidationIssue
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun CodingToolbarPanel(
    selectedFormat: CodeLanguageFormat,
    canUndo: Boolean,
    canRedo: Boolean,
    onSelectFormat: (CodeLanguageFormat) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onSave: () -> Unit,
    onValidate: () -> Unit,
    onExportZip: () -> Unit,
    onImportFile: () -> Unit,
    onFindReplace: (String, String) -> Unit
) {
    var showFindDialog by remember { mutableStateOf(false) }
    var findText by remember { mutableStateOf("") }
    var replaceText by remember { mutableStateOf("") }

    if (showFindDialog) {
        AlertDialog(
            onDismissRequest = { showFindDialog = false },
            title = { Text("Find & Replace") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = findText, onValueChange = { findText = it }, label = { Text("Find") })
                    OutlinedTextField(value = replaceText, onValueChange = { replaceText = it }, label = { Text("Replace with") })
                }
            },
            confirmButton = {
                Button(onClick = {
                    onFindReplace(findText, replaceText)
                    showFindDialog = false
                }) { Text("Replace All") }
            },
            dismissButton = { TextButton(onClick = { showFindDialog = false }) { Text("Cancel") } }
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            CodeLanguageFormat.entries.forEach { fmt ->
                FilterChip(
                    selected = fmt == selectedFormat,
                    onClick = { onSelectFormat(fmt) },
                    label = { Text(fmt.displayName) }
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            IconButton(onClick = onUndo, enabled = canUndo, modifier = Modifier.testTag("studio_undo_button")) {
                Icon(Icons.Default.Undo, contentDescription = "Undo")
            }
            IconButton(onClick = onRedo, enabled = canRedo, modifier = Modifier.testTag("studio_redo_button")) {
                Icon(Icons.Default.Redo, contentDescription = "Redo")
            }
            IconButton(onClick = onSave, modifier = Modifier.testTag("studio_save_button")) {
                Icon(Icons.Default.Save, contentDescription = "Save file")
            }
            IconButton(onClick = { showFindDialog = true }) {
                Icon(Icons.Default.FindReplace, contentDescription = "Find and replace")
            }
            AssistChip(
                onClick = onValidate,
                label = { Text("Validate") },
                leadingIcon = { Icon(Icons.Default.CheckCircle, null, Modifier.size(16.dp)) },
                modifier = Modifier.testTag("studio_validate_button")
            )
            AssistChip(
                onClick = onExportZip,
                label = { Text("Export ZIP") },
                leadingIcon = { Icon(Icons.Default.FolderZip, null, Modifier.size(16.dp)) },
                modifier = Modifier.testTag("studio_export_zip_button")
            )
            AssistChip(
                onClick = onImportFile,
                label = { Text("Import") },
                leadingIcon = { Icon(Icons.Default.UploadFile, null, Modifier.size(16.dp)) },
                modifier = Modifier.testTag("studio_import_button")
            )
        }
    }
}

@Composable
fun CodingAiAssistantPanel(
    isBusy: Boolean,
    aiOutput: String?,
    issues: List<CodeValidationIssue>,
    onGenerateCode: (String) -> Unit,
    onReviewDebug: () -> Unit
) {
    var aiPrompt by remember { mutableStateOf("") }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("AI Code Generator & Debugger", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = aiPrompt,
                onValueChange = { aiPrompt = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("studio_ai_prompt_input"),
                placeholder = { Text("Describe function, UI, or bug to generate/fix...") },
                singleLine = true
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = {
                        onGenerateCode(aiPrompt)
                        aiPrompt = ""
                    },
                    enabled = !isBusy && aiPrompt.isNotBlank(),
                    modifier = Modifier.testTag("studio_ai_generate_button")
                ) {
                    Icon(Icons.Default.AutoAwesome, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Generate")
                }
                OutlinedButton(
                    onClick = onReviewDebug,
                    enabled = !isBusy,
                    modifier = Modifier.testTag("studio_ai_debug_button")
                ) {
                    Icon(Icons.Default.BugReport, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Review & Debug")
                }
                if (isBusy) CircularProgressIndicator(modifier = Modifier.size(22.dp))
            }

            if (issues.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.small)
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    issues.forEach { issue ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = if (issue.severity == "ERROR") Icons.Default.Error else Icons.Default.CheckCircle,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = if (issue.severity == "ERROR") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "L${issue.line} [${issue.severity}]: ${issue.message}",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
            }

            if (!aiOutput.isNullOrBlank()) {
                Text(
                    text = aiOutput,
                    style = TextStyle(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                )
            }
        }
    }
}
