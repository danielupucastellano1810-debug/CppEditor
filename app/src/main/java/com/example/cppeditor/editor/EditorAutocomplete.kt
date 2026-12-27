package com.example.cppeditor.editor

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.ListPopupWindow
import android.widget.TextView
import com.example.cppeditor.EditorView
import com.example.cppeditor.language.FallbackSymbolSupport
import java.util.Locale

class EditorAutocomplete(
    private val context: Context,
    private val editor: EditorView
) {
    private val popup = ListPopupWindow(context).apply {
        isModal = false
        anchorView = editor
        setBackgroundDrawable(
            GradientDrawable().apply {
                setColor(Color.parseColor("#181C22"))
                setStroke(2, Color.parseColor("#2C333F"))
                cornerRadius = 8f
            }
        )
    }

    private var isDisposed = false
    private var currentPrefixStart = 0
    private var currentPrefixEnd = 0
    private var isHeaderMode = false

    private val cppHeaders = listOf(
        "iostream", "vector", "string", "algorithm", "cmath",
        "map", "set", "unordered_map", "unordered_set", "utility",
        "memory", "fstream", "sstream", "iomanip", "array", "queue", "stack"
    )

    fun scheduleUpdate() {
        if (isDisposed || !editor.hasFocus()) return
        val editable = editor.text ?: return
        val cursor = editor.selectionStart.coerceIn(0, editable.length)
        if (cursor != editor.selectionEnd) {
            dismiss()
            return
        }

        val text = editable.toString()
        val lang = editor.getLanguageSupport()

        // Modo #include <...> solo en C++
        if (lang.id == "cpp") {
            val lineStart = text.lastIndexOf('\n', cursor - 1) + 1
            val linePrefix = text.substring(lineStart, cursor)
            val incIdx = linePrefix.indexOf("#include")
            if (incIdx != -1) {
                val angleIdx = linePrefix.indexOf('<', incIdx)
                if (angleIdx != -1 && !linePrefix.substring(angleIdx + 1).contains('>')) {
                    val query = linePrefix.substring(angleIdx + 1).trim()
                    val matches = cppHeaders.filter {
                        query.isEmpty() || it.startsWith(query, ignoreCase = true)
                    }
                    if (matches.isNotEmpty()) {
                        isHeaderMode = true
                        currentPrefixStart = lineStart + angleIdx + 1
                        currentPrefixEnd = cursor
                        showSuggestions(matches)
                        return
                    }
                }
            }
        }

        // Prefijo de identificador
        var start = cursor
        while (start > 0 && FallbackSymbolSupport.isIdentChar(text[start - 1])) {
            start--
        }
        if (cursor - start < 2) {
            dismiss()
            return
        }

        val prefix = text.substring(start, cursor)
        val docIdentifiers: List<String> = extractIdentifiers(text, prefix).toList()
        val langSuggestions: List<String> = lang.autocomplete
            .suggestions(text, cursor)
            .map { item -> item.label }

        val candidates: List<String> = (langSuggestions + docIdentifiers)
            .filter { candidate ->
                candidate != prefix && candidate.startsWith(prefix, ignoreCase = true)
            }
            .distinct()
            .sortedWith(
                compareBy<String>(
                    { candidate -> !candidate.startsWith(prefix) },
                    { candidate -> candidate.lowercase(Locale.ROOT) }
                )
            )
            .take(15)

        if (candidates.isEmpty()) {
            dismiss()
            return
        }

        isHeaderMode = false
        currentPrefixStart = start
        currentPrefixEnd = cursor
        showSuggestions(candidates)
    }

    private fun extractIdentifiers(text: String, currentPrefix: String): Set<String> {
        val found = HashSet<String>()
        var i = 0
        val n = text.length
        while (i < n) {
            if (FallbackSymbolSupport.isIdentChar(text[i])) {
                val start = i
                while (i < n && FallbackSymbolSupport.isIdentChar(text[i])) i++
                if (i - start in 2..48) {
                    val word = text.substring(start, i)
                    if (word != currentPrefix && !word.first().isDigit()) {
                        found.add(word)
                    }
                }
            } else {
                i++
            }
        }
        return found
    }

    private fun computeCursorOffsets(cursorOffset: Int, popupWidth: Int): Pair<Int, Int> {
        val layout = editor.layout ?: return Pair(editor.paddingLeft, 0)
        val safePos = cursorOffset.coerceIn(0, editor.text?.length ?: 0)
        val line = layout.getLineForOffset(safePos)

        val xInLayout = layout.getPrimaryHorizontal(safePos)
        val lineBottomInLayout = layout.getLineBottom(line)

        val xInView = (editor.compoundPaddingLeft + xInLayout - editor.scrollX).toInt()
        val yInView = (editor.compoundPaddingTop + lineBottomInLayout - editor.scrollY).toInt()

        // ListPopupWindow mide verticalOffset relativo a la parte inferior de anchorView
        val verticalOffsetFromAnchorBottom = yInView - editor.height

        val density = context.resources.displayMetrics.density
        val maxX = (editor.width - popupWidth - (8 * density).toInt()).coerceAtLeast(0)
        val clampedX = xInView.coerceIn(0, maxX)

        return Pair(clampedX, verticalOffsetFromAnchorBottom)
    }

    private fun showSuggestions(items: List<String>) {
        if (isDisposed) return
        val adapter = object : ArrayAdapter<String>(context, android.R.layout.simple_list_item_1, items) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = super.getView(position, convertView, parent) as TextView
                view.setTextColor(Color.parseColor("#E6ECF5"))
                view.setBackgroundColor(Color.TRANSPARENT)
                return view
            }
        }

        val density = context.resources.displayMetrics.density
        val popupWidth = (220 * density).toInt()
        val popupHeight = (items.size.coerceAtMost(5) * 44 * density).toInt()
        val (offsetX, offsetY) = computeCursorOffsets(currentPrefixEnd, popupWidth)

        popup.anchorView = editor
        popup.setAdapter(adapter)
        popup.width = popupWidth
        popup.height = popupHeight
        popup.horizontalOffset = offsetX
        popup.verticalOffset = offsetY
        popup.animationStyle = android.R.style.Animation_Toast

        popup.setOnItemClickListener { _, _, position, _ ->
            val chosen = items.getOrNull(position) ?: return@setOnItemClickListener
            if (isHeaderMode) {
                editor.insertHeaderAutocomplete(chosen, currentPrefixStart, currentPrefixEnd)
            } else {
                editor.insertAutocomplete(chosen, currentPrefixStart, currentPrefixEnd)
            }
        }

        runCatching { popup.show() }
    }

    fun dismiss() {
        runCatching { if (popup.isShowing) popup.dismiss() }
    }

    fun cleanup() {
        isDisposed = true
        dismiss()
    }
}
