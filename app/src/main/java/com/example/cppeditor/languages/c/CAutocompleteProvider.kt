package com.example.cppeditor.languages.c

import com.example.cppeditor.language.AutocompleteProvider
import com.example.cppeditor.language.CompletionItem

class CAutocompleteProvider : AutocompleteProvider {
    private val items = listOf(
        "auto", "break", "case", "char", "const", "continue", "default", "do",
        "double", "else", "enum", "extern", "float", "for", "goto", "if",
        "inline", "int", "long", "register", "restrict", "return", "short",
        "signed", "sizeof", "static", "struct", "switch", "typedef", "union",
        "unsigned", "void", "volatile", "while", "NULL", "size_t", "FILE",
        "printf", "scanf", "fprintf", "sprintf", "snprintf", "malloc", "calloc",
        "realloc", "free", "memcpy", "memset", "strlen", "strcmp", "strcpy",
        "#include", "#define", "#ifdef", "#ifndef", "#endif"
    )

    override fun suggestions(text: String, cursor: Int): List<CompletionItem> {
        val safeCursor = cursor.coerceIn(0, text.length)
        var start = safeCursor
        while (start > 0 && (text[start - 1] == '_' || text[start - 1].isLetterOrDigit() || text[start - 1] == '#')) {
            start--
        }
        val prefix = text.substring(start, safeCursor)
        if (prefix.length < 2) return emptyList()

        return items
            .filter { it.startsWith(prefix, ignoreCase = true) }
            .map { CompletionItem(label = it) }
    }
}
