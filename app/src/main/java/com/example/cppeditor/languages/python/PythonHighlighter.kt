package com.example.cppeditor.languages.python

import com.example.cppeditor.language.SyntaxHighlighter
import com.example.cppeditor.language.SyntaxSpan

class PythonHighlighter : SyntaxHighlighter {
    private val colorKeyword = 0xFFC586C0.toInt()
    private val colorString = 0xFFCE9178.toInt()
    private val colorComment = 0xFF6A9955.toInt()
    private val colorNumber = 0xFFB5CEA8.toInt()
    private val colorBuiltin = 0xFFDCDCAA.toInt()

    private val builtins = setOf(
        "print", "len", "range", "int", "float", "str", "bool", "list",
        "dict", "set", "tuple", "open", "enumerate", "zip", "map", "filter",
        "sum", "min", "max", "abs", "round", "isinstance", "type", "super",
        "Exception", "input", "sorted", "any", "all"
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
                spans.add(SyntaxSpan(start, i, colorComment))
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
                spans.add(SyntaxSpan(start, i, colorString))
                continue
            }

            if (c.isDigit()) {
                val start = i
                i++
                while (i < n && (text[i].isLetterOrDigit() || text[i] == '_' || text[i] == '.')) i++
                spans.add(SyntaxSpan(start, i, colorNumber))
                continue
            }

            if (c == '_' || c.isLetter()) {
                val start = i
                i++
                while (i < n && (text[i] == '_' || text[i].isLetterOrDigit())) i++
                val word = text.substring(start, i)
                when {
                    word in PythonLanguage.keywords -> spans.add(SyntaxSpan(start, i, colorKeyword))
                    word in builtins -> spans.add(SyntaxSpan(start, i, colorBuiltin))
                }
                continue
            }

            i++
        }

        return spans
    }
}
