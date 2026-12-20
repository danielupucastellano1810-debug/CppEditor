package com.example.cppeditor

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListPopupWindow
import android.widget.TextView
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

class EditorAutocomplete(
    private val context: Context,
    private val editor: EditText
) {

    data class Item(
        val insertText: String,
        val label: String,
        val detail: String
    )

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingRunnable: Runnable? = null
    private val requestGeneration = AtomicInteger(0)
    private val items = ArrayList<Item>()

    private val popup = ListPopupWindow(context).apply {
        anchorView = editor
        width = dp(280)
        height = ViewGroup.LayoutParams.WRAP_CONTENT
        setBackgroundDrawable(
            GradientDrawable().apply {
                setColor(Color.parseColor("#181C22"))
                cornerRadius = dp(6).toFloat()
                setStroke(dp(1), Color.parseColor("#2E3746"))
            }
        )
        isModal = false
        inputMethodMode = ListPopupWindow.INPUT_METHOD_NEEDED
        setAnimationStyle(0)
    }

    private val adapter = object : ArrayAdapter<Item>(context, 0, items) {
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val item = getItem(position)!!
            val row = (convertView as? LinearLayout) ?: createRowView()

            val badge = row.getChildAt(0) as TextView
            val title = row.getChildAt(1) as TextView
            val detail = row.getChildAt(2) as TextView

            val (tag, badgeColor) = badgeFor(item.detail)
            badge.text = tag
            badge.setTextColor(badgeColor)

            title.text = item.label
            detail.text = compactDetail(item.detail)

            row.setBackgroundColor(
                if (position == 0) Color.parseColor("#243142") else Color.TRANSPARENT
            )
            return row
        }
    }

    init {
        popup.setAdapter(adapter)
        popup.setOnItemClickListener { _, _, position, _ ->
            if (position in items.indices) {
                applySuggestion(items[position])
                dismiss()
            }
        }
    }

    fun scheduleUpdate() {
        pendingRunnable?.let { mainHandler.removeCallbacks(it) }
        val gen = requestGeneration.incrementAndGet()
        val r = Runnable { querySuggestions(gen) }
        pendingRunnable = r
        mainHandler.postDelayed(r, 90L)
    }

    fun dismiss() {
        requestGeneration.incrementAndGet()
        pendingRunnable?.let { mainHandler.removeCallbacks(it) }
        if (popup.isShowing) popup.dismiss()
    }

    fun cleanup() {
        dismiss()
        mainHandler.removeCallbacksAndMessages(null)
        executor.shutdownNow()
    }

    private fun querySuggestions(gen: Int) {
        if (gen != requestGeneration.get()) return
        val text = editor.text?.toString().orEmpty()
        val cursor = editor.selectionStart.coerceIn(0, text.length)
        if (cursor == 0 || !editor.hasFocus() || editor.windowToken == null) {
            mainHandler.post { if (gen == requestGeneration.get()) dismiss() }
            return
        }

        val external = WorkspaceSymbolIndex.symbols().toTypedArray()
        executor.execute {
            if (gen != requestGeneration.get()) return@execute

            val raw = runCatching {
                NativeBridge.nativeSuggestWithExternal(text, cursor, external)
            }.getOrNull()

            val parsed = ArrayList<Item>()
            if (raw != null) {
                for (entry in raw) {
                    val parts = entry.split("|", limit = 3)
                    if (parts.isNotEmpty() && parts[0].isNotBlank()) {
                        parsed.add(
                            Item(
                                insertText = parts[0],
                                label = parts.getOrElse(1) { parts[0] },
                                detail = parts.getOrElse(2) { "" }
                            )
                        )
                    }
                }
            }

            mainHandler.post {
                if (gen != requestGeneration.get()) return@post
                val currentText = editor.text?.toString().orEmpty()
                val currentCursor = editor.selectionStart.coerceIn(0, currentText.length)
                if (currentCursor != cursor || currentText != text) return@post

                items.clear()
                items.addAll(parsed.take(12))
                adapter.notifyDataSetChanged()
                if (items.isEmpty()) {
                    dismiss()
                } else {
                    showAtCursor(currentCursor)
                }
            }
        }
    }

    private fun showAtCursor(cursor: Int) {
        if (editor.width <= 0 || editor.height <= 0 || editor.windowToken == null) return
        val rowH = dp(32)
        val visibleRows = items.size.coerceAtMost(6)
        val popupWidth = dp(280).coerceAtMost((editor.width - dp(16)).coerceAtLeast(dp(180)))
        val popupHeight = (visibleRows * rowH) + dp(8)

        val newX = computeHorizontalOffset(cursor, popupWidth)
        val newY = computeVerticalOffset(cursor, popupHeight)

        val positionChanged = popup.horizontalOffset != newX || popup.verticalOffset != newY
        if (popup.isShowing && (popup.width != popupWidth || popup.height != popupHeight || positionChanged)) {
            popup.dismiss()
        }

        popup.width = popupWidth
        popup.height = popupHeight
        popup.horizontalOffset = newX
        popup.verticalOffset = newY

        if (!popup.isShowing) {
            popup.show()
        }
    }

    private fun createRowView(): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(32)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(32)
            )
            setPadding(dp(8), dp(2), dp(8), dp(2))

            val badge = TextView(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(32), ViewGroup.LayoutParams.WRAP_CONTENT)
                textSize = 10f
                typeface = Typeface.MONOSPACE
                maxLines = 1
            }

            val title = TextView(context).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                textSize = 12.5f
                typeface = Typeface.MONOSPACE
                setTextColor(Color.parseColor("#E6ECF5"))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }

            val detail = TextView(context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
                textSize = 10.5f
                typeface = Typeface.MONOSPACE
                setTextColor(Color.parseColor("#8A99AE"))
                maxLines = 1
                setPadding(dp(8), 0, 0, 0)
            }

            addView(badge)
            addView(title)
            addView(detail)
        }
    }

    private fun badgeFor(detail: String): Pair<String, Int> {
        val d = detail.lowercase()
        return when {
            d.startsWith("keyword") -> "kw" to Color.parseColor("#E06C75")
            d.startsWith("var ") -> "var" to Color.parseColor("#E5C07B")
            d.startsWith("method") || "func" in d || "()" in d -> "fn" to Color.parseColor("#61AFEF")
            "container" in d || "type" in d || "stream" in d || "manip" in d -> "std" to Color.parseColor("#56B6C2")
            "workspace" in d -> "ws" to Color.parseColor("#D19A66")
            else -> "sym" to Color.parseColor("#C678DD")
        }
    }

    private fun compactDetail(detail: String): String {
        return detail
            .removePrefix("keyword")
            .removePrefix("method ")
            .replace("container ", "")
            .replace("stream ", "")
            .replace("func ", "")
            .replace("type ", "")
            .replace("manip ", "")
            .trim()
    }

    private fun applySuggestion(item: Item) {
        val editable = editor.text ?: return
        val cursor = editor.selectionStart.coerceIn(0, editable.length)
        val before = editable.subSequence(0, cursor).toString()

        var start = cursor
        while (start > 0 && (before[start - 1].isLetterOrDigit() || before[start - 1] == '_')) {
            start--
        }

        val prefixBeforeToken = before.substring(0, start)
        if (item.insertText.startsWith("std::") && prefixBeforeToken.endsWith("std::")) {
            start -= 5
        }

        editable.replace(start, cursor, item.insertText)
    }

    private fun computeHorizontalOffset(cursor: Int, popupWidth: Int): Int {
        val layout = editor.layout ?: return editor.paddingLeft
        val xInEditor = editor.paddingLeft + layout.getPrimaryHorizontal(cursor) - editor.scrollX
        val maxOffset = (editor.width - popupWidth - dp(8)).coerceAtLeast(0)
        return xInEditor.roundToInt().coerceIn(0, maxOffset)
    }

    private fun computeVerticalOffset(cursor: Int, popupHeight: Int): Int {
        val layout = editor.layout ?: return dp(2)
        val line = layout.getLineForOffset(cursor.coerceIn(0, editor.text?.length ?: 0))
        val lineTopInEditor = editor.paddingTop + layout.getLineTop(line) - editor.scrollY
        val lineBottomInEditor = editor.paddingTop + layout.getLineBottom(line) - editor.scrollY

        val offsetBelow = (lineBottomInEditor - editor.height) + dp(2)
        val spaceBelow = editor.height - lineBottomInEditor

        return if (spaceBelow < popupHeight && lineTopInEditor > popupHeight) {
            (lineTopInEditor - editor.height) - popupHeight - dp(4)
        } else {
            offsetBelow
        }
    }

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).roundToInt()
}
