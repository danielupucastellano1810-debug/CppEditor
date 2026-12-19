package com.example.cppeditor

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView

/**
 * Autocompletado flotante para CppEditor.
 * - Sugerencias tras debounce desde EditorView.
 * - Palabras clave/std C++, cabeceras tras `#include <` y símbolos del archivo actual.
 * - Inserción limpia reemplazando solo el prefijo; sin bucles de TextWatcher.
 */
class EditorAutocomplete(private val editorView: EditorView) {

    data class Suggestion(val text: String, val kind: String)

    private var popup: PopupWindow? = null
    private var suggestions: List<Suggestion> = emptyList()
    private var prefixStart: Int = -1
    private var prefixEnd: Int = -1

    private val includeRegex = Regex("""#\s*include\s*<([^>\n]*)$""")

    private val headers = listOf(
        "iostream", "vector", "string", "algorithm", "cmath",
        "memory", "map", "set", "utility", "fstream"
    )

    private val defaultSuggestions: List<Suggestion> = listOf(
        Suggestion("int", "keyword"),
        Suggestion("void", "keyword"),
        Suggestion("return", "keyword"),
        Suggestion("for", "keyword"),
        Suggestion("while", "keyword"),
        Suggestion("if", "keyword"),
        Suggestion("else", "keyword"),
        Suggestion("class", "keyword"),
        Suggestion("struct", "keyword"),
        Suggestion("namespace", "keyword"),
        Suggestion("template", "keyword"),
        Suggestion("const", "keyword"),
        Suggestion("auto", "keyword"),
        Suggestion("bool", "keyword"),
        Suggestion("char", "keyword"),
        Suggestion("double", "keyword"),
        Suggestion("float", "keyword"),
        Suggestion("long", "keyword"),
        Suggestion("short", "keyword"),
        Suggestion("unsigned", "keyword"),
        Suggestion("static", "keyword"),
        Suggestion("virtual", "keyword"),
        Suggestion("override", "keyword"),
        Suggestion("new", "keyword"),
        Suggestion("delete", "keyword"),
        Suggestion("nullptr", "keyword"),
        Suggestion("true", "keyword"),
        Suggestion("false", "keyword"),
        Suggestion("std::cout", "std"),
        Suggestion("std::endl", "std"),
        Suggestion("std::string", "std"),
        Suggestion("std::vector", "std"),
        Suggestion("std::map", "std"),
        Suggestion("std::set", "std"),
        Suggestion("std::pair", "std"),
        Suggestion("std::shared_ptr", "std"),
        Suggestion("std::unique_ptr", "std")
    )

    fun refresh() {
        if (!editorView.isAttachedToWindow || !editorView.isFocused) {
            dismiss()
            return
        }
        val editable = editorView.text ?: run { dismiss(); return }
        val content = editable.toString()
        if (editorView.selectionStart != editorView.selectionEnd) {
            dismiss()
            return
        }
        val cursor = editorView.selectionStart.coerceIn(0, content.length)

        val beforeCursor = content.substring(0, cursor)
        val includeMatch = includeRegex.find(beforeCursor)
        val candidates: List<Suggestion>

        if (includeMatch != null) {
            val prefix = includeMatch.groupValues[1]
            prefixStart = cursor - prefix.length
            prefixEnd = cursor
            candidates = headers
                .filter { it.startsWith(prefix) }
                .map { Suggestion(it, "header") }
        } else {
            var start = cursor
            while (start > 0) {
                val c = content[start - 1]
                val isColonPair = c == ':' && (
                    (start < content.length && content[start] == ':') ||
                        (start >= 2 && content[start - 2] == ':')
                    )
                if (c.isLetterOrDigit() || c == '_' || isColonPair) {
                    start--
                } else break
            }
            val prefix = content.substring(start, cursor)
            if (prefix.isEmpty()) { dismiss(); return }
            val first = prefix[0]
            if (!(first.isLetter() || first == '_')) { dismiss(); return }

            prefixStart = start
            prefixEnd = cursor

            val symbols = extractFileSymbols(content)
            candidates = (defaultSuggestions + symbols)
                .filter { it.text.startsWith(prefix) && it.text != prefix }
                .distinctBy { it.text }
                .sortedWith(compareBy({ kindPriority(it.kind) }, { it.text.length }))
                .take(12)
        }

        if (candidates.isEmpty()) {
            dismiss()
            return
        }
        suggestions = candidates
        showPopup()
    }

    fun dismiss() {
        try {
            popup?.dismiss()
        } catch (_: Exception) {
        }
        popup = null
    }

    fun isShowing(): Boolean = popup?.isShowing == true

    private fun kindPriority(kind: String): Int = when (kind) {
        "header" -> 0
        "keyword" -> 1
        "std" -> 2
        "symbol" -> 3
        else -> 4
    }

    private fun colorFor(kind: String): Int = when (kind) {
        "keyword" -> Color.parseColor("#C586C0")
        "std" -> Color.parseColor("#569CD6")
        "header" -> Color.parseColor("#CE9178")
        else -> Color.parseColor("#4EC9B0")
    }

    private fun extractFileSymbols(content: String): List<Suggestion> {
        val names = LinkedHashSet<String>()

        CppCodeAnalyzer.listFunctionsAndIncludes(content).forEach {
            if (it.kind == "función") names.add(it.label)
        }

        Regex("""\b(?:struct|class|enum)\s+([A-Za-z_]\w*)""")
            .findAll(content)
            .forEach { names.add(it.groupValues[1]) }

        Regex("""\b(?:int|float|double|char|bool|auto|long|short|unsigned|size_t|std::\w+)\s+([A-Za-z_]\w*)\s*[=;,)]""")
            .findAll(content)
            .forEach { names.add(it.groupValues[1]) }

        return names
            .filter { CppCodeAnalyzer.isValidIdentifier(it) && !CppCodeAnalyzer.isKeyword(it) }
            .map { Suggestion(it, "symbol") }
    }

    private fun showPopup() {
        dismiss()
        val context = editorView.context
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.parseColor("#252526"))
            setPadding(dp(4), dp(2), dp(4), dp(2))
        }

        for (s in suggestions) {
            val tv = TextView(context).apply {
                text = s.text
                textSize = 12f
                setTextColor(colorFor(s.kind))
                setPadding(dp(8), dp(4), dp(8), dp(4))
                setOnClickListener { onSuggestionClicked(s) }
            }
            container.addView(tv)
        }

        val scroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(container)
        }

        val popup = PopupWindow(
            scroll,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            false
        ).apply {
            isOutsideTouchable = false
            isFocusable = false
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            elevation = dp(4).toFloat()
        }

        val location = IntArray(2)
        editorView.getLocationOnScreen(location)
        val layout = editorView.layout
        val cursor = editorView.selectionStart.coerceIn(0, editorView.text?.length ?: 0)

        val x = if (layout != null) {
            layout.getPrimaryHorizontal(cursor).toInt() +
                editorView.compoundPaddingLeft - editorView.scrollX
        } else dp(8)

        val y = if (layout != null) {
            val line = layout.getLineForOffset(cursor)
            layout.getLineBottom(line) + editorView.compoundPaddingTop - editorView.scrollY
        } else dp(24)

        try {
            popup.showAtLocation(
                editorView,
                Gravity.NO_GRAVITY,
                location[0] + x,
                location[1] + y
            )
            this.popup = popup
        } catch (_: Exception) {
            dismiss()
        }
    }

    private fun onSuggestionClicked(s: Suggestion) {
        val start = prefixStart
        val end = prefixEnd
        dismiss()
        if (start >= 0 && end >= start) {
            editorView.insertAutocomplete(s.text, start, end)
        }
    }

    private fun dp(value: Int): Int =
        (value * editorView.resources.displayMetrics.density).toInt()
}
