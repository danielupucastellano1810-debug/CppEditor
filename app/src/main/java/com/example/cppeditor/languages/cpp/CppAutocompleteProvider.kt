package com.example.cppeditor.languages.cpp

import com.example.cppeditor.NativeBridge
import com.example.cppeditor.WorkspaceSymbolIndex
import com.example.cppeditor.language.AutocompleteProvider
import com.example.cppeditor.language.CompletionItem

class CppAutocompleteProvider : AutocompleteProvider {

    override fun suggestions(text: String, cursor: Int): List<CompletionItem> {
        if (text.isEmpty()) return emptyList()
        val safeCursor = cursor.coerceIn(0, text.length)
        val external = WorkspaceSymbolIndex.symbols().toTypedArray()

        val rawItems: Array<String>? = runCatching {
            if (external.isNotEmpty()) {
                NativeBridge.suggestWithExternal(text, safeCursor, external)
            } else {
                NativeBridge.suggest(text, safeCursor)
            }
        }.getOrNull()

        if (rawItems.isNullOrEmpty()) return emptyList()

        return rawItems.mapNotNull { entry ->
            val trimmed = entry.trim()
            if (trimmed.isEmpty()) return@mapNotNull null
            val pipeIdx = trimmed.indexOf('|')
            if (pipeIdx > 0) {
                val label = trimmed.substring(0, pipeIdx).trim()
                val detail = trimmed.substring(pipeIdx + 1).trim().ifEmpty { null }
                CompletionItem(label = label, insertText = label, detail = detail)
            } else {
                CompletionItem(label = trimmed, insertText = trimmed)
            }
        }
    }
}
