package com.example.cppeditor.editor

import android.text.Editable
import com.example.cppeditor.EditorView

class EditorSearchController(
    private val editor: EditorView,
    private val setSuppressWatcher: (Boolean) -> Unit,
    private val onAfterBufferMutated: () -> Unit,
    private val onStateChanged: (SearchState) -> Unit
) {
    private var state = SearchState()

    fun currentState(): SearchState = state

    fun updateQuery(
        query: String,
        caseSensitive: Boolean = state.caseSensitive,
        wholeWord: Boolean = state.wholeWord,
        anchorToCursor: Boolean = true
    ) {
        val text = editor.text?.toString().orEmpty()
        val matches = BufferSearchEngine.findMatches(text, query, caseSensitive, wholeWord)
        val cursor = editor.selectionStart.coerceIn(0, text.length)
        val idx = when {
            matches.isEmpty() -> -1
            anchorToCursor -> BufferSearchEngine.indexClosestToCursor(matches, cursor)
            else -> state.currentIndex.coerceIn(0, matches.lastIndex)
        }

        state = state.copy(
            query = query,
            caseSensitive = caseSensitive,
            wholeWord = wholeWord,
            matches = matches,
            currentIndex = idx
        )
        onStateChanged(state)

        val match = state.currentMatch
        if (match != null) {
            selectAndScroll(match)
        }
    }

    fun updateReplacement(replacement: String) {
        state = state.copy(replacement = replacement)
        onStateChanged(state)
    }

    fun findNext() {
        val text = editor.text?.toString().orEmpty()
        val matches = if (state.matches.isEmpty() && state.query.isNotEmpty()) {
            BufferSearchEngine.findMatches(text, state.query, state.caseSensitive, state.wholeWord)
        } else {
            state.matches
        }
        if (matches.isEmpty()) {
            state = state.copy(matches = emptyList(), currentIndex = -1)
            onStateChanged(state)
            return
        }

        val nextIdx = BufferSearchEngine.nextIndex(state.currentIndex, matches.size)
        state = state.copy(matches = matches, currentIndex = nextIdx)
        onStateChanged(state)
        state.currentMatch?.let { selectAndScroll(it) }
    }

    fun findPrevious() {
        val text = editor.text?.toString().orEmpty()
        val matches = if (state.matches.isEmpty() && state.query.isNotEmpty()) {
            BufferSearchEngine.findMatches(text, state.query, state.caseSensitive, state.wholeWord)
        } else {
            state.matches
        }
        if (matches.isEmpty()) {
            state = state.copy(matches = emptyList(), currentIndex = -1)
            onStateChanged(state)
            return
        }

        val prevIdx = BufferSearchEngine.previousIndex(state.currentIndex, matches.size)
        state = state.copy(matches = matches, currentIndex = prevIdx)
        onStateChanged(state)
        state.currentMatch?.let { selectAndScroll(it) }
    }

    fun replaceCurrent(): Int {
        val editable = editor.text ?: return 0
        val match = state.currentMatch ?: return 0
        if (match.start < 0 || match.end > editable.length || match.start > match.end) return 0

        editor.dismissAutocomplete()
        val replacement = state.replacement

        applyBatchEdit(editable) {
            editable.replace(match.start, match.end, replacement)
            val newCursor = (match.start + replacement.length).coerceIn(0, editable.length)
            editor.setSelection(newCursor, newCursor)
        }

        refreshMatchesAfterEdit(preferredStart = match.start + replacement.length)
        return 1
    }

    fun replaceAll(): Int {
        val editable = editor.text ?: return 0
        val matches = state.matches
        if (matches.isEmpty()) return 0

        editor.dismissAutocomplete()
        val replacement = state.replacement
        val sorted = matches.sortedByDescending { it.start }

        applyBatchEdit(editable) {
            for (m in sorted) {
                val start = m.start.coerceIn(0, editable.length)
                val end = m.end.coerceIn(start, editable.length)
                editable.replace(start, end, replacement)
            }
            val firstStart = matches.first().start.coerceIn(0, editable.length)
            val firstEnd = (firstStart + replacement.length).coerceIn(firstStart, editable.length)
            editor.setSelection(firstStart, firstEnd)
        }

        refreshMatchesAfterEdit(preferredStart = 0)
        return sorted.size
    }

    fun onBufferChangedExternally() {
        if (state.query.isEmpty()) {
            if (state.matches.isNotEmpty() || state.currentIndex != -1) {
                state = state.copy(matches = emptyList(), currentIndex = -1)
                onStateChanged(state)
            }
            return
        }
        val text = editor.text?.toString().orEmpty()
        val matches = BufferSearchEngine.findMatches(text, state.query, state.caseSensitive, state.wholeWord)
        val idx = if (matches.isEmpty()) -1 else state.currentIndex.coerceIn(0, matches.lastIndex)
        state = state.copy(matches = matches, currentIndex = idx)
        onStateChanged(state)
    }

    private fun applyBatchEdit(editable: Editable, action: () -> Unit) {
        setSuppressWatcher(true)
        try {
            action()
        } finally {
            setSuppressWatcher(false)
        }
        onAfterBufferMutated()
    }

    private fun refreshMatchesAfterEdit(preferredStart: Int) {
        val text = editor.text?.toString().orEmpty()
        val matches = BufferSearchEngine.findMatches(text, state.query, state.caseSensitive, state.wholeWord)
        val idx = BufferSearchEngine.indexClosestToCursor(matches, preferredStart)
        state = state.copy(matches = matches, currentIndex = idx)
        onStateChanged(state)
        state.currentMatch?.let { selectAndScroll(it) }
    }

    private fun selectAndScroll(match: SearchMatch) {
        val len = editor.text?.length ?: return
        val start = match.start.coerceIn(0, len)
        val end = match.end.coerceIn(start, len)
        editor.dismissAutocomplete()
        editor.setSelection(start, end)
        editor.post {
            val layout = editor.layout ?: return@post
            val line = layout.getLineForOffset(start)
            val targetY = (layout.getLineTop(line) - editor.height / 3).coerceAtLeast(0)
            editor.scrollTo(editor.scrollX, targetY)
        }
    }
}
