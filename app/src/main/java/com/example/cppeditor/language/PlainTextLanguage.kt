package com.example.cppeditor.language

import com.example.cppeditor.R

object PlainTextLanguage : LanguageSupport {
    override val id: String = "plaintext"
    override val displayName: String = "Plain Text"
    override val extensions: Set<String> = setOf("txt", "md", "log")
    override val iconRes: Int = R.drawable.ic_cpp
    override val lineComment: String = "#"

    override val highlighter: SyntaxHighlighter = object : SyntaxHighlighter {
        override fun computeSpans(text: String): List<SyntaxSpan> = emptyList()
    }

    override val autocomplete: AutocompleteProvider = object : AutocompleteProvider {
        override fun suggestions(text: String, cursor: Int): List<CompletionItem> = emptyList()
    }

    override val diagnostics: DiagnosticsProvider = object : DiagnosticsProvider {
        override fun analyze(text: String): List<DiagnosticSpan> = emptyList()
    }
}
