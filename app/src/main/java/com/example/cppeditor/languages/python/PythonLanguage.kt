package com.example.cppeditor.languages.python

import com.example.cppeditor.R
import com.example.cppeditor.language.AutocompleteProvider
import com.example.cppeditor.language.BuildRunner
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

    val keywords: Set<String> = setOf(
        "False", "None", "True", "and", "as", "assert", "async", "await",
        "break", "class", "continue", "def", "del", "elif", "else", "except",
        "finally", "for", "from", "global", "if", "import", "in", "is",
        "lambda", "nonlocal", "not", "or", "pass", "raise", "return", "try",
        "while", "with", "yield"
    )

    override val highlighter: SyntaxHighlighter = PythonSyntaxHighlighter
    override val autocomplete: AutocompleteProvider = object : AutocompleteProvider {
        override fun suggestions(prefix: String, linePrefix: String): List<String> {
            val q = prefix.lowercase()
            return keywords.filter { it.lowercase().startsWith(q) }.sorted()
        }
    }
    override val diagnostics: DiagnosticsProvider = PythonDiagnosticsProvider

    override val buildRunner: BuildRunner = object : BuildRunner {
        override fun buildCommand(fileName: String, workDir: String, flags: String): String {
            val safeFile = fileName.replace("'", "'\\''")
            return "PYTHON=\$(command -v python3 >/dev/null 2>&1 && echo 'python3' || echo 'python'); " +
                "printf '\\033[1;36m[PY] Ejecutando %s\\033[0m\\n' '$safeFile'; " +
                "\$PYTHON '$safeFile'"
        }
    }
}
