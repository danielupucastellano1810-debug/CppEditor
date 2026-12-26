package com.example.cppeditor.languages.python

import android.graphics.Color
import com.example.cppeditor.R
import com.example.cppeditor.language.AutocompleteProvider
import com.example.cppeditor.language.BuildRunner
import com.example.cppeditor.language.CompletionItem
import com.example.cppeditor.language.DiagnosticSpan
import com.example.cppeditor.language.DiagnosticsProvider
import com.example.cppeditor.language.LanguageSupport
import com.example.cppeditor.language.SyntaxHighlighter
import com.example.cppeditor.language.SyntaxSpan

object PythonLanguage : LanguageSupport {
    override val id: String = "python"
    override val displayName: String = "Python"
    override val extensions: Set<String> = setOf("py", "pyw")
    override val iconRes: Int = R.drawable.ic_cpp
    override val lineComment: String = "#"

    private val keywords = setOf(
        "def", "class", "return", "if", "elif", "else", "for", "while",
        "import", "from", "as", "try", "except", "finally", "with", "pass",
        "break", "continue", "lambda", "yield", "async", "await", "True", "False", "None"
    )

    override val highlighter: SyntaxHighlighter = object : SyntaxHighlighter {
        override fun computeSpans(text: String): List<SyntaxSpan> {
            if (text.isEmpty()) return emptyList()
            val spans = ArrayList<SyntaxSpan>()
            val tokenRegex = Regex("""#[^\n]*|'''[\s\S]*?'''|\"\"\"[\s\S]*?\"\"\"|\b[A-Za-z_][A-Za-z0-9_]*\b""")
            for (match in tokenRegex.findAll(text)) {
                val value = match.value
                val color = when {
                    value.startsWith("#") -> Color.parseColor("#6A9955")
                    value.startsWith("'''") || value.startsWith("\"\"\"") -> Color.parseColor("#CE9178")
                    value in keywords -> Color.parseColor("#569CD6")
                    else -> continue
                }
                spans.add(SyntaxSpan(match.range.first, match.range.last + 1, color))
            }
            return spans
        }
    }

    override val autocomplete: AutocompleteProvider = object : AutocompleteProvider {
        override fun suggestions(text: String, cursor: Int): List<CompletionItem> {
            val safeCursor = cursor.coerceIn(0, text.length)
            val start = text.lastIndexOfAny(charArrayOf(' ', '\n', '\t', '(', '[', ',', ':'), safeCursor - 1) + 1
            val prefix = text.substring(start.coerceAtLeast(0), safeCursor)
            if (prefix.isEmpty()) return emptyList()
            return keywords
                .filter { it.startsWith(prefix, ignoreCase = true) }
                .map { CompletionItem(label = it, insertText = it, detail = "keyword") }
        }
    }

    override val diagnostics: DiagnosticsProvider = object : DiagnosticsProvider {
        override fun analyze(text: String): List<DiagnosticSpan> {
            if (text.isEmpty()) return emptyList()
            val out = ArrayList<DiagnosticSpan>()
            text.split('\n').forEachIndexed { idx, line ->
                val trimmed = line.trim()
                if (trimmed.contains("TODO") || trimmed.contains("FIXME")) {
                    out.add(DiagnosticSpan(idx + 1, DiagnosticSpan.Severity.WARNING, "Marcador pendiente"))
                }
            }
            return out
        }
    }

    override val buildRunner: BuildRunner = object : BuildRunner {
        override fun buildCommand(fileName: String, workDir: String, profileFlags: String): String {
            val safeFile = fileName.replace("'", "'\\''")
            val safeDir = workDir.replace("'", "'\\''")
            return "cd '$safeDir' && python3 '$safeFile'"
        }
    }
}
