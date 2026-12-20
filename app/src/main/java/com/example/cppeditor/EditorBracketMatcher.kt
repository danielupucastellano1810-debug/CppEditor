package com.example.cppeditor

import android.graphics.Color
import android.text.Editable
import android.text.Spanned
import android.text.style.BackgroundColorSpan

class EditorBracketMatcher {
    private val bracketMatchBgColor = Color.parseColor("#2B4C7E")

    var openOffset: Int = -1
        private set
    var closeOffset: Int = -1
        private set

    fun findPairNear(content: String, cursor: Int): Pair<Int, Int> {
        val n = content.length
        if (n == 0) {
            openOffset = -1
            closeOffset = -1
            return -1 to -1
        }
        val candidates = intArrayOf(cursor, cursor - 1)
        for (idx in candidates) {
            if (idx < 0 || idx >= n) continue
            val c = content[idx]
            if (c !in BRACKETS) continue
            val match = findMatching(content, idx)
            if (match >= 0) {
                val pair = if (idx < match) idx to match else match to idx
                openOffset = pair.first
                closeOffset = pair.second
                return pair
            }
        }
        openOffset = -1
        closeOffset = -1
        return -1 to -1
    }

    fun applySpans(
        editable: Editable,
        setSuppressWatcher: (Boolean) -> Unit,
        isCurrentGeneration: () -> Boolean
    ) {
        setSuppressWatcher(true)
        try {
            for (span in editable.getSpans(0, editable.length, BracketMatchSpan::class.java)) {
                editable.removeSpan(span)
            }
            if (!isCurrentGeneration()) return
            val len = editable.length
            if (openOffset in 0 until len) {
                editable.setSpan(
                    BracketMatchSpan(bracketMatchBgColor),
                    openOffset,
                    (openOffset + 1).coerceAtMost(len),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
            if (closeOffset in 0 until len && closeOffset != openOffset) {
                editable.setSpan(
                    BracketMatchSpan(bracketMatchBgColor),
                    closeOffset,
                    (closeOffset + 1).coerceAtMost(len),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        } finally {
            setSuppressWatcher(false)
        }
    }

    fun clear(editable: Editable?, setSuppressWatcher: (Boolean) -> Unit) {
        openOffset = -1
        closeOffset = -1
        if (editable == null) return
        setSuppressWatcher(true)
        try {
            for (span in editable.getSpans(0, editable.length, BracketMatchSpan::class.java)) {
                editable.removeSpan(span)
            }
        } finally {
            setSuppressWatcher(false)
        }
    }

    private fun findMatching(content: String, offset: Int): Int {
        val openChar: Char
        val closeChar: Char
        val forward: Boolean
        when (content[offset]) {
            '(' -> { openChar = '('; closeChar = ')'; forward = true }
            ')' -> { openChar = '('; closeChar = ')'; forward = false }
            '[' -> { openChar = '['; closeChar = ']'; forward = true }
            ']' -> { openChar = '['; closeChar = ']'; forward = false }
            '{' -> { openChar = '{'; closeChar = '}'; forward = true }
            '}' -> { openChar = '{'; closeChar = '}'; forward = false }
            else -> return -1
        }
        var depth = 0
        var i = offset
        val n = content.length
        while (i in 0 until n) {
            val ch = content[i]
            if (forward) {
                if (ch == openChar) depth++
                else if (ch == closeChar && --depth == 0) return i
                i++
            } else {
                if (ch == closeChar) depth++
                else if (ch == openChar && --depth == 0) return i
                i--
            }
        }
        return -1
    }

    private class BracketMatchSpan(color: Int) : BackgroundColorSpan(color)

    companion object {
        private val BRACKETS = charArrayOf('(', ')', '[', ']', '{', '}')
    }
}
