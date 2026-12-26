package com.example.cppeditor.languages.python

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

    val keywords: Set<String> = setOf(
        "False", "None", "True", "and", "as", "assert", "async", "await",
        "break", "class", "continue", "def", "del", "elif", "else", "except",
        "finally", "for", "from", "global", "if", "import", "in", "is",
        "lambda", "nonlocal", "not", "or", "pass", "raise", "return", "try",
        "while", "with", "yield"
    )

    override val highlighter: SyntaxHighlighter = PythonSyntaxHighlighter

    override val autocomplete: AutocompleteProvider = object : AutocompleteProvider {
        override fun suggestions(text: String, cursor: Int): List<CompletionItem> {
            val safeCursor = cursor.coerceIn(0, text.length)
            var start = safeCursor
            while (start > 0 && (text[start - 1] == '_' || text[start - 1].isLetterOrDigit())) {
                start--
            }
            val prefix = text.substring(start, safeCursor)
            if (prefix.isEmpty()) return emptyList()

            val q = prefix.lowercase()
            return keywords
                .filter { it.lowercase().startsWith(q) }
                .sorted()
                .map { kw -> CompletionItem(label = kw) }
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

private object PythonSyntaxHighlighter : SyntaxHighlighter {
    private const val COLOR_KEYWORD = 0xFFC586C0.toInt()
    private const val COLOR_STRING = 0xFFCE9178.toInt()
    private const val COLOR_COMMENT = 0xFF6A9955.toInt()
    private const val COLOR_NUMBER = 0xFFB5CEA8.toInt()
    private const val COLOR_BUILTIN = 0xFFDCDCAA.toInt()

    private val builtins = setOf(
        "print", "len", "range", "int", "float", "str", "bool", "list",
        "dict", "set", "tuple", "open", "enumerate", "zip", "map", "filter",
        "isinstance", "type", "super", "Exception"
    )

    override fun computeSpans(text: String): List<SyntaxSpan> {
        val spans = ArrayList<SyntaxSpan>()
        val n = text.length
        var i = 0

        while (i < n) {
            val c = text[i]

            if (c == '#') {
                val start = i
                while (i < n && text[i] != '\n') i++
                spans.add(SyntaxSpan(start, i, COLOR_COMMENT))
                continue
            }

            if (c == '"' || c == '\'') {
                val start = i
                val isTriple = i + 2 < n && text[i + 1] == c && text[i + 2] == c
                if (isTriple) {
                    i += 3
                    while (i + 2 < n) {
                        if (text[i] == '\\') {
                            i += 2
                            continue
                        }
                        if (text[i] == c && text[i + 1] == c && text[i + 2] == c) {
                            i += 3
                            break
                        }
                        i++
                    }
                    if (i > n) i = n
                } else {
                    i++
                    while (i < n && text[i] != '\n') {
                        if (text[i] == '\\' && i + 1 < n) {
                            i += 2
                            continue
                        }
                        if (text[i] == c) {
                            i++
                            break
                        }
                        i++
                    }
                }
                spans.add(SyntaxSpan(start, i, COLOR_STRING))
                continue
            }

            if (c.isDigit()) {
                val start = i
                i++
                while (i < n && (text[i].isLetterOrDigit() || text[i] == '_' || text[i] == '.')) i++
                spans.add(SyntaxSpan(start, i, COLOR_NUMBER))
                continue
            }

            if (c == '_' || c.isLetter()) {
                val start = i
                i++
                while (i < n && (text[i] == '_' || text[i].isLetterOrDigit())) i++
                val word = text.substring(start, i)
                when {
                    word in PythonLanguage.keywords -> spans.add(SyntaxSpan(start, i, COLOR_KEYWORD))
                    word in builtins -> spans.add(SyntaxSpan(start, i, COLOR_BUILTIN))
                }
                continue
            }

            i++
        }

        return spans
    }
}

private object PythonDiagnosticsProvider : DiagnosticsProvider {
    override fun analyze(content: String): List<DiagnosticSpan> {
        val result = ArrayList<DiagnosticSpan>()
        val lines = content.split('\n')

        var parenBalance = 0
        var bracketBalance = 0
        var braceBalance = 0

        lines.forEachIndexed { idx, line ->
            val lineNum = idx + 1
            val trimmed = line.trim()

            if (trimmed.contains("TODO") || trimmed.contains("FIXME")) {
                result.add(DiagnosticSpan(lineNum, DiagnosticSpan.Severity.WARNING, "TODO/FIXME"))
            }

            var inSingle = false
            var inDouble = false
            var i = 0
            while (i < line.length) {
                val ch = line[i]
                if (ch == '\\') {
                    i += 2
                    continue
                }
                if (!inDouble && ch == '\'') inSingle = !inSingle
                else if (!inSingle && ch == '"') inDouble = !inDouble
                else if (!inSingle && !inDouble) {
                    if (ch == '#') break
                    when (ch) {
                        '(' -> parenBalance++
                        ')' -> parenBalance--
                        '[' -> bracketBalance++
                        ']' -> bracketBalance--
                        '{' -> braceBalance++
                        '}' -> braceBalance--
                    }
                }
                i++
            }
        }

        if (lines.isNotEmpty() && (parenBalance != 0 || bracketBalance != 0 || braceBalance != 0)) {
            result.add(
                DiagnosticSpan(
                    line = lines.size,
                    severity = DiagnosticSpan.Severity.ERROR,
                    message = "Delimitadores desbalanceados"
                )
            )
        }

        return result
    }
}
