package com.example.cppeditor

import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.widget.EditText
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

class EditorSyntaxController(
    private val editText: EditText,
    private val setSuppressWatcher: (Boolean) -> Unit,
    private val isDisposed: () -> Boolean,
    private val postWhileActive: (Long, () -> Unit) -> Unit
) {
    private val handler = Handler(Looper.getMainLooper())
    private var executor: ExecutorService = Executors.newSingleThreadExecutor()
    private var generation = 0
    private var pendingRunnable: Runnable? = null

    fun schedule(delayMs: Long = 120L) {
        if (isDisposed()) return
        pendingRunnable?.let { handler.removeCallbacks(it) }
        val r = Runnable { applyAsync() }
        pendingRunnable = r
        handler.postDelayed(r, delayMs)
    }

    fun onAttached() {
        if (!isDisposed() && executor.isShutdown) {
            executor = Executors.newSingleThreadExecutor()
        }
    }

    fun cleanup() {
        generation++
        pendingRunnable?.let { handler.removeCallbacks(it) }
        pendingRunnable = null
        handler.removeCallbacksAndMessages(null)
        if (!executor.isShutdown) executor.shutdownNow()
    }

    private fun applyAsync() {
        if (isDisposed()) return
        val editable = editText.text ?: return
        val snapshot = editable.toString()
        val gen = ++generation
        onAttached()

        if (snapshot.length > LARGE_FILE_THRESHOLD) {
            val layout = editText.layout ?: return
            val firstVisible = layout.getLineForVertical(max(0, editText.scrollY))
            val lastVisible = layout.getLineForVertical(min(layout.height, editText.scrollY + editText.height))
            val startLine = max(0, firstVisible - VISIBLE_MARGIN_LINES)
            val endLine = min(layout.lineCount - 1, lastVisible + VISIBLE_MARGIN_LINES)
            val startOffset = layout.getLineStart(startLine).coerceIn(0, snapshot.length)
            val endOffset = layout.getLineEnd(endLine).coerceIn(startOffset, snapshot.length)
            val slice = snapshot.substring(startOffset, endOffset)

            executor.execute {
                val spans = CppSyntaxHighlighter.computeSpans(slice)
                postWhileActive(0L) {
                    if (gen != generation) return@postWhileActive
                    val current = editText.text ?: return@postWhileActive
                    if (current.length != snapshot.length) return@postWhileActive
                    applyRange(current, spans, startOffset, endOffset)
                }
            }
        } else {
            executor.execute {
                val spans = CppSyntaxHighlighter.computeSpans(snapshot)
                postWhileActive(0L) {
                    if (gen != generation) return@postWhileActive
                    val current = editText.text ?: return@postWhileActive
                    if (current.length != snapshot.length) return@postWhileActive
                    applyAll(current, spans)
                }
            }
        }
    }

    private fun applyAll(editable: Editable, spans: List<CppSyntaxHighlighter.SyntaxSpan>) {
        setSuppressWatcher(true)
        try {
            for (span in editable.getSpans(0, editable.length, CppColorSpan::class.java)) {
                editable.removeSpan(span)
            }
            val len = editable.length
            for (s in spans) {
                val start = s.start.coerceIn(0, len)
                val end = s.end.coerceIn(start, len)
                if (start < end) {
                    editable.setSpan(CppColorSpan(s.color), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
        } finally {
            setSuppressWatcher(false)
        }
    }

    private fun applyRange(
        editable: Editable,
        spans: List<CppSyntaxHighlighter.SyntaxSpan>,
        baseOffset: Int,
        endOffset: Int
    ) {
        setSuppressWatcher(true)
        try {
            for (span in editable.getSpans(baseOffset, endOffset, CppColorSpan::class.java)) {
                editable.removeSpan(span)
            }
            val len = editable.length
            for (s in spans) {
                val start = (s.start + baseOffset).coerceIn(0, len)
                val end = (s.end + baseOffset).coerceIn(start, len)
                if (start < end) {
                    editable.setSpan(CppColorSpan(s.color), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
        } finally {
            setSuppressWatcher(false)
        }
    }

    private class CppColorSpan(color: Int) : ForegroundColorSpan(color)

    companion object {
        private const val LARGE_FILE_THRESHOLD = 50_000
        private const val VISIBLE_MARGIN_LINES = 30
    }
}
