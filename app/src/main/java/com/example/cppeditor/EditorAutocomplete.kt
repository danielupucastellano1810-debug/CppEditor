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
 * Autocompletado contextual:
 * - Símbolos del archivo actual (funciones, tipos, variables, #define) + palabras base.
 * - Sin duplicados y con caché por contenido para no re-escanear sin cambios.
 * - Prioridad: exacto > prefijo (incluye ::sufijo) > contains > fuzzy.
 * - Guard de comentarios/cadenas; respeta #include < y snippets.
 */
class EditorAutocomplete(private val editorView: EditorView) {

    data class Suggestion(
        val text: String,
        val kind: String,
        val snippetId: String? = null
    ) {
        val categoryLabel: String
            get() = when (kind) {
                "keyword" -> "kw"
                "std" -> "std"
                "header" -> "hdr"
                "function" -> "fn"
                "type" -> "type"
                "variable" -> "var"
                "snippet" -> "snip"
                else -> "?"
            }
        val categoryColor: Int
            get() = when (kind) {
                "keyword" -> 0xFFC586C0.toInt()
                "std" -> 0xFF569CD6.toInt()
                "header" -> 0xFFCE9178.toInt()
                "function" -> 0xFF4EC9B0.toInt()
                "type" -> 0xFF4EC9B0.toInt()
                "variable" -> 0xFF9CDCFE.toInt()
                "snippet" -> 0xFFDCDCAA.toInt()
                else -> 0xFFCCCCCC.toInt()
            }
    }

    private var popup: PopupWindow? = null
    private var suggestions: List<Suggestion> = emptyList()
    private var prefixStart: Int = -1
    private var prefixEnd: Int = -1

    private var symbolsCacheContent: String? = null
    private var symbolsCache: List<Suggestion> = emptyList()

    private val includeRegex = Regex("""#\s*include\s*<([^>\n]*)$""")

    private val headers = listOf(
        "iostream", "vector", "string", "algorithm", "cmath",
        "memory", "map", "set", "utility", "fstream", "cstdio",
        "cstdlib", "cstring", "cstdint", "thread", "mutex", "chrono"
    )

    private val keywords = listOf(
        "int", "void", "return", "for", "while", "if", "else",
        "class", "struct", "namespace", "template", "const", "auto",
        "bool", "char", "double", "float", "long", "short",
        "unsigned", "static", "virtual", "override", "new", "delete",
        "nullptr", "true", "false", "break", "continue", "switch",
        "case", "default", "public", "private", "protected", "using",
        "typedef", "enum", "union", "extern", "inline", "volatile",
        "mutable", "constexpr", "noexcept", "final"
    )

    private val stdItems = listOf(
        "std::cout", "std::cin", "std::cerr", "std::endl",
        "std::string", "std::vector", "std::map", "std::set",
        "std::pair", "std::shared_ptr", "std::unique_ptr",
        "std::make_shared", "std::make_unique"
    )

    private val snippetItems = listOf(
        Suggestion("main", "snippet", "main"),
        Suggestion("for", "snippet", "for"),
        Suggestion("if", "snippet", "if"),
        Suggestion("cout", "snippet", "cout"),
        Suggestion("include", "snippet", "include")
    )

    private val defaultSuggestions: List<Suggestion> by lazy {
        buildList {
            keywords.forEach { add(Suggestion(it, "keyword")) }
            stdItems.forEach { add(Suggestion(it, "std")) }
            snippetItems.forEach { add(it) }
        }
    }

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

        if (isInsideCommentOrString(content, cursor)) {
            dismiss()
            return
        }

        val beforeCursor = content.substring(0, cursor)
        val includeMatch = includeRegex.find(beforeCursor)
        val candidates: List<Suggestion>

        if (includeMatch != null) {
            val prefix = includeMatch.groupValues[1]
            prefixStart = cursor - prefix.length
            prefixEnd = cursor
            candidates = headers
                .filter { it.startsWith(prefix, ignoreCase = true) }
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

            val symbols = extractFileSymbolsCached(content)
            val pool = defaultSuggestions + symbols

            candidates = pool
                .map { it to matchScore(it, prefix) }
                .filter { (s, score) -> score >= 0 && (s.text != prefix || s.snippetId != null) }
                .sortedWith(
                    compareBy(
                        { it.second },
                        { kindPriority(it.first.kind) },
                        { it.first.text.length }
                    )
                )
                .map { it.first }
                .distinctBy { it.text }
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
        "function" -> 0
        "variable" -> 1
        "type" -> 2
        "keyword" -> 3
        "std" -> 4
        "header" -> 5
        "snippet" -> 6
        else -> 7
    }

    private fun matchScore(s: Suggestion, prefix: String): Int {
        if (prefix.isEmpty()) return 0
        val text = s.text
        if (text == prefix) return if (s.snippetId != null) 0 else -1
        if (text.startsWith(prefix, ignoreCase = true)) return 1
        val idx = text.lastIndexOf("::")
        if (idx >= 0 && idx + 2 <= text.length &&
            text.substring(idx + 2).startsWith(prefix, ignoreCase = true)
        ) {
            return 1
        }
        if (text.contains(prefix, ignoreCase = true)) return 2
        val t = text.lowercase()
        val p = prefix.lowercase()
        var pi = 0
        for (c in t) {
            if (pi < p.length && c == p[pi]) pi++
        }
        if (pi == p.length) return 3
        return -1
    }

    private fun extractFileSymbolsCached(content: String): List<Suggestion> {
        if (symbolsCacheContent == content) return symbolsCache
        val fresh = extractFileSymbols(content)
        symbolsCacheContent = content
        symbolsCache = fresh
        return fresh
    }

    private fun extractFileSymbols(content: String): List<Suggestion> {
        val source = if (content.length > 20000) content.substring(0, 20000) else content
        val names = LinkedHashMap<String, String>()

        Regex("""\b([A-Za-z_]\w*)\s*\(""").findAll(source).forEach { m ->
            val name = m.groupValues[1]
            if (!CppCodeAnalyzer.isKeyword(name)) {
                names.putIfAbsent(name, "function")
            }
        }
        Regex("""\b(?:struct|class|enum|namespace|union)\s+([A-Za-z_]\w*)""").findAll(source).forEach {
            names.putIfAbsent(it.groupValues[1], "type")
        }
        Regex("""^\s*#\s*define\s+([A-Za-z_]\w*)""", RegexOption.MULTILINE).findAll(source).forEach {
            names.putIfAbsent(it.groupValues[1], "variable")
        }
        Regex("""\b(?:int|float|double|char|bool|auto|long|short|unsigned|signed|size_t|std::\w+)\s+([A-Za-z_]\w*)\s*(?:=|;|,|\))""").findAll(source).forEach {
            names.putIfAbsent(it.groupValues[1], "variable")
        }

        return names.entries
            .filter { CppCodeAnalyzer.isValidIdentifier(it.key) && !CppCodeAnalyzer.isKeyword(it.key) }
            .map { Suggestion(it.key, it.value) }
    }

    private fun isInsideCommentOrString(content: String, cursor: Int): Boolean {
        val n = cursor.coerceIn(0, content.length)
        var inLineComment = false
        var inBlockComment = false
        var inString = false
        var inChar = false

        var i = 0
        while (i < n) {
            val c = content[i]
            if (inLineComment) {
                if (c == '\n') inLineComment = false
                i++
                continue
            }
            if (inBlockComment) {
                if (c == '*' && i + 1 < n && content[i + 1] == '/') {
                    inBlockComment = false
                    i += 2
                    continue
                }
                i++
                continue
            }
            if (inString) {
                if (c == '\\' && i + 1 < n) { i += 2; continue }
                if (c == '"') inString = false
                i++
                continue
            }
            if (inChar) {
                if (c == '\\' && i + 1 < n) { i += 2; continue }
                if (c == '\'') inChar = false
                i++
                continue
            }
            if (c == '/' && i + 1 < n) {
                if (content[i + 1] == '/') { inLineComment = true; i += 2; continue }
                if (content[i + 1] == '*') { inBlockComment = true; i += 2; continue }
            }
            if (c == '"') { inString = true; i++; continue }
            if (c == '\'') { inChar = true; i++; continue }
            i++
        }
        return inLineComment || inBlockComment || inString || inChar
    }

    private fun showPopup() {
        dismiss()
        val context = editorView.context
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.parseColor("#23272E"))
            setPadding(dp(4), dp(2), dp(4), dp(2))
        }

        for (s in suggestions) {
            val item = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(6), dp(4), dp(6), dp(4))
                setBackgroundColor(Color.parseColor("#2C313A"))
                setOnClickListener { onSuggestionClicked(s) }
            }
            val badge = TextView(context).apply {
                text = s.categoryLabel
                textSize = 9f
                setTextColor(s.categoryColor)
                setPadding(dp(3), dp(1), dp(3), dp(1))
                setBackgroundColor(Color.parseColor("#353B45"))
            }
            item.addView(badge)
            val tv = TextView(context).apply {
                text = s.text
                textSize = 13f
                setTextColor(Color.parseColor("#E6E6E6"))
                setPadding(dp(5), 0, 0, 0)
            }
            item.addView(tv)
            item.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(dp(2), 0, dp(2), 0)
            }
            row.addView(item)
        }

        val scroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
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
            when {
                s.kind == "header" -> editorView.insertHeaderAutocomplete(s.text, start, end)
                s.snippetId != null -> editorView.insertSnippetInRange(s.snippetId, start, end)
                else -> editorView.insertAutocomplete(s.text, start, end)
            }
        }
    }

    private fun dp(value: Int): Int =
        (value * editorView.resources.displayMetrics.density).toInt()
}
