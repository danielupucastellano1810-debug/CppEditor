package com.example.cppeditor.languages.python

import com.example.cppeditor.language.DiagnosticSpan
import com.example.cppeditor.language.DiagnosticsProvider

class PythonDiagnosticsProvider : DiagnosticsProvider {

    private val blockOpeners = setOf(
        "if", "elif", "else", "for", "while", "def", "class",
        "try", "except", "finally", "with", "match", "case"
    )

    override fun analyze(content: String): List<DiagnosticSpan> {
        val diagnostics = ArrayList<DiagnosticSpan>()
        val lines = content.split('\n')

        var parenBalance = 0
        var bracketBalance = 0
        var braceBalance = 0
        var inTripleDouble = false
        var inTripleSingle = false
        var prevLineEndedWithColon = false
        var prevBlockIndent = -1
        var sawBodyAfterColon = true

        lines.forEachIndexed { idx, rawLine ->
            val lineNum = idx + 1
            val withoutComment = stripLineCommentRespectingStrings(
                rawLine,
                inTripleDouble,
                inTripleSingle
            ) { td, ts ->
                inTripleDouble = td
                inTripleSingle = ts
            }

            val trimmed = withoutComment.trim()
            val indent = withoutComment.length - withoutComment.trimStart().length

            // Verificar si faltó cuerpo indentado tras ':'
            if (prevLineEndedWithColon && !sawBodyAfterColon) {
                if (trimmed.isNotEmpty() && !trimmed.startsWith("@")) {
                    if (indent <= prevBlockIndent) {
                        diagnostics.add(
                            DiagnosticSpan(
                                lineNum - 1,
                                DiagnosticSpan.Severity.ERROR,
                                "Se esperaba un bloque indentado después de ':'"
                            )
                        )
                    }
                    sawBodyAfterColon = true
                }
            }

            if (trimmed.isEmpty() || inTripleDouble || inTripleSingle) return@forEachIndexed

            // Balance de delimitadores
            var inSingle = false
            var inDouble = false
            var i = 0
            while (i < withoutComment.length) {
                val c = withoutComment[i]
                if (c == '\\' && i + 1 < withoutComment.length) {
                    i += 2
                    continue
                }
                if (c == '\'' && !inDouble) {
                    inSingle = !inSingle
                } else if (c == '"' && !inSingle) {
                    inDouble = !inDouble
                } else if (!inSingle && !inDouble) {
                    when (c) {
                        '(' -> parenBalance++
                        ')' -> if (--parenBalance < 0) {
                            diagnostics.add(DiagnosticSpan(lineNum, DiagnosticSpan.Severity.ERROR, "Paréntesis ')' sobrante"))
                            parenBalance = 0
                        }
                        '[' -> bracketBalance++
                        ']' -> if (--bracketBalance < 0) {
                            diagnostics.add(DiagnosticSpan(lineNum, DiagnosticSpan.Severity.ERROR, "Corchete ']' sobrante"))
                            bracketBalance = 0
                        }
                        '{' -> braceBalance++
                        '}' -> if (--braceBalance < 0) {
                            diagnostics.add(DiagnosticSpan(lineNum, DiagnosticSpan.Severity.ERROR, "Llave '}' sobrante"))
                            braceBalance = 0
                        }
                    }
                }
                i++
            }

            // Detectar encabezado de bloque sin ':'
            val firstToken = trimmed.substringBefore(' ').substringBefore('(').substringBefore(':')
            if (firstToken in blockOpeners && parenBalance == 0 && bracketBalance == 0) {
                val isElseOrTry = trimmed == "else" || trimmed == "try" || trimmed == "finally"
                val isCompoundClause = firstToken in setOf("if", "elif", "for", "while", "def", "class", "with", "except", "match", "case")
                if (isElseOrTry || (isCompoundClause && !trimmed.endsWith(":"))) {
                    if (!trimmed.endsWith(":")) {
                        diagnostics.add(
                            DiagnosticSpan(
                                lineNum,
                                DiagnosticSpan.Severity.ERROR,
                                "Falta ':' al final de '$firstToken'"
                            )
                        )
                    }
                }
            }

            if (trimmed.endsWith(":")) {
                prevLineEndedWithColon = true
                prevBlockIndent = indent
                sawBodyAfterColon = false
            } else if (prevLineEndedWithColon && indent > prevBlockIndent) {
                sawBodyAfterColon = true
                prevLineEndedWithColon = false
            } else if (trimmed.startsWith("elif ") || trimmed.startsWith("else:") || trimmed.startsWith("except") || trimmed == "finally:") {
                prevLineEndedWithColon = trimmed.endsWith(":")
                prevBlockIndent = indent
                sawBodyAfterColon = trimmed.endsWith(":")
            } else {
                prevLineEndedWithColon = false
            }

            // Detectar `=` accidental dentro de `if` / `elif` / `while`
            if (trimmed.startsWith("if ") || trimmed.startsWith("elif ") || trimmed.startsWith("while ")) {
                val cond = trimmed.substringAfter(' ').removeSuffix(":").trim()
                if (Regex("""(?<![=!<>])=(?!=)""").containsMatchIn(cond)) {
                    diagnostics.add(
                        DiagnosticSpan(
                            lineNum,
                            DiagnosticSpan.Severity.WARNING,
                            "Asignación '=' dentro de condición (¿quisiste '=='?)"
                        )
                    )
                }
            }
        }

        if (prevLineEndedWithColon && !sawBodyAfterColon && lines.isNotEmpty()) {
            diagnostics.add(
                DiagnosticSpan(
                    lines.size,
                    DiagnosticSpan.Severity.ERROR,
                    "Bloque incompleto: falta cuerpo indentado"
                )
            )
        }
        if (inTripleDouble || inTripleSingle) {
            diagnostics.add(
                DiagnosticSpan(
                    lines.size.coerceAtLeast(1),
                    DiagnosticSpan.Severity.ERROR,
                    "Cadena multilínea (\"\"\" o ''') sin cerrar"
                )
            )
        }
        if (parenBalance > 0) {
            diagnostics.add(DiagnosticSpan(lines.size.coerceAtLeast(1), DiagnosticSpan.Severity.ERROR, "Falta cerrar '('"))
        }
        if (bracketBalance > 0) {
            diagnostics.add(DiagnosticSpan(lines.size.coerceAtLeast(1), DiagnosticSpan.Severity.ERROR, "Falta cerrar '['"))
        }
        if (braceBalance > 0) {
            diagnostics.add(DiagnosticSpan(lines.size.coerceAtLeast(1), DiagnosticSpan.Severity.ERROR, "Falta cerrar '{'"))
        }

        return diagnostics.distinctBy { it.line to it.message }
    }

    private fun stripLineCommentRespectingStrings(
        line: String,
        initialTripleDouble: Boolean,
        initialTripleSingle: Boolean,
        onState: (Boolean, Boolean) -> Unit
    ): String {
        var td = initialTripleDouble
        var ts = initialTripleSingle
        var inSingle = false
        var inDouble = false
        val out = StringBuilder(line.length)
        var i = 0

        while (i < line.length) {
            if (!inSingle && !inDouble && i + 2 < line.length && line.substring(i, i + 3) == "\"\"\"") {
                td = !td
                out.append("   ")
                i += 3
                continue
            }
            if (!inSingle && !inDouble && i + 2 < line.length && line.substring(i, i + 3) == "'''") {
                ts = !ts
                out.append("   ")
                i += 3
                continue
            }
            if (td || ts) {
                out.append(' ')
                i++
                continue
            }

            val c = line[i]
            if (c == '\\' && i + 1 < line.length) {
                out.append(c).append(line[i + 1])
                i += 2
                continue
            }
            if (c == '\'' && !inDouble) {
                inSingle = !inSingle
            } else if (c == '"' && !inSingle) {
                inDouble = !inDouble
            } else if (c == '#' && !inSingle && !inDouble) {
                break
            }
            out.append(c)
            i++
        }

        onState(td, ts)
        return out.toString()
    }
}
