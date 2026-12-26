package com.example.cppeditor.languages.cpp

import com.example.cppeditor.language.DiagnosticSpan
import com.example.cppeditor.language.DiagnosticsProvider

class CppDiagnosticsProvider : DiagnosticsProvider {
    override fun analyze(text: String): List<DiagnosticSpan> {
        if (text.isEmpty()) return emptyList()
        val lines = text.split('\n')
        var braceBalance = 0
        val out = ArrayList<DiagnosticSpan>()

        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            braceBalance += line.count { it == '{' } - line.count { it == '}' }
            when {
                trimmed.startsWith("#include") && !trimmed.contains('<') && !trimmed.contains('"') -> {
                    out.add(
                        DiagnosticSpan(
                            line = idx + 1,
                            severity = DiagnosticSpan.Severity.ERROR,
                            message = "Directiva #include incompleta"
                        )
                    )
                }
                trimmed.contains("TODO") || trimmed.contains("FIXME") -> {
                    out.add(
                        DiagnosticSpan(
                            line = idx + 1,
                            severity = DiagnosticSpan.Severity.WARNING,
                            message = "Marcador pendiente en comentario"
                        )
                    )
                }
            }
        }

        if (braceBalance != 0 && lines.isNotEmpty()) {
            out.add(
                DiagnosticSpan(
                    line = lines.size,
                    severity = DiagnosticSpan.Severity.ERROR,
                    message = "Llaves sin balancear ($braceBalance)"
                )
            )
        }
        return out
    }
}
