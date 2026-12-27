package com.example.cppeditor.editor

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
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
    private data class SuggestionEntry(
        val label: String,
        val insertText: String,
        val detail: String? = null,
        val isHeader: Boolean = false,
        val replaceStart: Int,
        val replaceEnd: Int
    )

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

    private val mainHandler = Handler(Looper.getMainLooper())
    private var isDisposed = false
    private var currentEntries: List<SuggestionEntry> = emptyList()

    fun scheduleUpdate() {
        if (isDisposed || !editor.hasFocus()) return
        val editable = editor.text ?: return
        val selStart = editor.selectionStart.coerceIn(0, editable.length)
        val selEnd = editor.selectionEnd.coerceIn(0, editable.length)
        if (selStart != selEnd) {
            dismiss()
            return
        }

        val text = editable.toString()
        val lang = editor.getLanguageSupport()
        val lineStart = text.lastIndexOf('\n', selStart - 1) + 1
        val linePrefix = text.substring(lineStart, selStart)

        // Si estamos dentro de una cadena normal (no #include <...>), no sugerir símbolos
        val isIncludeLine = (lang.id == "cpp" || lang.id == "c") && linePrefix.contains("#include")
        if (!isIncludeLine && isInsideStringLiteral(linePrefix)) {
            dismiss()
            return
        }

        // 1) Modo #include <...> en C++ / C
        if (lang.id == "cpp" || lang.id == "c") {
            val incIdx = linePrefix.indexOf("#include")
            if (incIdx != -1) {
                val angleIdx = linePrefix.indexOf('<', incIdx)
                if (angleIdx != -1) {
                    val afterAngle = text.substring(lineStart + angleIdx + 1)
                    val closeAngleRel = afterAngle.indexOf('>')
                    val insideQuery = if (closeAngleRel == -1) afterAngle else afterAngle.substring(0, closeAngleRel)
                    if (!insideQuery.contains('\n')) {
                        val replaceStart = lineStart + angleIdx + 1
                        val replaceEnd = if (closeAngleRel == -1) {
                            text.length.coerceAtMost(selStart)
                        } else {
                            (lineStart + angleIdx + 1 + closeAngleRel).coerceAtLeast(selStart)
                        }
                        val query = insideQuery.trim()
                        val entries = lang.autocomplete.suggestions(text, selStart)
                            .filter { it.label.startsWith(query, ignoreCase = true) }
                            .distinctBy { it.label }
                            .map { item ->
                                SuggestionEntry(
                                    label = item.label,
                                    insertText = item.label,
                                    detail = item.detail ?: "header",
                                    isHeader = true,
                                    replaceStart = replaceStart,
                                    replaceEnd = replaceEnd
                                )
                            }
                        if (entries.isNotEmpty()) {
                            showEntries(entries, anchorOffset = selStart)
                            return
                        }
                    }
                }
            }
        }

        // 2) Rango completo del identificador bajo el cursor
        var start = selStart
        while (start > 0 && FallbackSymbolSupport.isIdentChar(text[start - 1])) {
            start--
        }
        var end = selStart
        while (end < text.length && FallbackSymbolSupport.isIdentChar(text[end])) {
            end++
        }

        var memberStart = selStart
        while (memberStart > lineStart && FallbackSymbolSupport.isIdentChar(text[memberStart - 1])) {
            memberStart--
        }
        val memberPrefix = text.substring(memberStart, selStart)

        val isMemberAccess =
            (memberStart >= lineStart + 1 && text[memberStart - 1] == '.') ||
                (memberStart >= lineStart + 2 && text[memberStart - 2] == '-' && text[memberStart - 1] == '>')

        val prefix = text.substring(start, selStart)
        val activePrefix = if (isMemberAccess) memberPrefix else prefix

        val providerItems = lang.autocomplete.suggestions(text, selStart)
        if (!isMemberAccess && prefix.length < 2 && providerItems.isEmpty()) {
            dismiss()
            return
        }

        val docEntries = if (!isMemberAccess && prefix.length >= 2) {
            extractIdentifiersOutsideStrings(text, prefix).map { word ->
                SuggestionEntry(
                    label = word,
                    insertText = word,
                    detail = "symbol",
                    isHeader = false,
                    replaceStart = start,
                    replaceEnd = end
                )
            }
        } else {
            emptyList()
        }

        val langEntries = providerItems.map { item ->
            val rStart = if (isMemberAccess) memberStart else start
            val rEnd = end
            SuggestionEntry(
                label = item.label,
                insertText = item.insertText ?: item.label,
                detail = item.detail,
                isHeader = false,
                replaceStart = rStart,
                replaceEnd = rEnd
            )
        }

        val merged = (langEntries + docEntries)
            .filter { entry ->
                entry.label.isNotBlank() &&
                    (isMemberAccess || entry.label != prefix) &&
                    (activePrefix.isEmpty() ||
                        entry.label.startsWith(activePrefix, ignoreCase = true) ||
                        entry.label.contains(activePrefix, ignoreCase = true))
            }
            .distinctBy { it.label to it.insertText }
            .sortedWith(
                compareBy<SuggestionEntry>(
                    { !it.label.startsWith(activePrefix, ignoreCase = false) },
                    { !it.label.startsWith(activePrefix, ignoreCase = true) },
                    { it.label.lowercase(Locale.ROOT) }
                )
            )
            .take(15)

        if (merged.isEmpty()) {
            dismiss()
            return
        }

        showEntries(merged, anchorOffset = selStart)
    }

    private fun isInsideStringLiteral(linePrefix: String): Boolean {
        var inSingle = false
        var inDouble = false
        var i = 0
        while (i < linePrefix.length) {
            val c = linePrefix[i]
            if (c == '\\' && i + 1 < linePrefix.length) {
                i += 2
                continue
            }
            if (c == '\'' && !inDouble) inSingle = !inSingle
            else if (c == '"' && !inSingle) inDouble = !inDouble
            i++
        }
        return inSingle || inDouble
    }

    private fun extractIdentifiersOutsideStrings(text: String, currentPrefix: String): Set<String> {
        val found = HashSet<String>()
        var i = 0
        val n = text.length
        var inSingle = false
        var inDouble = false
        var inLineComment = false
        var inBlockComment = false

        while (i < n) {
            val c = text[i]

            if (inLineComment) {
                if (c == '\n') inLineComment = false
                i++
                continue
            }
            if (inBlockComment) {
                if (c == '*' && i + 1 < n && text[i + 1] == '/') {
                    inBlockComment = false
                    i += 2
                    continue
                }
                i++
                continue
            }
            if (inSingle) {
                if (c == '\\' && i + 1 < n) { i += 2; continue }
                if (c == '\'') inSingle = false
                i++
                continue
            }
            if (inDouble) {
                if (c == '\\' && i + 1 < n) { i += 2; continue }
                if (c == '"') inDouble = false
                i++
                continue
            }

            if (c == '/' && i + 1 < n && text[i + 1] == '/') {
                inLineComment = true
                i += 2
                continue
            }
            if (c == '/' && i + 1 < n && text[i + 1] == '*') {
                inBlockComment = true
                i += 2
                continue
            }
            if (c == '#') {
                inLineComment = true
                i++
                continue
            }
            if (c == '\'') { inSingle = true; i++; continue }
            if (c == '"') { inDouble = true; i++; continue }

            if (FallbackSymbolSupport.isIdentChar(c)) {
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
        val verticalOffsetFromAnchorBottom = yInView - editor.height

        val density = context.resources.displayMetrics.density
        val maxX = (editor.width - popupWidth - (8 * density).toInt()).coerceAtLeast(0)
        val clampedX = xInView.coerceIn(0, maxX)

        return Pair(clampedX, verticalOffsetFromAnchorBottom)
    }

    private fun showEntries(entries: List<SuggestionEntry>, anchorOffset: Int) {
        if (isDisposed) return
        val snapshot = entries.toList()
        currentEntries = snapshot

        val labels = snapshot.map { entry ->
            if (entry.detail.isNullOrBlank()) entry.label else "${entry.label}  ·  ${entry.detail}"
        }

        val adapter = object : ArrayAdapter<String>(context, android.R.layout.simple_list_item_1, labels) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = super.getView(position, convertView, parent) as TextView
                view.setTextColor(Color.parseColor("#E6ECF5"))
                view.setBackgroundColor(Color.TRANSPARENT)
                view.textSize = 13f
                return view
            }
        }

        val density = context.resources.displayMetrics.density
        val popupWidth = (260 * density).toInt()
        val popupHeight = (snapshot.size.coerceAtMost(5) * 44 * density).toInt()
        val (offsetX, offsetY) = computeCursorOffsets(anchorOffset, popupWidth)

        popup.anchorView = editor
        popup.setAdapter(adapter)
        popup.width = popupWidth
        popup.height = popupHeight
        popup.horizontalOffset = offsetX
        popup.verticalOffset = offsetY
        popup.animationStyle = android.R.style.Animation_Toast

        popup.setOnItemClickListener { _, _, position, _ ->
            val chosen = currentEntries.getOrNull(position) ?: return@setOnItemClickListener
            mainHandler.removeCallbacksAndMessages(null)
            dismiss()
            if (chosen.isHeader) {
                editor.insertHeaderAutocomplete(chosen.insertText, chosen.replaceStart, chosen.replaceEnd)
            } else {
                editor.insertAutocomplete(chosen.insertText, chosen.replaceStart, chosen.replaceEnd)
            }
        }

        runCatching { popup.show() }
    }

    fun dismiss() {
        runCatching { if (popup.isShowing) popup.dismiss() }
    }

    fun cleanup() {
        isDisposed = true
        mainHandler.removeCallbacksAndMessages(null)
        currentEntries = emptyList()
        dismiss()
    }
}
