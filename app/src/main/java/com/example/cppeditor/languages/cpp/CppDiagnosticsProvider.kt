package com.example.cppeditor.languages.cpp

import com.example.cppeditor.language.DiagnosticSpan
import com.example.cppeditor.language.DiagnosticsProvider

class CppDiagnosticsProvider : DiagnosticsProvider {
    private data class AggregateBlock(
        val kind: String, // "struct" o "class"
        val openLine: Int,
        val braceDepth: Int
    )

    private val funcDefRegex = Regex(
        """^\s*(?:[\w:*&<>\s]+?)\s+([A-Za-z_][A-Za-z0-9_]*)\s*\([^()]*\)\s*(?:const\s*)?(?:noexcept\s*)?\{"""
    )
    private val aggregateStartRegex = Regex("""\b(struct|class)\s+[A-Za-z_][A-Za-z0-9_]*\b""")
    private val controlKeywords = setOf("if", "for", "while", "switch", "catch")
    private val validColonLabelRegex = Regex(
        """^(case\b.+:|default:|public:|private:|protected:|[A-Za-z_][A-Za-z0-9_]*:)$"""
    )

    override fun analyze(content: String): List<DiagnosticSpan> {
        val diagnostics = ArrayList<DiagnosticSpan>()
        val lines = content.split('\n')

        val signatures = HashMap<String, Int>()
        funcDefRegex.findAll(content).forEach { m ->
            val name = m.groupValues[1]
            if (name !in controlKeywords) {
                val params = m.groupValues[2].trim()
                val count = if (params.isEmpty() || params == "void") 0 else params.split(',').size
                signatures[name] = count
            }
        }

        val braceStack = ArrayDeque<Int>()
        val aggregateStack = ArrayDeque<AggregateBlock>()
        var pendingAggregateKind: String? = null
        var pendingAggregateLine = -1

        var parenBalance = 0
        var bracketBalance = 0
        var inBlockComment = false

        lines.forEachIndexed { idx, rawLine ->
            val lineNum = idx + 1
            val line = stripCommentsAndStrings(rawLine, inBlockComment) { inBlockComment = it }.trim()

            if (line.isEmpty() || line.startsWith("#")) return@forEachIndexed

            // Detectar inicio de struct / class (puede abrir '{' en la misma línea o en la siguiente)
            val aggMatch = aggregateStartRegex.find(line)
            if (aggMatch != null && !line.endsWith(";")) {
                val kind = aggMatch.groupValues[1]
                // Evitar forward declarations como "class Foo;"
                if (!line.contains(";") || line.contains("{")) {
                    pendingAggregateKind = kind
                    pendingAggregateLine = lineNum
                }
            }

            var currentDepth = braceStack.size
            var closedAggregateOnLine = false

            for (ch in line) {
                when (ch) {
                    '{' -> {
                        braceStack.addLast(lineNum)
                        currentDepth = braceStack.size
                        if (pendingAggregateKind != null) {
                            aggregateStack.addLast(
                                AggregateBlock(
                                    kind = pendingAggregateKind!!,
                                    openLine = pendingAggregateLine,
                                    braceDepth = currentDepth
                                )
                            )
                            pendingAggregateKind = null
                            pendingAggregateLine = -1
                        }
                    }
                    '}' -> {
                        if (braceStack.isEmpty()) {
                            diagnostics.add(DiagnosticSpan(lineNum, DiagnosticSpan.Severity.ERROR, "Llave '}' sobrante"))
                        } else {
                            val depthBeforePop = braceStack.size
                            braceStack.removeLast()
                            if (aggregateStack.isNotEmpty() && aggregateStack.last().braceDepth == depthBeforePop) {
                                val agg = aggregateStack.removeLast()
                                val trimmedAfterBrace = line.substringAfterLast('}').trim()
                                if (!trimmedAfterBrace.endsWith(";")) {
                                    closedAggregateOnLine = true
                                    diagnostics.add(
                                        DiagnosticSpan(
                                            lineNum,
                                            DiagnosticSpan.Severity.ERROR,
                                            "Falta ';' al cerrar ${agg.kind}"
                                        )
                                    )
                                }
                            }
                        }
                    }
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
                }
            }

            val isBlockHeader = line.endsWith("{") && (
                line.startsWith("namespace ") ||
                    line.startsWith("class ") ||
                    line.startsWith("struct ") ||
                    line.startsWith("enum ") ||
                    line.contains(") {") || line.endsWith("){") ||
                    line.contains(") const {") || line.contains(") noexcept {") ||
                    Regex("""\b(if|for|while|switch|else|catch)\b""").containsMatchIn(line)
                )

            val isRangeForHeader = line.startsWith("for ") && line.contains(" : ") && !line.endsWith(";")
            val isValidColonLabel = validColonLabelRegex.matches(line)

            val isControlOrLabel =
                line.endsWith(";") ||
                    isValidColonLabel ||
                    isRangeForHeader ||
                    line.endsWith("\\") ||
                    line.endsWith(",") ||
                    closedAggregateOnLine ||
                    isBlockHeader ||
                    line.startsWith("template<") ||
                    line.startsWith("using namespace ") ||
                    line == "}"

            val endsWithBraceOrBracketStmt =
                (line.endsWith("}") || line.endsWith("]")) &&
                    !isBlockHeader &&
                    line != "}" &&
                    !line.startsWith("else")

            val looksLikeStatement =
                !isControlOrLabel && (
                    endsWithBraceOrBracketStmt ||
                        line.contains("=") ||
                        line.startsWith("return") ||
                        line.startsWith("break") ||
                        line.startsWith("continue") ||
                        Regex("""\b[A-Za-z_][A-Za-z0-9_]*\s*\(""").containsMatchIn(line)
                    )

            if (looksLikeStatement) {
                diagnostics.add(DiagnosticSpan(lineNum, DiagnosticSpan.Severity.ERROR, "Posible ';' faltante"))
            }

            if (!line.endsWith("{")) {
                Regex("""\b([A-Za-z_][A-Za-z0-9_]*)\s*\(([^()]*)\)""").findAll(line).forEach { call ->
                    val name = call.groupValues[1]
                    val expected = signatures[name] ?: return@forEach
                    val argsRaw = call.groupValues[2].trim()
                    val actual = if (argsRaw.isEmpty()) 0 else argsRaw.split(',').size
                    if (actual != expected) {
                        diagnostics.add(
                            DiagnosticSpan(
                                lineNum,
                                DiagnosticSpan.Severity.ERROR,
                                "$name espera $expected argumento(s), recibió $actual"
                            )
                        )
                    }
                }
            }
        }

        while (braceStack.isNotEmpty()) {
            val openLine = braceStack.removeLast()
            diagnostics.add(DiagnosticSpan(openLine, DiagnosticSpan.Severity.ERROR, "Llave '{' sin cerrar"))
        }
        if (parenBalance > 0 && lines.isNotEmpty()) {
            diagnostics.add(DiagnosticSpan(lines.size, DiagnosticSpan.Severity.ERROR, "Falta cerrar '('"))
        }
        if (bracketBalance > 0 && lines.isNotEmpty()) {
            diagnostics.add(DiagnosticSpan(lines.size, DiagnosticSpan.Severity.ERROR, "Falta cerrar '['"))
        }

        return diagnostics.distinctBy { it.line to it.message }
    }

    private fun stripCommentsAndStrings(
        line: String,
        initialBlockComment: Boolean,
        setBlockComment: (Boolean) -> Unit
    ): String {
        val sb = StringBuilder(line.length)
        var inBlock = initialBlockComment
        var inString = false
        var inChar = false
        var i = 0

        while (i < line.length) {
            val c = line[i]
            if (inBlock) {
                if (c == '*' && i + 1 < line.length && line[i + 1] == '/') {
                    inBlock = false
                    i += 2
                    continue
                }
                i++
                continue
            }
            if (inString) {
                if (c == '\\' && i + 1 < line.length) { i += 2; continue }
                if (c == '"') inString = false
                i++
                continue
            }
            if (inChar) {
                if (c == '\\' && i + 1 < line.length) { i += 2; continue }
                if (c == '\'') inChar = false
                i++
                continue
            }

            if (c == '/' && i + 1 < line.length && line[i + 1] == '/') break
            if (c == '/' && i + 1 < line.length && line[i + 1] == '*') { inBlock = true; i += 2; continue }
            if (c == '"') { inString = true; sb.append(' '); i++; continue }
            if (c == '\'') { inChar = true; sb.append(' '); i++; continue }

            sb.append(c)
            i++
        }

        setBlockComment(inBlock)
        return sb.toString()
    }
}
