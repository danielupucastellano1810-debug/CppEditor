package com.example.cppeditor.editor

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.PopupWindow
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.cppeditor.EditorView
import com.example.cppeditor.language.FallbackSymbolSupport
import java.util.Locale
import kotlin.math.abs

class EditorAutocomplete(
    private val context: Context,
    private val editor: EditorView
) {
    private enum class EntryKind(
        val tag: String,
        val labelColor: Int,
        val detailColor: Int
    ) {
        HEADER("hdr", Color.parseColor("#34D399"), Color.parseColor("#6EE7B7")),
        KEYWORD("kw", Color.parseColor("#60A5FA"), Color.parseColor("#93C5FD")),
        FUNCTION("fn", Color.parseColor("#FACC15"), Color.parseColor("#FDE047")),
        SYMBOL("sym", Color.parseColor("#38BDF8"), Color.parseColor("#7DD3FC")),
        OTHER("item", Color.parseColor("#E6ECF5"), Color.parseColor("#94A3B8"))
    }

    private data class SuggestionEntry(
        val label: String,
        val insertText: String,
        val detail: String? = null,
        val isHeader: Boolean = false,
        val kind: EntryKind = EntryKind.OTHER,
        val replaceStart: Int,
        val replaceEnd: Int
    )

    private val density = context.resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val rowHeightPx = (44 * density).toInt()
    private val padH = (12 * density).toInt()

    private val recyclerView = RecyclerView(context).apply {
        layoutManager = LinearLayoutManager(context)
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
    }

    private val popup = PopupWindow(recyclerView, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, false).apply {
        isOutsideTouchable = true
        isFocusable = false
        setBackgroundDrawable(
            GradientDrawable().apply {
                setColor(Color.parseColor("#181C22"))
                setStroke((2 * density).toInt().coerceAtLeast(1), Color.parseColor("#2C333F"))
                cornerRadius = 8f * density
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

        // 1) Modo #include <...> en C++ / C
        if (lang.id == "cpp" || lang.id == "c") {
            val linePrefix = text.substring(lineStart, selStart)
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
                                val detailText = item.detail ?: "header"
                                SuggestionEntry(
                                    label = item.label,
                                    insertText = item.label,
                                    detail = detailText,
                                    isHeader = true,
                                    kind = EntryKind.HEADER,
                                    replaceStart = replaceStart,
                                    replaceEnd = replaceEnd
                                )
                            }
                        if (entries.isNotEmpty()) {
                            showEntries(entries, anchorOffset = selStart, highlightPrefix = query)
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
            extractIdentifiers(text, prefix).map { word ->
                SuggestionEntry(
                    label = word,
                    insertText = word,
                    detail = "symbol",
                    isHeader = false,
                    kind = EntryKind.SYMBOL,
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
            val insert = item.insertText ?: item.label
            SuggestionEntry(
                label = item.label,
                insertText = insert,
                detail = item.detail,
                isHeader = false,
                kind = classifyKind(item.label, insert, item.detail, isHeader = false),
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

        showEntries(merged, anchorOffset = selStart, highlightPrefix = activePrefix)
    }

    private fun classifyKind(
        label: String,
        insertText: String,
        detail: String?,
        isHeader: Boolean
    ): EntryKind {
        if (isHeader) return EntryKind.HEADER
        val d = detail?.lowercase(Locale.ROOT).orEmpty()
        return when {
            d.contains("header") || d.contains("include") -> EntryKind.HEADER
            d.contains("keyword") || d.contains("kw") || d.contains("type") -> EntryKind.KEYWORD
            d.contains("func") || d.contains("method") || insertText.contains('(') || label.endsWith("()") -> EntryKind.FUNCTION
            d.contains("symbol") || d.contains("var") || d.contains("field") || d.contains("param") -> EntryKind.SYMBOL
            else -> EntryKind.OTHER
        }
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
        val verticalOffsetFromAnchorBottom = yInView - editor.height

        val maxX = (editor.width - popupWidth - (8 * density).toInt()).coerceAtLeast(0)
        val clampedX = xInView.coerceIn(0, maxX)

        return Pair(clampedX, verticalOffsetFromAnchorBottom)
    }

    private fun buildStyledLabel(entry: SuggestionEntry, highlightPrefix: String): SpannableString {
        val detailText = entry.detail?.takeIf { it.isNotBlank() } ?: entry.kind.tag
        val suffix = "  ·  $detailText"
        val full = entry.label + suffix
        val span = SpannableString(full)

        val labelEnd = entry.label.length
        span.setSpan(
            ForegroundColorSpan(entry.kind.labelColor),
            0,
            labelEnd,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )

        if (highlightPrefix.isNotEmpty()) {
            val matchIdx = entry.label.indexOf(highlightPrefix, ignoreCase = true)
            if (matchIdx >= 0) {
                val matchEnd = (matchIdx + highlightPrefix.length).coerceAtMost(labelEnd)
                span.setSpan(
                    StyleSpan(Typeface.BOLD),
                    matchIdx,
                    matchEnd,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }

        span.setSpan(
            ForegroundColorSpan(Color.parseColor("#64748B")),
            labelEnd,
            labelEnd + 5,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        span.setSpan(
            ForegroundColorSpan(entry.kind.detailColor),
            labelEnd + 5,
            full.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )

        return span
    }

    private fun applySuggestion(chosen: SuggestionEntry) {
        mainHandler.removeCallbacksAndMessages(null)
        dismiss()
        if (chosen.isHeader) {
            editor.insertHeaderAutocomplete(chosen.insertText, chosen.replaceStart, chosen.replaceEnd)
        } else {
            editor.insertAutocomplete(chosen.insertText, chosen.replaceStart, chosen.replaceEnd)
        }
    }

    private fun showEntries(
        entries: List<SuggestionEntry>,
        anchorOffset: Int,
        highlightPrefix: String
    ) {
        if (isDisposed) return
        val snapshot = entries.toList()
        currentEntries = snapshot

        val styledItems = snapshot.map { buildStyledLabel(it, highlightPrefix) }
        val popupWidth = (260 * density).toInt()
        val popupHeight = (snapshot.size.coerceAtMost(5) * rowHeightPx)
        val (offsetX, offsetY) = computeCursorOffsets(anchorOffset, popupWidth)

        recyclerView.adapter = SuggestionAdapter(
            items = styledItems,
            onItemClick = { position ->
                val chosen = currentEntries.getOrNull(position) ?: return@SuggestionAdapter
                applySuggestion(chosen)
            }
        )

        popup.width = popupWidth
        popup.height = popupHeight

        runCatching {
            if (popup.isShowing) {
                popup.update(editor, offsetX, offsetY, popupWidth, popupHeight)
            } else {
                popup.showAsDropDown(editor, offsetX, offsetY, Gravity.TOP or Gravity.START)
            }
        }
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

    private inner class SuggestionAdapter(
        private val items: List<SpannableString>,
        private val onItemClick: (Int) -> Unit
    ) : RecyclerView.Adapter<SuggestionAdapter.VH>() {

        inner class VH(
            val scrollView: HorizontalScrollView,
            val labelView: TextView
        ) : RecyclerView.ViewHolder(scrollView)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val labelView = TextView(context).apply {
                setSingleLine(true)
                maxLines = 1
                ellipsize = null
                typeface = Typeface.MONOSPACE
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(padH, 0, padH, 0)
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    rowHeightPx
                )
            }
            val scrollView = HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = true
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
                isFillViewport = false
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    rowHeightPx
                )
                addView(labelView)
            }
            return VH(scrollView, labelView)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            holder.labelView.text = items[position]
            holder.scrollView.scrollTo(0, 0)
            holder.scrollView.setBackgroundColor(Color.TRANSPARENT)

            var downX = 0f
            var downY = 0f
            var moved = false

            holder.scrollView.setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = event.x
                        downY = event.y
                        moved = false
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                        v.setBackgroundColor(Color.parseColor("#264F78"))
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (abs(event.x - downX) > touchSlop || abs(event.y - downY) > touchSlop) {
                            moved = true
                        }
                        if (abs(event.x - downX) > abs(event.y - downY)) {
                            recyclerView.requestDisallowInterceptTouchEvent(true)
                        }
                    }
                    MotionEvent.ACTION_UP -> {
                        v.setBackgroundColor(Color.TRANSPARENT)
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                        val pos = holder.bindingAdapterPosition
                        if (!moved && pos != RecyclerView.NO_POSITION) {
                            onItemClick(pos)
                            return@setOnTouchListener true
                        }
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        v.setBackgroundColor(Color.TRANSPARENT)
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                    }
                }
                false
            }
        }

        override fun getItemCount(): Int = items.size
    }
}
