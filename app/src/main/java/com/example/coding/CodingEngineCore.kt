package com.example.coding

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import kotlinx.serialization.json.Json

enum class CodeLanguageFormat(
    val id: String,
    val displayName: String,
    val extension: String,
    val keywords: Set<String>
) {
    KOTLIN("kotlin", "Kotlin", "kt", setOf("package", "import", "fun", "val", "var", "class", "object", "interface", "data", "sealed", "suspend", "return", "if", "else", "when", "for", "while", "try", "catch", "private", "public", "override", "true", "false", "null")),
    JAVA("java", "Java", "java", setOf("package", "import", "public", "private", "protected", "class", "interface", "extends", "implements", "void", "int", "String", "boolean", "return", "if", "else", "for", "while", "new", "try", "catch", "static", "final")),
    PYTHON("python", "Python", "py", setOf("def", "class", "import", "from", "as", "return", "if", "elif", "else", "for", "while", "in", "try", "except", "with", "async", "await", "True", "False", "None", "lambda")),
    JAVASCRIPT("javascript", "JavaScript", "js", setOf("const", "let", "var", "function", "return", "if", "else", "for", "while", "class", "import", "export", "async", "await", "try", "catch", "true", "false", "null")),
    TYPESCRIPT("typescript", "TypeScript", "ts", setOf("const", "let", "function", "interface", "type", "enum", "class", "implements", "export", "import", "async", "await", "return", "string", "number", "boolean", "readonly")),
    HTML("html", "HTML", "html", setOf("html", "head", "body", "div", "span", "script", "style", "meta", "title", "section", "button", "input", "h1", "p")),
    CSS("css", "CSS", "css", setOf("display", "flex", "grid", "color", "background", "border", "padding", "margin", "width", "height", "position", "font-family", "border-radius")),
    JSON("json", "JSON", "json", setOf("true", "false", "null")),
    XML("xml", "XML", "xml", setOf("xml", "version", "encoding", "manifest", "application", "resources", "string", "service")),
    SQL("sql", "SQL", "sql", setOf("SELECT", "FROM", "WHERE", "INSERT", "INTO", "VALUES", "UPDATE", "SET", "DELETE", "CREATE", "TABLE", "PRIMARY", "KEY", "ORDER", "BY", "JOIN", "ON", "LIMIT")),
    MARKDOWN("markdown", "Markdown", "md", emptySet()),
    BASH("bash", "Bash / Shell", "sh", setOf("echo", "if", "then", "else", "fi", "for", "do", "done", "export", "local", "function", "return", "exit")),
    YAML("yaml", "YAML", "yaml", setOf("true", "false", "null", "name", "version", "services", "env", "steps"))
}

object ProjectTemplateGenerator {
    fun defaultFileName(format: CodeLanguageFormat): String = when (format) {
        CodeLanguageFormat.KOTLIN -> "Main.kt"
        CodeLanguageFormat.JAVA -> "Main.java"
        CodeLanguageFormat.PYTHON -> "main.py"
        CodeLanguageFormat.JAVASCRIPT -> "index.js"
        CodeLanguageFormat.TYPESCRIPT -> "index.ts"
        CodeLanguageFormat.HTML -> "index.html"
        CodeLanguageFormat.CSS -> "styles.css"
        CodeLanguageFormat.JSON -> "config.json"
        CodeLanguageFormat.XML -> "layout.xml"
        CodeLanguageFormat.SQL -> "schema.sql"
        CodeLanguageFormat.MARKDOWN -> "README.md"
        CodeLanguageFormat.BASH -> "setup.sh"
        CodeLanguageFormat.YAML -> "pipeline.yaml"
    }

    fun generateStarterTemplate(format: CodeLanguageFormat, projectName: String = "MayraProject"): String = when (format) {
        CodeLanguageFormat.KOTLIN -> """
            |package com.mayra.generated
            |
            |fun greetAssistant(user: String): String {
            |    return "Hello ${'$'}user, MAYRA AI Studio is ready."
            |}
            |
            |fun main() {
            |    println(greetAssistant("Developer"))
            |}
        """.trimMargin()
        CodeLanguageFormat.JAVA -> """
            |public class Main {
            |    public static void main(String[] args) {
            |        System.out.println("MAYRA AI Java Studio");
            |    }
            |}
        """.trimMargin()
        CodeLanguageFormat.PYTHON -> """
            |def summarize(items: list[str]) -> str:
            |    return f"Processed {len(items)} items in $projectName"
            |
            |if __name__ == "__main__":
            |    print(summarize(["voice", "vision", "gemini"]))
        """.trimMargin()
        CodeLanguageFormat.JAVASCRIPT -> """
            |export function buildGreeting(name = "MAYRA") {
            |  return `Active assistant: ${'$'}{name}`;
            |}
            |
            |console.log(buildGreeting());
        """.trimMargin()
        CodeLanguageFormat.TYPESCRIPT -> """
            |interface AssistantStatus {
            |  name: string;
            |  ready: boolean;
            |}
            |
            |const status: AssistantStatus = { name: "$projectName", ready: true };
            |console.log(status);
        """.trimMargin()
        CodeLanguageFormat.HTML -> """
            |<!DOCTYPE html>
            |<html lang="en">
            |<head>
            |  <meta charset="UTF-8" />
            |  <title>$projectName</title>
            |</head>
            |<body>
            |  <h1>$projectName</h1>
            |</body>
            |</html>
        """.trimMargin()
        CodeLanguageFormat.CSS -> """
            |:root {
            |  --accent: #00e5ff;
            |  --bg: #070913;
            |}
            |body {
            |  background: var(--bg);
            |  color: #edf2ff;
            |}
        """.trimMargin()
        CodeLanguageFormat.JSON -> """
            |{
            |  "project": "$projectName",
            |  "version": "1.0.0",
            |  "assistant": "MAYRA AI"
            |}
        """.trimMargin()
        CodeLanguageFormat.XML -> """
            |<?xml version="1.0" encoding="utf-8"?>
            |<resources>
            |    <string name="project">$projectName</string>
            |</resources>
        """.trimMargin()
        CodeLanguageFormat.SQL -> """
            |CREATE TABLE IF NOT EXISTS tasks (
            |    id INTEGER PRIMARY KEY,
            |    title TEXT NOT NULL,
            |    completed INTEGER DEFAULT 0
            |);
            |SELECT * FROM tasks ORDER BY id DESC;
        """.trimMargin()
        CodeLanguageFormat.MARKDOWN -> """
            |# $projectName
            |
            |Created with **MAYRA AI Coding Studio**.
            |
            |- Supports 13 languages
            |- Exportable to ZIP via SAF
        """.trimMargin()
        CodeLanguageFormat.BASH -> """
            |#!/usr/bin/env bash
            |set -euo pipefail
            |echo "Running $projectName build check"
        """.trimMargin()
        CodeLanguageFormat.YAML -> """
            |name: $projectName
            |version: 1.0
            |features:
            |  voice: true
            |  rgb_edge: true
        """.trimMargin()
    }
}

object SyntaxHighlighter {
    private val keywordColor = Color(0xFF8BE9FD)
    private val stringColor = Color(0xFFF1FA8C)
    private val commentColor = Color(0xFF6272A4)
    private val numberColor = Color(0xFFBD93F9)
    private val tagColor = Color(0xFFFF79C6)

    fun highlight(code: String, format: CodeLanguageFormat): AnnotatedString {
        return buildAnnotatedString {
            append(code)
            // Numbers
            Regex("""\b\d+(?:\.\d+)?\b""").findAll(code).forEach { m ->
                addStyle(SpanStyle(color = numberColor), m.range.first, m.range.last + 1)
            }
            // Keywords
            if (format.keywords.isNotEmpty()) {
                val pattern = format.keywords.joinToString("|") { Regex.escape(it) }
                val kwRegex = if (format == CodeLanguageFormat.SQL) {
                    Regex("""\b($pattern)\b""", RegexOption.IGNORE_CASE)
                } else {
                    Regex("""\b($pattern)\b""")
                }
                kwRegex.findAll(code).forEach { m ->
                    addStyle(SpanStyle(color = keywordColor, fontWeight = FontWeight.SemiBold), m.range.first, m.range.last + 1)
                }
            }
            // XML/HTML tags
            if (format == CodeLanguageFormat.HTML || format == CodeLanguageFormat.XML) {
                Regex("""</?[A-Za-z0-9:_-]+>?""").findAll(code).forEach { m ->
                    addStyle(SpanStyle(color = tagColor), m.range.first, m.range.last + 1)
                }
            }
            // Strings
            Regex(""""(?:\\.|[^"\\])*"""").findAll(code).forEach { m ->
                addStyle(SpanStyle(color = stringColor), m.range.first, m.range.last + 1)
            }
            Regex("""'(?:\\.|[^'\\])*'""").findAll(code).forEach { m ->
                addStyle(SpanStyle(color = stringColor), m.range.first, m.range.last + 1)
            }
            // Comments (//, #, --)
            Regex("""(//[^\n]*|#[^\n]*|--[^\n]*)""").findAll(code).forEach { m ->
                addStyle(SpanStyle(color = commentColor), m.range.first, m.range.last + 1)
            }
        }
    }
}

class CodeEditorOperations {
    private val undoStack = ArrayDeque<String>()
    private val redoStack = ArrayDeque<String>()

    fun recordChange(previous: String, updated: String) {
        if (previous == updated) return
        if (undoStack.size >= 50) undoStack.removeFirst()
        undoStack.addLast(previous)
        redoStack.clear()
    }

    fun canUndo(): Boolean = undoStack.isNotEmpty()
    fun canRedo(): Boolean = redoStack.isNotEmpty()

    fun undo(current: String): String? {
        val prev = undoStack.removeLastOrNull() ?: return null
        redoStack.addLast(current)
        return prev
    }

    fun redo(current: String): String? {
        val next = redoStack.removeLastOrNull() ?: return null
        undoStack.addLast(current)
        return next
    }

    fun replaceAll(source: String, find: String, replace: String): String {
        if (find.isEmpty()) return source
        return source.replace(find, replace)
    }

    fun clearHistory() {
        undoStack.clear()
        redoStack.clear()
    }
}

data class CodeValidationIssue(
    val line: Int,
    val severity: String, // "ERROR" | "WARNING" | "INFO"
    val message: String
)

class CodeValidationEngine {
    fun validate(code: String, format: CodeLanguageFormat): List<CodeValidationIssue> {
        val issues = mutableListOf<CodeValidationIssue>()
        if (code.isBlank()) {
            issues.add(CodeValidationIssue(1, "WARNING", "File is empty."))
            return issues
        }

        if (format == CodeLanguageFormat.JSON) {
            val trimmed = code.trim()
            val jsonRes = runCatching { Json.parseToJsonElement(trimmed) }
            if (jsonRes.isFailure) {
                issues.add(CodeValidationIssue(1, "ERROR", "Invalid JSON: ${jsonRes.exceptionOrNull()?.message}"))
            } else {
                issues.add(CodeValidationIssue(1, "INFO", "Valid JSON structure."))
            }
            return issues
        }

        // Balanced delimiter check for brace/bracket languages
        if (format !in setOf(CodeLanguageFormat.MARKDOWN, CodeLanguageFormat.YAML)) {
            val stack = ArrayDeque<Pair<Char, Int>>()
            val pairs = mapOf(')' to '(', '}' to '{', ']' to '[')
            var lineNum = 1
            var inString = false
            var stringChar = ' '
            for (ch in code) {
                if (ch == '\n') lineNum++
                if ((ch == '"' || ch == '\'') && !inString) {
                    inString = true
                    stringChar = ch
                    continue
                } else if (inString && ch == stringChar) {
                    inString = false
                    continue
                }
                if (inString) continue

                if (ch == '(' || ch == '{' || ch == '[') {
                    stack.addLast(ch to lineNum)
                } else if (ch in pairs.keys) {
                    val last = stack.removeLastOrNull()
                    if (last == null || last.first != pairs[ch]) {
                        issues.add(CodeValidationIssue(lineNum, "ERROR", "Unmatched closing '$ch'."))
                    }
                }
            }
            stack.forEach { (openCh, ln) ->
                issues.add(CodeValidationIssue(ln, "ERROR", "Unclosed '$openCh'."))
            }
        }

        if (issues.isEmpty()) {
            issues.add(CodeValidationIssue(1, "INFO", "No structural syntax errors found for ${format.displayName}."))
        }
        return issues
    }
}
