package com.example.cppeditor.languages.python

import com.example.cppeditor.language.AutocompleteProvider
import com.example.cppeditor.language.CompletionItem

class PythonAutocompleteProvider : AutocompleteProvider {
    private val builtinsAndStd = listOf(
        "print", "len", "range", "int", "float", "str", "bool", "list",
        "dict", "set", "tuple", "open", "enumerate", "zip", "map", "filter",
        "sum", "min", "max", "abs", "round", "isinstance", "type", "super",
        "Exception", "input", "sorted", "any", "all", "__name__", "__main__"
    )

    override fun suggestions(text: String, cursor: Int): List<CompletionItem> {
        val safeCursor = cursor.coerceIn(0, text.length)
        var start = safeCursor
        while (start > 0 && (text[start - 1] == '_' || text[start - 1].isLetterOrDigit())) {
            start--
        }
        val prefix = text.substring(start, safeCursor)
        if (prefix.length < 2) return emptyList()

        val candidates = (PythonLanguage.keywords + builtinsAndStd)
            .filter { it.startsWith(prefix, ignoreCase = true) }
            .distinct()
            .sorted()

        return candidates.map { CompletionItem(label = it) }
    }
}
