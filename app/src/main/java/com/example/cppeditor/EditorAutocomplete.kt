package com.example.cppeditor

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ListPopupWindow
import android.widget.TextView
import java.util.concurrent.Executors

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
    private val items = ArrayList<Item>()

    private val popup = ListPopupWindow(context).apply {
        anchorView = editor
        width = ViewGroup.LayoutParams.WRAP_CONTENT
        height = ViewGroup.LayoutParams.WRAP_CONTENT
        setBackgroundDrawable(ColorDrawable(Color.parseColor("#1E1F22")))
        isModal = false
    }

    private val adapter = object : ArrayAdapter<Item>(context, 0, items) {
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: LayoutInflater.from(context)
                .inflate(android.R.layout.simple_list_item_2, parent, false)
            val item = getItem(position)!!
            val title = view.findViewById<TextView>(android.R.id.text1)
            val sub = view.findViewById<TextView>(android.R.id.text2)
            title.text = item.label
            title.setTextColor(Color.parseColor("#E6E8EC"))
            sub.text = item.detail
            sub.setTextColor(Color.parseColor("#9AA4B2"))
            return view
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
        val r = Runnable { querySuggestions() }
        pendingRunnable = r
        mainHandler.postDelayed(r, 100L)
    }

    fun dismiss() {
        pendingRunnable?.let { mainHandler.removeCallbacks(it) }
        if (popup.isShowing) popup.dismiss()
    }

    fun cleanup() {
        dismiss()
        mainHandler.removeCallbacksAndMessages(null)
        executor.shutdownNow()
    }

    private fun querySuggestions() {
        val text = editor.text?.toString().orEmpty()
        val cursor = editor.selectionStart.coerceIn(0, text.length)
        if (cursor == 0) {
            mainHandler.post { dismiss() }
            return
        }

        val external = WorkspaceSymbolIndex.symbols().toTypedArray()
        executor.execute {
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
                items.clear()
                items.addAll(parsed)
                adapter.notifyDataSetChanged()
                if (items.isEmpty()) {
                    dismiss()
                } else {
                    popup.horizontalOffset = estimateCursorXOffset(text, cursor)
                    popup.show()
                }
            }
        }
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

    private fun estimateCursorXOffset(text: String, cursor: Int): Int {
        val lineStart = text.lastIndexOf('\n', (cursor - 1).coerceAtLeast(0))
            .let { if (it == -1) 0 else it + 1 }
        val linePrefix = text.substring(lineStart, cursor)
        val measured = editor.paint.measureText(linePrefix).toInt()
        return measured.coerceIn(0, (editor.width - 240).coerceAtLeast(0))
    }
}
