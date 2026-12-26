package com.example.cppeditor.language

import androidx.annotation.DrawableRes

data class SyntaxSpan(
    val start: Int,
    val end: Int,
    val color: Int
)

data class CompletionItem(
    val label: String,
    val insertText: String = label,
    val detail: String? = null
)

data class DiagnosticSpan(
    val line: Int, // 1-based
    val severity: Severity,
    val message: String
) {
    enum class Severity { ERROR, WARNING }
}

interface SyntaxHighlighter {
    fun computeSpans(text: String): List<SyntaxSpan>
}

interface AutocompleteProvider {
    fun suggestions(text: String, cursor: Int): List<CompletionItem>
}

interface DiagnosticsProvider {
    fun analyze(text: String): List<DiagnosticSpan>
}

interface BuildRunner {
    fun buildCommand(fileName: String, workDir: String, profileFlags: String): String?
}

interface LanguageSupport {
    val id: String
    val displayName: String
    val extensions: Set<String>
    @get:DrawableRes val iconRes: Int
    val lineComment: String get() = "//"

    val highlighter: SyntaxHighlighter
    val autocomplete: AutocompleteProvider
    val diagnostics: DiagnosticsProvider
    val buildRunner: BuildRunner? get() = null
}
