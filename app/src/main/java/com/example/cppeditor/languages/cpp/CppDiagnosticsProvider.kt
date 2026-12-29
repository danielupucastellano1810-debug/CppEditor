package com.example.cppeditor.languages.cpp

import com.example.cppeditor.language.DiagnosticSpan
import com.example.cppeditor.language.DiagnosticsProvider

class CppDiagnosticsProvider : DiagnosticsProvider {

    override fun analyze(content: String): List<DiagnosticSpan> {
        val diagnostics = ArrayList<DiagnosticSpan>()
        val lines = content.split('\n')

        val braceStack = ArrayDeque<Int>()
        val parenStack = ArrayDeque<Int>()
        val bracketStack = ArrayDeque<Int>()

        var inBlockComment = false
        var inString = false
        var inChar = false

        lines.forEachIndexed { idx, rawLine ->
            val lineNum = idx + 1
            var i = 0
            val n = rawLine.length

            while (i < n) {
                val c = rawLine[i]

                if (inBlockComment) {
                    if (c == '*' && i + 1 < n && rawLine[i + 1] == '/') {
                        inBlockComment = false
                        i += 2
                        continue
                    }
                    i++
                    continue
                }

                if (inString) {
                    if (c == '\\' && i + 1 < n) {
                        i += 2
                        continue
                    }
                    if (c == '"') {
                        inString = false
                    }
                    i++
                    continue
                }

                if (inChar) {
                    if (c == '\\' && i + 1 < n) {
                        i += 2
                        continue
                    }
                    if (c == '\'') {
                        inChar = false
                    }
                    i++
                    continue
                }

                if (c == '/' && i + 1 < n && rawLine[i + 1] == '/') {
                    break
                }
                if (c == '/' && i + 1 < n && rawLine[i + 1] == '*') {
                    inBlockComment = true
                    i += 2
                    continue
                }
                if (c == '"') {
                    inString = true
                    i++
                    continue
                }
                if (c == '\'') {
                    inChar = true
                    i++
                    continue
                }

                when (c) {
                    '{' -> braceStack.addLast(lineNum)
                    '}' -> {
                        if (braceStack.isEmpty()) {
                            diagnostics.add(
                                DiagnosticSpan(lineNum, DiagnosticSpan.Severity.ERROR, "Llave '}' sobrante")
                            )
                        } else {
                            braceStack.removeLast()
                        }
                    }
                    '(' -> parenStack.addLast(lineNum)
                    ')' -> {
                        if (parenStack.isEmpty()) {
                            diagnostics.add(
                                DiagnosticSpan(lineNum, DiagnosticSpan.Severity.ERROR, "Paréntesis ')' sobrante")
                            )
                        } else {
                            parenStack.removeLast()
                        }
                    }
                    '[' -> bracketStack.addLast(lineNum)
                    ']' -> {
                        if (bracketStack.isEmpty()) {
                            diagnostics.add(
                                DiagnosticSpan(lineNum, DiagnosticSpan.Severity.ERROR, "Corchete ']' sobrante")
                            )
                        } else {
                            bracketStack.removeLast()
                        }
                    }
                }
                i++
            }
        }

        while (braceStack.isNotEmpty()) {
            val openLine = braceStack.removeLast()
            diagnostics.add(
                DiagnosticSpan(openLine, DiagnosticSpan.Severity.ERROR, "Llave '{' sin cerrar")
            )
        }
        while (parenStack.isNotEmpty()) {
            val openLine = parenStack.removeLast()
            diagnostics.add(
                DiagnosticSpan(openLine, DiagnosticSpan.Severity.ERROR, "Falta cerrar '('")
            )
        }
        while (bracketStack.isNotEmpty()) {
            val openLine = bracketStack.removeLast()
            diagnostics.add(
                DiagnosticSpan(openLine, DiagnosticSpan.Severity.ERROR, "Falta cerrar '['")
            )
        }

        return diagnostics.distinctBy { it.line to it.message }
    }
}
