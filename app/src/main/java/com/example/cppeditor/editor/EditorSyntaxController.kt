package com.example.cppeditor.editor

import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.widget.EditText
import com.example.cppeditor.language.LanguageSupport
import com.example.cppeditor.language.PlainTextLanguage
import com.example.cppeditor.language.SyntaxSpan
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max
import kotlin.math.min

class EditorSyntaxController(
    private val editText: EditText,
    private val setSuppressWatcher: (Boolean) -> Unit,
    private val isDisposed: () -> Boolean,
    private val postWhileActive: (Long, () -> Unit) -> Unit,
    private val onAfterSpansApplied: ((Editable) -> Unit)? = null
) {
    private val handler = Handler(Looper.getMainLooper())
    private val executorLock = Any()
    private var executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val generation = AtomicInteger(0)
    private var pendingRunnable: Runnable? = null

    private var languageSupport: LanguageSupport = PlainTextLanguage
    private var lastLanguageId: String = PlainTextLanguage.id
    private var lastHighlightedText: String? = null
    private var lastRangeKey: Long = Long.MIN_VALUE

    fun setLanguageSupport(support: LanguageSupport, reschedule: Boolean = true) {
        if (languageSupport.id == support.id && languageSupport === support) return
        languageSupport = support
        invalidateCache()
        if (reschedule && !isDisposed()) {
            schedule(0L)
        }
    }

    fun schedule(delayMs: Long = 90L) {
        if (isDisposed()) return
        pendingRunnable?.let { handler.removeCallbacks(it) }
        val r = Runnable { applyAsync() }
        pendingRunnable = r
        handler.postDelayed(r, delayMs)
    }

    fun onAttached() {
        if (isDisposed()) return
        synchronized(executorLock) {
            if (executor.isShutdown || executor.isTerminated) {
                executor = Executors.newSingleThreadExecutor()
            }
        }
    }

    fun invalidateCache() {
        lastHighlightedText = null
        lastRangeKey = Long.MIN_VALUE
    }

    fun cleanup() {
        generation.incrementAndGet()
        pendingRunnable?.let { handler.removeCallbacks(it) }
        pendingRunnable = null
        handler.removeCallbacksAndMessages(null)
        invalidateCache()
        synchronized(executorLock) {
            if (!executor.isShutdown) executor.shutdownNow()
        }
    }

    private fun applyAsync() {
        if (isDisposed()) return
        val editable = editText.text ?: return
        val snapshot = editable.toString()
        val activeLang = languageSupport
        val gen = generation.incrementAndGet()
        onAttached()

        val exec = synchronized(executorLock) { executor }
        if (exec.isShutdown) return

        if (snapshot.length > LARGE_FILE_THRESHOLD) {
            val layout = editText.layout ?: return
            val lineCount = layout.lineCount
            if (lineCount <= 0) return

            val firstVisible = layout.getLineForVertical(max(0, editText.scrollY))
            val lastVisible = layout.getLineForVertical(
                min(layout.height, editText.scrollY + editText.height)
            )
            val startLine = max(0, firstVisible - VISIBLE_MARGIN_LINES)
            val endLine = min(lineCount - 1, lastVisible + VISIBLE_MARGIN_LINES)
            val startOffset = layout.getLineStart(startLine).coerceIn(0, snapshot.length)
            val endOffset = layout.getLineEnd(endLine).coerceIn(startOffset, snapshot.length)

            val rangeKey = (startOffset.toLong() shl 32) xor (endOffset.toLong() and 0xFFFFFFFFL)
            if (snapshot == lastHighlightedText && rangeKey == lastRangeKey && activeLang.id == lastLanguageId) {
                return
            }

            val contextStart = max(0, startOffset - CONTEXT_LOOKBACK_CHARS)
            val slice = snapshot.substring(contextStart, endOffset)
            val trimOffset = startOffset - contextStart

            exec.execute {
                val spans = activeLang.highlighter.computeSpans(slice)
                postWhileActive(0L) {
                    if (isDisposed() || gen != generation.get()) return@postWhileActive
                    val current = editText.text ?: return@postWhileActive
                    if (current.toString() != snapshot) return@postWhileActive
                    applyRange(current, spans, contextStart, trimOffset, startOffset, endOffset)
                    lastHighlightedText = snapshot
                    lastRangeKey = rangeKey
                    lastLanguageId = activeLang.id
                }
            }
        } else {
            if (snapshot == lastHighlightedText && activeLang.id == lastLanguageId) return

            exec.execute {
                val spans = activeLang.highlighter.computeSpans(snapshot)
                postWhileActive(0L) {
                    if (isDisposed() || gen != generation.get()) return@postWhileActive
                    val current = editText.text ?: return@postWhileActive
                    if (current.toString() != snapshot) return@postWhileActive
                    applyAll(current, spans)
                    lastHighlightedText = snapshot
                    lastRangeKey = Long.MIN_VALUE
                    lastLanguageId = activeLang.id
                }
            }
        }
    }

    private fun applyAll(editable: Editable, spans: List<SyntaxSpan>) {
        setSuppressWatcher(true)
        try {
            val len = editable.length
            for (span in editable.getSpans(0, len, SyntaxColorSpan::class.java)) {
                editable.removeSpan(span)
            }
            for (s in spans) {
                val start = s.start.coerceIn(0, len)
                val end = s.end.coerceIn(start, len)
                if (start < end) {
                    editable.setSpan(
                        SyntaxColorSpan(s.color),
                        start,
                        end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
            }
        } finally {
            setSuppressWatcher(false)
        }
        onAfterSpansApplied?.invoke(editable)
    }

    private fun applyRange(
        editable: Editable,
        spans: List<SyntaxSpan>,
        sliceBaseOffset: Int,
        trimOffset: Int,
        rangeStart: Int,
        rangeEnd: Int
    ) {
        setSuppressWatcher(true)
        try {
            val len = editable.length
            val safeStart = rangeStart.coerceIn(0, len)
            val safeEnd = rangeEnd.coerceIn(safeStart, len)
            for (span in editable.getSpans(safeStart, safeEnd, SyntaxColorSpan::class.java)) {
                editable.removeSpan(span)
            }
            for (s in spans) {
                val absStart = (s.start + sliceBaseOffset).coerceIn(safeStart, safeEnd)
                val absEnd = (s.end + sliceBaseOffset).coerceIn(absStart, safeEnd)
                if (absStart < absEnd && s.end >= trimOffset) {
                    editable.setSpan(
                        SyntaxColorSpan(s.color),
                        absStart,
                        absEnd,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
            }
        } finally {
            setSuppressWatcher(false)
        }
        onAfterSpansApplied?.invoke(editable)
    }

    private class SyntaxColorSpan(color: Int) : ForegroundColorSpan(color)

    companion object {
        private const val LARGE_FILE_THRESHOLD = 50_000
        private const val VISIBLE_MARGIN_LINES = 30
        private const val CONTEXT_LOOKBACK_CHARS = 512
    }
}
