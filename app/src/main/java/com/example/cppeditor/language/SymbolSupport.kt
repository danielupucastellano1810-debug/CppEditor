package com.example.cppeditor.language

data class SymbolOccurrence(
    val start: Int,
    val end: Int,
    val line: Int
)

data class NavSymbolItem(
    val label: String,
    val line: Int,
    val kind: String
)

data class RenameOutcome(
    val text: String,
    val replacements: Int
)

interface SymbolSupport {
    fun identifierAt(text: String, offset: Int): String? =
        FallbackSymbolSupport.identifierAt(text, offset)

    fun selectedOrIdentifierAt(text: String, selStart: Int, selEnd: Int): String? =
        FallbackSymbolSupport.selectedOrIdentifierAt(text, selStart, selEnd)

    fun findOccurrences(text: String, name: String): List<SymbolOccurrence> =
        FallbackSymbolSupport.findOccurrences(text, name)

    fun listOutline(text: String): List<NavSymbolItem> = emptyList()

    fun renameSymbol(text: String, oldName: String, newName: String): RenameOutcome =
        FallbackSymbolSupport.renameSymbol(text, oldName, newName)
}

object FallbackSymbolSupport : SymbolSupport {
    fun isIdentChar(c: Char): Boolean = c == '_' || c.isLetterOrDigit()

    override fun identifierAt(text: String, offset: Int): String? {
        if (text.isEmpty()) return null
        val pos = offset.coerceIn(0, text.length)
        var start = pos
        while (start > 0 && isIdentChar(text[start - 1])) start--
        var end = pos
        while (end < text.length && isIdentChar(text[end])) end++
        return if (start < end) text.substring(start, end) else null
    }

    override fun selectedOrIdentifierAt(text: String, selStart: Int, selEnd: Int): String? {
        val s = selStart.coerceIn(0, text.length)
        val e = selEnd.coerceIn(s, text.length)
        if (e > s) {
            val selected = text.substring(s, e).trim()
            if (selected.isNotEmpty() && selected.all { isIdentChar(it) }) return selected
        }
        return identifierAt(text, s)
    }

    override fun findOccurrences(text: String, name: String): List<SymbolOccurrence> {
        if (name.isEmpty()) return emptyList()
        val results = ArrayList<SymbolOccurrence>()
        var line = 1
        var i = 0
        while (i < text.length) {
            if (text[i] == '\n') {
                line++
                i++
                continue
            }
            if (isIdentChar(text[i])) {
                val start = i
                while (i < text.length && isIdentChar(text[i])) i++
                if (i - start == name.length && text.regionMatches(start, name, 0, name.length)) {
                    results.add(SymbolOccurrence(start, i, line))
                }
            } else {
                i++
            }
        }
        return results
    }

    override fun renameSymbol(text: String, oldName: String, newName: String): RenameOutcome {
        if (oldName.isEmpty() || newName.isEmpty() || oldName == newName) {
            return RenameOutcome(text, 0)
        }
        if (!newName.first().let { it == '_' || it.isLetter() } || !newName.all { isIdentChar(it) }) {
            return RenameOutcome(text, -1)
        }
        val matches = findOccurrences(text, oldName)
        if (matches.isEmpty()) return RenameOutcome(text, 0)

        val sb = StringBuilder(text.length + matches.size * (newName.length - oldName.length).coerceAtLeast(0))
        var cursor = 0
        for (m in matches) {
            sb.append(text, cursor, m.start)
            sb.append(newName)
            cursor = m.end
        }
        sb.append(text, cursor, text.length)
        return RenameOutcome(sb.toString(), matches.size)
    }
}
