package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.viewmodel.CodingStudioViewModel

@Composable
fun CodingStudioScreen(
    viewModel: CodingStudioViewModel,
    modifier: Modifier = Modifier
) {
    val selectedFormat by viewModel.selectedFormat.collectAsStateWithLifecycle()
    val projectName by viewModel.projectName.collectAsStateWithLifecycle()
    val fileName by viewModel.fileName.collectAsStateWithLifecycle()
    val codeContent by viewModel.codeContent.collectAsStateWithLifecycle()
    val savedFiles by viewModel.savedFiles.collectAsStateWithLifecycle()
    val issues by viewModel.validationIssues.collectAsStateWithLifecycle()
    val aiOutput by viewModel.aiOutput.collectAsStateWithLifecycle()
    val statusBanner by viewModel.statusBanner.collectAsStateWithLifecycle()
    val isAiBusy by viewModel.isAiBusy.collectAsStateWithLifecycle()
    val canUndo by viewModel.canUndo.collectAsStateWithLifecycle()
    val canRedo by viewModel.canRedo.collectAsStateWithLifecycle()

    var showHighlightedPreview by remember { mutableStateOf(false) }

    val exportZipLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri != null) viewModel.exportProjectZipToUri(uri)
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importProjectFromUri(uri)
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .widthIn(max = 820.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("AI Coding Studio", style = MaterialTheme.typography.headlineMedium)
                Text(statusBanner.orEmpty(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = projectName,
                    onValueChange = { viewModel.updateProjectName(it) },
                    label = { Text("Project") },
                    modifier = Modifier.weight(1f),
                    singleLine = true
                )
                OutlinedTextField(
                    value = fileName,
                    onValueChange = { viewModel.updateFileName(it) },
                    label = { Text("File") },
                    modifier = Modifier.weight(1f),
                    singleLine = true
                )
            }
        }

        if (savedFiles.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    savedFiles.forEach { file ->
                        AssistChip(
                            onClick = { viewModel.openSavedFile(file) },
                            label = { Text("${file.projectName}/${file.fileName}") }
                        )
                    }
                }
            }
        }

        item {
            CodingToolbarPanel(
                selectedFormat = selectedFormat,
                canUndo = canUndo,
                canRedo = canRedo,
                onSelectFormat = { viewModel.selectLanguageFormat(it) },
                onUndo = { viewModel.undo() },
                onRedo = { viewModel.redo() },
                onSave = { viewModel.saveCurrentFile() },
                onValidate = { viewModel.validateCurrentCode() },
                onExportZip = { exportZipLauncher.launch("${projectName}.zip") },
                onImportFile = { importLauncher.launch(arrayOf("application/zip", "text/*", "*/*")) },
                onFindReplace = { f, r -> viewModel.findAndReplace(f, r) }
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Lines: ${codeContent.lines().size} • ${selectedFormat.displayName}",
                    style = MaterialTheme.typography.labelSmall
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Syntax Highlight View", style = MaterialTheme.typography.labelSmall)
                    Spacer(Modifier.width(8.dp))
                    Switch(checked = showHighlightedPreview, onCheckedChange = { showHighlightedPreview = it })
                }
            }

            if (showHighlightedPreview) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Text(
                        text = viewModel.highlightedPreview(),
                        style = TextStyle(fontFamily = JetBrainsMonoFontFamily, fontSize = 13.sp, lineHeight = 19.sp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surface)
                            .padding(14.dp)
                    )
                }
            } else {
                OutlinedTextField(
                    value = codeContent,
                    onValueChange = { viewModel.updateCode(it) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(280.dp)
                        .testTag("studio_code_editor"),
                    textStyle = TextStyle(fontFamily = JetBrainsMonoFontFamily, fontSize = 13.sp, lineHeight = 19.sp)
                )
            }
        }

        item {
            CodingAiAssistantPanel(
                isBusy = isAiBusy,
                aiOutput = aiOutput,
                issues = issues,
                onGenerateCode = { viewModel.generateWithAi(it) },
                onReviewDebug = { viewModel.reviewAndDebugWithAi() }
            )
        }
    }
}
