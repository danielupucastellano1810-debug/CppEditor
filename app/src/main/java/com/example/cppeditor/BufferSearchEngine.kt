package com.example.cppeditor.editor

data class SearchMatch(
    val start: Int,
    val end: Int
) {
    val length: Int get() = (end - start).coerceAtLeast(0)
}

data class SearchState(
    val query: String = "",
    val replacement: String = "",
    val caseSensitive: Boolean = false,
    val wholeWord: Boolean = false,
    val matches: List<SearchMatch> = emptyList(),
    val currentIndex: Int = -1
) {
    val count: Int get() = matches.size
    val currentMatch: SearchMatch? get() = matches.getOrNull(currentIndex)
    val counterLabel: String
        get() = if (matches.isEmpty()) "0/0" else "${currentIndex + 1}/${matches.size}"
}

data class ReplaceResult(
    val newText: String,
    val newSelectionStart: Int,
    val newSelectionEnd: Int,
    val replacedCount: Int,
    val nextSearchStartOffset: Int
)

object BufferSearchEngine {

    fun findMatches(
        text: String,
        query: String,
        caseSensitive: Boolean = false,
        wholeWord: Boolean = false
    ): List<SearchMatch> {
        if (query.isEmpty() || text.isEmpty()) return emptyList()

        val result = ArrayList<SearchMatch>()
        var searchFrom = 0
        val queryLen = query.length

        while (searchFrom <= text.length - queryLen) {
            val idx = text.indexOf(
                string = query,
                startIndex = searchFrom,
                ignoreCase = !caseSensitive
            )
            if (idx == -1) break

            val end = idx + queryLen
            if (!wholeWord || isWholeWordMatch(text, idx, end)) {
                result.add(SearchMatch(idx, end))
                searchFrom = end
            } else {
                searchFrom = idx + 1
            }
        }

        return result
    }

    fun nextIndex(currentIndex: Int, count: Int): Int {
        if (count <= 0) return -1
        return if (currentIndex < 0) 0 else (currentIndex + 1) % count
    }

    fun previousIndex(currentIndex: Int, count: Int): Int {
        if (count <= 0) return -1
        return if (currentIndex < 0) count - 1 else (currentIndex - 1 + count) % count
    }

    fun indexClosestToCursor(matches: List<SearchMatch>, cursor: Int): Int {
        if (matches.isEmpty()) return -1
        val idx = matches.indexOfFirst { it.start >= cursor }
        return if (idx >= 0) idx else 0
    }

    fun replaceOne(
        text: String,
        match: SearchMatch,
        replacement: String
    ): ReplaceResult {
        val safeStart = match.start.coerceIn(0, text.length)
        val safeEnd = match.end.coerceIn(safeStart, text.length)

        val updated = StringBuilder(text.length - (safeEnd - safeStart) + replacement.length)
            .append(text, 0, safeStart)
            .append(replacement)
            .append(text, safeEnd, text.length)
            .toString()

        val newCursor = safeStart + replacement.length
        return ReplaceResult(
            newText = updated,
            newSelectionStart = newCursor,
            newSelectionEnd = newCursor,
            replacedCount = 1,
            nextSearchStartOffset = newCursor
        )
    }

    fun replaceAll(
        text: String,
        matches: List<SearchMatch>,
        replacement: String
    ): ReplaceResult {
        if (matches.isEmpty()) {
            return ReplaceResult(
                newText = text,
                newSelectionStart = 0,
                newSelectionEnd = 0,
                replacedCount = 0,
                nextSearchStartOffset = 0
            )
        }

        val sb = StringBuilder(text)
        // Recorrer de atrás hacia adelante para no invalidar offsets previos
        val sorted = matches.sortedByDescending { it.start }
        for (m in sorted) {
            val start = m.start.coerceIn(0, sb.length)
            val end = m.end.coerceIn(start, sb.length)
            sb.replace(start, end, replacement)
        }

        val firstStart = matches.first().start.coerceIn(0, sb.length)
        val firstEnd = (firstStart + replacement.length).coerceIn(firstStart, sb.length)
        val updated = sb.toString()

        return ReplaceResult(
            newText = updated,
            newSelectionStart = firstStart,
            newSelectionEnd = firstEnd,
            replacedCount = sorted.size,
            nextSearchStartOffset = firstEnd
        )
    }

    private fun isWholeWordMatch(text: String, start: Int, end: Int): Boolean {
        val leftOk = start == 0 || !isWordChar(text[start - 1])
        val rightOk = end >= text.length || !isWordChar(text[end])
        return leftOk && rightOk
    }

    private fun isWordChar(c: Char): Boolean = c == '_' || c.isLetterOrDigit()
}
