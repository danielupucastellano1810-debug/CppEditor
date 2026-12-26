package com.example.cppeditor.languages.c

import com.example.cppeditor.language.SyntaxHighlighter
import com.example.cppeditor.language.SyntaxSpan

class CHighlighter : SyntaxHighlighter {
    private val colorKeyword = 0xFF569CD6.toInt()
    private val colorType = 0xFF4EC9B0.toInt()
    private val colorString = 0xFFCE9178.toInt()
    private val colorComment = 0xFF6A9955.toInt()
    private val colorNumber = 0xFFB5CEA8.toInt()
    private val colorPreprocessor = 0xFFC586C0.toInt()

    private val keywords = setOf(
        "auto", "break", "case", "const", "continue", "default", "do",
        "else", "enum", "extern", "for", "goto", "if", "inline", "register",
        "restrict", "return", "sizeof", "static", "struct", "switch",
        "typedef", "union", "volatile", "while", "_Alignas", "_Alignof",
        "_Atomic", "_Bool", "_Complex", "_Generic", "_Imaginary", "_Noreturn",
        "_Static_assert", "_Thread_local"
    )

    private val typesAndStd = setOf(
        "void", "char", "short", "int", "long", "float", "double",
        "signed", "unsigned", "size_t", "ptrdiff_t", "intptr_t", "uintptr_t",
        "int8_t", "int16_t", "int32_t", "int64_t", "uint8_t", "uint16_t",
        "uint32_t", "uint64_t", "FILE", "bool", "true", "false", "NULL"
    )

    override fun computeSpans(text: String): List<SyntaxSpan> {
        val spans = ArrayList<SyntaxSpan>()
        val n = text.length
        var i = 0

        while (i < n) {
            val c = text[i]

            // Comentario de línea //
            if (c == '/' && i + 1 < n && text[i + 1] == '/') {
                val start = i
                i += 2
                while (i < n && text[i] != '\n') i++
                spans.add(SyntaxSpan(start, i, colorComment))
                continue
            }

            // Comentario de bloque /* ... */
            if (c == '/' && i + 1 < n && text[i + 1] == '*') {
                val start = i
                i += 2
                while (i + 1 < n && !(text[i] == '*' && text[i + 1] == '/')) i++
                i = (i + 2).coerceAtMost(n)
                spans.add(SyntaxSpan(start, i, colorComment))
                continue
            }

            // Directivas de preprocesador (#include, #define, etc.)
            if (c == '#' && (i == 0 || text[i - 1] == '\n' || text[i - 1].isWhitespace())) {
                val start = i
                while (i < n && text[i] != '\n') {
                    if (text[i] == '\\' && i + 1 < n) i += 2 else i++
                }
                spans.add(SyntaxSpan(start, i, colorPreprocessor))
                continue
            }

            // Strings y chars
            if (c == '"' || c == '\'') {
                val quote = c
                val start = i
                i++
                while (i < n) {
                    if (text[i] == '\\' && i + 1 < n) {
                        i += 2
                        continue
                    }
                    if (text[i] == quote) {
                        i++
                        break
                    }
                    if (quote == '\'' && text[i] == '\n') break
                    i++
                }
                spans.add(SyntaxSpan(start, i, colorString))
                continue
            }

            // Números
            if (c.isDigit()) {
                val start = i
                i++
                while (i < n && (text[i].isLetterOrDigit() || text[i] == '.' || text[i] == '_')) i++
                spans.add(SyntaxSpan(start, i, colorNumber))
                continue
            }

            // Identificadores
            if (c == '_' || c.isLetter()) {
                val start = i
                i++
                while (i < n && (text[i] == '_' || text[i].isLetterOrDigit())) i++
                val word = text.substring(start, i)
                when (word) {
                    in keywords -> spans.add(SyntaxSpan(start, i, colorKeyword))
                    in typesAndStd -> spans.add(SyntaxSpan(start, i, colorType))
                }
                continue
            }

            i++
        }

        return spans
    }
}
