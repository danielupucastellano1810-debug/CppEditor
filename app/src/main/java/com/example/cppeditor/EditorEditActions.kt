package com.example.cppeditor

import android.text.Editable
import kotlin.math.max
import kotlin.math.min

object EditorEditActions {
    fun handleAutoIndentAndPairs(
        s: Editable,
        cursor: Int,
        setSelection: (Int) -> Unit,
        setSuppressWatcher: (Boolean) -> Unit
    ) {
        if (cursor <= 0 || cursor > s.length) return
        val inserted = s[cursor - 1]

        // 1) Auto-indentación al presionar Enter
        if (inserted == '\n') {
            val prevLineStart = if (cursor - 2 >= 0) s.lastIndexOf('\n', cursor - 2) + 1 else 0
            val indentBuilder = StringBuilder()
            var k = prevLineStart
            while (k < cursor - 1 && (s[k] == ' ' || s[k] == '\t')) {
                indentBuilder.append(s[k])
                k++
            }
            val indent = indentBuilder.toString()
            val prevLineContent = s.substring(prevLineStart, (cursor - 1).coerceAtLeast(prevLineStart)).trimEnd()
            val prevChar = prevLineContent.lastOrNull()
            val nextChar = if (cursor < s.length) s[cursor] else null

            val isColonBlockEntry = prevChar == ':' && !prevLineContent.endsWith("::")
            val shouldIndentInside = prevChar == '{' || isColonBlockEntry

            setSuppressWatcher(true)
            try {
                if (shouldIndentInside) {
                    val innerIndent = "$indent    "
                    if (prevChar == '{' && nextChar == '}') {
                        s.insert(cursor, "$innerIndent\n$indent")
                    } else {
                        s.insert(cursor, innerIndent)
                    }
                    setSelection(cursor + innerIndent.length)
                } else if (indent.isNotEmpty()) {
                    s.insert(cursor, indent)
                    setSelection(cursor + indent.length)
                }
            } finally {
                setSuppressWatcher(false)
            }
            return
        }

        // 2) Espacio legible automático tras ':' en case / default / public / private / protected
        if (inserted == ':') {
            val lineStart = if (cursor - 1 > 0) s.lastIndexOf('\n', cursor - 2) + 1 else 0
            val beforeColon = s.substring(lineStart, (cursor - 1).coerceAtLeast(lineStart)).trim()

            val isLabelOrCase =
                beforeColon == "default" ||
                    beforeColon == "public" ||
                    beforeColon == "private" ||
                    beforeColon == "protected" ||
                    beforeColon.startsWith("case ")

            val nextChar = if (cursor < s.length) s[cursor] else null
            if (isLabelOrCase && nextChar != ' ' && nextChar != ':') {
                setSuppressWatcher(true)
                try {
                    s.insert(cursor, " ")
                    setSelection(cursor + 1)
                } finally {
                    setSuppressWatcher(false)
                }
            }
            return
        }

        // 3) Saltar carácter de cierre si ya está adelante
        val isCloseChar = inserted == '}' || inserted == ')' || inserted == ']' ||
            inserted == '"' || inserted == '\''
        if (isCloseChar && cursor < s.length && s[cursor] == inserted) {
            setSuppressWatcher(true)
            try {
                s.delete(cursor - 1, cursor)
                setSelection(cursor)
            } finally {
                setSuppressWatcher(false)
            }
            return
        }

        // 4) Auto-cierre de pares
        val closing = when (inserted) {
            '{' -> '}'
            '(' -> ')'
            '[' -> ']'
            '"' -> '"'
            '\'' -> '\''
            else -> null
        } ?: return

        val nextChar = if (cursor < s.length) s[cursor] else null
        val shouldAutoClose = nextChar == null || nextChar.isWhitespace() ||
            nextChar == '}' || nextChar == ')' || nextChar == ']' ||
            nextChar == ';' || nextChar == ','
        if (shouldAutoClose) {
            setSuppressWatcher(true)
            try {
                s.insert(cursor, closing.toString())
                setSelection(cursor)
            } finally {
                setSuppressWatcher(false)
            }
        }
    }

    fun snippet(snippetId: String, indent: String): Pair<String, Int>? = when (snippetId.lowercase()) {
        "main" -> {
            val block = "int main() {\n$indent    \n$indent    return 0;\n$indent}"
            block to "int main() {\n$indent    ".length
        }
        "cout" -> "std::cout << \"\" << std::endl;" to "std::cout << \"".length
        "for" -> {
            val block = "for (int i = 0; i < n; ++i) {\n$indent    \n$indent}"
            block to "for (int i = 0; i < n; ++i) {\n$indent    ".length
        }
        "if" -> {
            val block = "if () {\n$indent    \n$indent}"
            block to "if (".length
        }
        "include" -> "#include <>" to "#include <".length
        else -> null
    }

    fun duplicateLine(current: String, cursor: Int): Pair<String, Int>? {
        if (current.isEmpty()) return null
        val c = cursor.coerceIn(0, current.length)
        val lineStart = if (c == 0) 0 else current.lastIndexOf('\n', c - 1) + 1
        val lineEnd = current.indexOf('\n', c).let { if (it == -1) current.length else it }
        val lineText = current.substring(lineStart, lineEnd)
        val updated = current.substring(0, lineEnd) + "\n" + lineText + current.substring(lineEnd)
        return updated to (lineEnd + 1 + (c - lineStart))
    }

    fun moveLine(current: String, cursor: Int, direction: Int): Pair<String, Int>? {
        if (current.isEmpty()) return null
        val lines = current.split('\n').toMutableList()
        val c = cursor.coerceIn(0, current.length)

        var lineIdx = 0
        var acc = 0
        for (i in lines.indices) {
            val end = acc + lines[i].length
            if (c <= end || i == lines.lastIndex) {
                lineIdx = i
                break
            }
            acc = end + 1
        }
        val targetIdx = lineIdx + direction
        if (targetIdx !in lines.indices) return null

        val offsetInLine = (c - acc).coerceIn(0, lines[lineIdx].length)
        val temp = lines[lineIdx]
        lines[lineIdx] = lines[targetIdx]
        lines[targetIdx] = temp

        val updated = lines.joinToString("\n")
        var newCursor = 0
        for (i in 0 until targetIdx) newCursor += lines[i].length + 1
        newCursor += offsetInLine.coerceIn(0, lines[targetIdx].length)
        return updated to newCursor
    }

    fun toggleComment(current: String, selStart: Int, selEnd: Int): Triple<String, Int, Int> {
        val start = min(selStart, selEnd).coerceIn(0, current.length)
        val end = max(selStart, selEnd).coerceIn(start, current.length)

        val lineStart = if (start == 0) 0 else current.lastIndexOf('\n', start - 1) + 1
        val lineEnd = current.indexOf('\n', end).let { if (it == -1) current.length else it }
        val block = current.substring(lineStart, lineEnd)
        val lines = block.split('\n')
        val nonEmpty = lines.filter { it.isNotBlank() }
        val allCommented = nonEmpty.isNotEmpty() && nonEmpty.all { it.trimStart().startsWith("//") }

        val newLines = lines.map { line ->
            if (line.isBlank()) line
            else if (allCommented) {
                val idx = line.indexOf("//")
                if (idx >= 0) line.removeRange(idx, idx + 2) else line
            } else {
                val indentLen = line.takeWhile { it == ' ' || it == '\t' }.length
                line.substring(0, indentLen) + "// " + line.substring(indentLen)
            }
        }
        val newBlock = newLines.joinToString("\n")
        val updated = current.substring(0, lineStart) + newBlock + current.substring(lineEnd)
        val delta = newBlock.length - block.length
        return Triple(
            updated,
            (start + delta).coerceIn(0, updated.length),
            (end + delta).coerceIn(0, updated.length)
        )
    }
}
