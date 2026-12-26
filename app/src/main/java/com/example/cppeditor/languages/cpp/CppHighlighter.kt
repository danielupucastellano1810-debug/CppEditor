package com.example.cppeditor.languages.cpp

import com.example.cppeditor.CppSyntaxHighlighter
import com.example.cppeditor.language.SyntaxHighlighter
import com.example.cppeditor.language.SyntaxSpan

class CppHighlighter : SyntaxHighlighter {
    override fun computeSpans(text: String): List<SyntaxSpan> {
        if (text.isEmpty()) return emptyList()
        return CppSyntaxHighlighter.computeSpans(text).map { span ->
            SyntaxSpan(
                start = span.start,
                end = span.end,
                color = span.color
            )
        }
    }
}
