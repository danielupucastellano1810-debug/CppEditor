package com.example.cppeditor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.util.AttributeSet
import android.util.TypedValue
import android.view.KeyEvent
import androidx.appcompat.widget.AppCompatEditText
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

/**
 * Editor de código oscuro estilo VS Code:
 * - Gutter izquierdo con números de línea fijo al hacer scroll horizontal.
 * - Resaltado de sintaxis C++ con debounce y cálculo fuera del hilo de UI.
 * - Guías de indentación (cada 4 espacios/tab) con resaltado sutil del bloque activo.
 * - Auto-indentación al pulsar Enter y auto-cierre básico de {, (, [, ", '.
 * - Historial ligero de Undo/Redo por snapshots.
 */
class EditorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = android.R.attr.editTextStyle
) : AppCompatEditText(context, attrs, defStyleAttr) {

    var onDocumentModified: (() -> Unit)? = null

    private var suppressWatcher = false
    private var lastKnownTextLength = 0
    private var lastInsertedChar: Char? = null

    // Historial Undo/Redo
    private data class HistoryState(val text: String, val selection: Int)
    private val undoStack = ArrayList<HistoryState>()
    private val redoStack = ArrayList<HistoryState>()
    private var lastSnapshot: String = ""
    private var lastSnapshotSelection: Int = 0
    private var selectionBeforeChange: Int = 0
    private val maxHistorySize = 100

    // Colores VS Code Dark+
    private val editorBgColor = Color.parseColor("#1E1E1E")
    private val activeLineColor = Color.parseColor("#252526")
    private val gutterBgColor = Color.parseColor("#1E1E1E")
    private val gutterBorderColor = Color.parseColor("#2D2D2D")
    private val guideColor = Color.parseColor("#2E2E2E")
    private val activeGuideColor = Color.parseColor("#4D4D4D")

    private val lineNumberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#858585")
        textSize = spToPx(12f)
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.RIGHT
    }

    private val activeLineNumberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#C6C6C6")
        textSize = spToPx(12f)
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.RIGHT
    }

    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = dpToPx(1f)
        style = Paint.Style.STROKE
    }

    private val gutterBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = gutterBorderColor
        strokeWidth = dpToPx(1f)
    }

    private val activeLineFillPaint = Paint().apply {
        color = activeLineColor
        style = Paint.Style.FILL
    }

    private val lineNumberRect = Rect()
    private var lineNumberWidth: Int = dpToPx(40f).toInt()
    private var spaceWidth = 10f

    private val highlightHandler = Handler(Looper.getMainLooper())
    private val highlightExecutor = Executors.newSingleThreadExecutor()
    private var highlightGeneration = 0
    private var highlightRunnable: Runnable? = null

    init {
        setBackgroundColor(editorBgColor)
        setTextColor(Color.parseColor("#D4D4D4"))
        setHintTextColor(Color.parseColor("#666666"))
        highlightColor = Color.parseColor("#264F78")
        typeface = Typeface.MONOSPACE
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        isVerticalScrollBarEnabled = true
        isHorizontalScrollBarEnabled = true

        inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS

        updateMetrics()
        updateGutterWidth()

        lastSnapshot = text?.toString() ?: ""
        lastSnapshotSelection = selectionStart.coerceAtLeast(0)
        lastKnownTextLength = text?.length ?: 0

        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
                if (suppressWatcher) return
                val len = s?.length ?: 0
                lastKnownTextLength = len
                selectionBeforeChange = selectionStart.coerceIn(0, len)
            }

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (suppressWatcher) return
                lastInsertedChar = if (count == 1 && s != null && start in 0 until s.length) {
                    s[start]
                } else {
                    null
                }
            }

            override fun afterTextChanged(s: Editable?) {
                if (suppressWatcher || s == null) return

                val currentLen = s.length
                val singleInsert = currentLen == lastKnownTextLength + 1 && lastInsertedChar != null

                if (singleInsert) {
                    handleAutoIndentAndPairs(s)
                }

                val currentText = s.toString()
                if (currentText != lastSnapshot) {
                    pushUndoState(HistoryState(lastSnapshot, selectionBeforeChange.coerceIn(0, lastSnapshot.length)))
                    redoStack.clear()
                    lastSnapshot = currentText
                    lastSnapshotSelection = selectionStart.coerceIn(0, currentText.length)
                }

                lastKnownTextLength = s.length
                onDocumentModified?.invoke()
                scheduleSyntaxHighlight()
                post { updateGutterWidth() }
            }
        })

        isSaveEnabled = false
    }

    private fun handleAutoIndentAndPairs(s: Editable) {
        val cursor = selectionStart.coerceIn(0, s.length)
        if (cursor <= 0) return
        val inserted = s[cursor - 1]

        // 1) Auto-indentación al pulsar Enter
        if (inserted == '\n') {
            val searchStart = cursor - 2
            val prevLineStart = if (searchStart >= 0) s.lastIndexOf('\n', searchStart) + 1 else 0

            val indentBuilder = StringBuilder()
            var k = prevLineStart
            while (k < cursor - 1 && (s[k] == ' ' || s[k] == '\t')) {
                indentBuilder.append(s[k])
                k++
            }
            val indent = indentBuilder.toString()
            val prevChar = if (cursor >= 2) s[cursor - 2] else null
            val nextChar = if (cursor < s.length) s[cursor] else null

            suppressWatcher = true
            try {
                if (prevChar == '{') {
                    val innerIndent = indent + "    "
                    if (nextChar == '}') {
                        s.insert(cursor, "$innerIndent\n$indent")
                        setSelection(cursor + innerIndent.length)
                    } else {
                        s.insert(cursor, innerIndent)
                        setSelection(cursor + innerIndent.length)
                    }
                } else if (indent.isNotEmpty()) {
                    s.insert(cursor, indent)
                    setSelection(cursor + indent.length)
                }
            } finally {
                suppressWatcher = false
            }
            return
        }

        // 2) Auto-cierre de pares
        val closing = when (inserted) {
            '{' -> '}'
            '(' -> ')'
            '[' -> ']'
            '"' -> '"'
            '\'' -> '\''
            else -> null
        }

        if (closing != null) {
            val nextChar = if (cursor < s.length) s[cursor] else null
            val shouldAutoClose = when (inserted) {
                '{', '(', '[' -> nextChar == null || nextChar.isWhitespace() ||
                        nextChar == '}' || nextChar == ')' || nextChar == ']' ||
                        nextChar == ';' || nextChar == ','
                '"', '\'' -> nextChar == null || nextChar.isWhitespace() ||
                        nextChar == ')' || nextChar == ']' || nextChar == '}' ||
                        nextChar == ';' || nextChar == ','
                else -> false
            }
            if (shouldAutoClose) {
                suppressWatcher = true
                try {
                    s.insert(cursor, closing.toString())
                    setSelection(cursor)
                } finally {
                    suppressWatcher = false
                }
            }
        } else if (inserted == '}' || inserted == ')' || inserted == ']') {
            // Saltar sobre el cierre existente
            val nextChar = if (cursor < s.length) s[cursor] else null
            if (nextChar == inserted) {
                suppressWatcher = true
                try {
                    s.delete(cursor - 1, cursor)
                    setSelection(cursor - 1)
                } finally {
                    suppressWatcher = false
                }
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        // Borrado inteligente de pares vacíos { }, ( ), [ ], "", ''
        if (keyCode == KeyEvent.KEYCODE_DEL && event?.action == KeyEvent.ACTION_DOWN) {
            val editable = text
            if (editable != null) {
                val start = selectionStart
                val end = selectionEnd
                if (start == end && start > 0 && start < editable.length) {
                    val prev = editable[start - 1]
                    val next = editable[start]
                    val isPair = (prev == '{' && next == '}') ||
                            (prev == '(' && next == ')') ||
                            (prev == '[' && next == ']') ||
                            (prev == '"' && next == '"') ||
                            (prev == '\'' && next == '\'')
                    if (isPair) {
                        editable.delete(start - 1, start + 1)
                        setSelection(start - 1)
                        return true
                    }
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    // ---------------- API pública compatible ----------------

    fun syncToNative() {
        text?.toString()?.let { NativeBridge.setText(it) }
    }

    fun syncFromNative() {
        suppressWatcher = true
        try {
            setText(NativeBridge.getText())
            lastSnapshot = text?.toString() ?: ""
            lastSnapshotSelection = selectionStart.coerceIn(0, lastSnapshot.length)
            lastKnownTextLength = lastSnapshot.length
        } finally {
            suppressWatcher = false
        }
        resetUndoHistory()
    }

    fun resetUndoHistory() {
        undoStack.clear()
        redoStack.clear()
        lastSnapshot = text?.toString() ?: ""
        lastSnapshotSelection = selectionStart.coerceIn(0, lastSnapshot.length)
        selectionBeforeChange = lastSnapshotSelection
        lastKnownTextLength = lastSnapshot.length
    }

    fun canUndo(): Boolean = undoStack.isNotEmpty()

    fun canRedo(): Boolean = redoStack.isNotEmpty()

    fun undo() {
        if (undoStack.isEmpty()) return
        val currentText = text?.toString() ?: ""
        val currentSelection = selectionStart.coerceIn(0, currentText.length)
        val previous = undoStack.removeAt(undoStack.size - 1)
        redoStack.add(HistoryState(currentText, currentSelection))
        if (redoStack.size > maxHistorySize) redoStack.removeAt(0)
        restoreHistoryState(previous)
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        val currentText = text?.toString() ?: ""
        val currentSelection = selectionStart.coerceIn(0, currentText.length)
        val next = redoStack.removeAt(redoStack.size - 1)
        undoStack.add(HistoryState(currentText, currentSelection))
        if (undoStack.size > maxHistorySize) undoStack.removeAt(0)
        restoreHistoryState(next)
    }

    private fun pushUndoState(state: HistoryState) {
        undoStack.add(state)
        if (undoStack.size > maxHistorySize) {
            undoStack.removeAt(0)
        }
    }

    private fun restoreHistoryState(state: HistoryState) {
        suppressWatcher = true
        try {
            setText(state.text)
            val len = text?.length ?: 0
            val pos = state.selection.coerceIn(0, len)
            setSelection(pos)
            lastSnapshot = state.text
            lastSnapshotSelection = pos
            lastKnownTextLength = state.text.length
            selectionBeforeChange = pos
        } finally {
            suppressWatcher = false
        }
        onDocumentModified?.invoke()
        scheduleSyntaxHighlight()
        post { updateGutterWidth() }
    }

    fun insertIndentTab() {
        val editable = text ?: return
        val start = selectionStart.coerceIn(0, editable.length)
        val lineStart = editable.lastIndexOf('\n', start - 1) + 1
        val column = start - lineStart
        val spacesToNextTab = 4 - (column % 4)
        val spaces = " ".repeat(spacesToNextTab)
        editable.insert(start, spaces)
        setSelection(start + spaces.length)
    }

    fun outdentCurrentLine() {
        val editable = text ?: return
        val start = selectionStart.coerceIn(0, editable.length)
        val lineStart = editable.lastIndexOf('\n', start - 1) + 1
        var removeCount = 0
        while (removeCount < 4 && lineStart + removeCount < editable.length) {
            val ch = editable[lineStart + removeCount]
            if (ch == ' ' || ch == '\t') {
                removeCount++
            } else {
                break
            }
        }
        if (removeCount > 0) {
            editable.delete(lineStart, lineStart + removeCount)
            setSelection(max(lineStart, start - removeCount))
        }
    }

    fun moveCursorBy(delta: Int) {
        val editable = text ?: return
        val current = selectionStart.coerceAtLeast(0)
        val pos = (current + delta).coerceIn(0, editable.length)
        setSelection(pos)
    }

    // ---------------- Resaltado de sintaxis ----------------

    private fun scheduleSyntaxHighlight() {
        highlightRunnable?.let { highlightHandler.removeCallbacks(it) }
        val runnable = Runnable { applySyntaxHighlightingAsync() }
        highlightRunnable = runnable
        highlightHandler.postDelayed(runnable, 120L)
    }

    private fun applySyntaxHighlightingAsync() {
        val editable = text ?: return
        val snapshot = editable.toString()
        val generation = ++highlightGeneration

        highlightExecutor.execute {
            val spans = CppSyntaxHighlighter.computeSpans(snapshot)
            post {
                if (generation != highlightGeneration) return@post
                val current = text ?: return@post
                if (current.length != snapshot.length) return@post
                applySpansToEditable(current, spans)
            }
        }
    }

    private fun applySpansToEditable(editable: Editable, spans: List<CppSyntaxHighlighter.SyntaxSpan>) {
        suppressWatcher = true
        try {
            val existing = editable.getSpans(0, editable.length, CppColorSpan::class.java)
            for (span in existing) {
                editable.removeSpan(span)
            }
            val len = editable.length
            for (s in spans) {
                val start = s.start.coerceIn(0, len)
                val end = s.end.coerceIn(start, len)
                if (start < end) {
                    editable.setSpan(
                        CppColorSpan(s.color),
                        start,
                        end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
            }
        } finally {
            suppressWatcher = false
        }
    }

    private class CppColorSpan(color: Int) : ForegroundColorSpan(color)

    // ---------------- Medidas, gutter y guías ----------------

    private fun updateMetrics() {
        val textSizePx = paint.textSize
        if (textSizePx > 0f) {
            lineNumberPaint.textSize = textSizePx * 0.85f
            activeLineNumberPaint.textSize = textSizePx * 0.85f
        }
        spaceWidth = paint.measureText(" ").let { if (it > 0f) it else textSizePx * 0.6f }
    }

    private fun updateGutterWidth() {
        val lines = max(1, lineCount)
        val digits = lines.toString().length
        val sample = "9".repeat(digits)
        lineNumberPaint.getTextBounds(sample, 0, sample.length, lineNumberRect)
        val newWidth = lineNumberRect.width() + dpToPx(24f).toInt()
        if (newWidth != lineNumberWidth || paddingLeft != newWidth) {
            lineNumberWidth = newWidth
            setPadding(lineNumberWidth, paddingTop, paddingRight, paddingBottom)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateMetrics()
        updateGutterWidth()
    }

    private fun getLineIndentLevel(layout: android.text.Layout, text: CharSequence, line: Int): Int {
        val start = layout.getLineStart(line)
        val end = layout.getLineEnd(line)
        var spaces = 0
        var i = start
        while (i < end) {
            val ch = text[i]
            if (ch == ' ') {
                spaces += 1
            } else if (ch == '\t') {
                spaces += 4
            } else {
                break
            }
            i++
        }
        return spaces / 4
    }

    override fun onDraw(canvas: Canvas) {
        val layout = layout
        if (layout == null) {
            super.onDraw(canvas)
            return
        }

        val scrollYPos = scrollY
        val scrollXPos = scrollX
        val padTop = compoundPaddingTop
        val padLeft = compoundPaddingLeft

        val contentText = text ?: ""
        val cursorOffset = selectionStart.coerceIn(0, contentText.length)
        val cursorLine = layout.getLineForOffset(cursorOffset)

        val topLayoutY = scrollYPos - padTop
        val bottomLayoutY = scrollYPos + height - padTop
        val firstVisible = layout.getLineForVertical(max(0, topLayoutY))
        val lastVisible = layout.getLineForVertical(min(layout.height, bottomLayoutY))

        // 1) Resaltado sutil de la línea activa + guías de indentación
        val activeLineTop = padTop + layout.getLineTop(cursorLine) - scrollYPos
        val activeLineBottom = padTop + layout.getLineBottom(cursorLine) - scrollYPos
        canvas.drawRect(
            0f,
            activeLineTop.toFloat(),
            width.toFloat(),
            activeLineBottom.toFloat(),
            activeLineFillPaint
        )

        val cursorIndent = getLineIndentLevel(layout, contentText, cursorLine)
        val activeBlockLevel = cursorIndent - 1
        var blockStart = cursorLine
        var blockEnd = cursorLine

        if (activeBlockLevel >= 0) {
            val targetIndent = activeBlockLevel + 1
            while (blockStart > 0 && getLineIndentLevel(layout, contentText, blockStart - 1) >= targetIndent) {
                blockStart--
            }
            val totalLines = layout.lineCount
            while (blockEnd + 1 < totalLines &&
                getLineIndentLevel(layout, contentText, blockEnd + 1) >= targetIndent
            ) {
                blockEnd++
            }
        }

        for (line in firstVisible..lastVisible) {
            val indent = getLineIndentLevel(layout, contentText, line)
            if (indent <= 0) continue

            val lineTop = (padTop + layout.getLineTop(line) - scrollYPos).toFloat()
            val lineBottom = (padTop + layout.getLineBottom(line) - scrollYPos).toFloat()
            val baseX = (padLeft - scrollXPos).toFloat()

            for (level in 0 until indent) {
                val x = baseX + (level * 4 * spaceWidth) + dpToPx(0.5f)
                val isActive = level == activeBlockLevel && line in blockStart..blockEnd
                guidePaint.color = if (isActive) activeGuideColor else guideColor
                canvas.drawLine(x, lineTop, x, lineBottom, guidePaint)
            }
        }

        // 2) Texto principal
        super.onDraw(canvas)

        // 3) Gutter izquierdo fijo
        val gutterRight = lineNumberWidth.toFloat()
        canvas.save()
        canvas.clipRect(0f, 0f, gutterRight, height.toFloat())
        canvas.drawColor(gutterBgColor)
        canvas.drawLine(
            gutterRight - dpToPx(0.5f),
            0f,
            gutterRight - dpToPx(0.5f),
            height.toFloat(),
            gutterBorderPaint
        )

        for (line in firstVisible..lastVisible) {
            if (line < 0 || line >= layout.lineCount) continue
            val baseline = (padTop + layout.getLineBaseline(line) - scrollYPos).toFloat()
            val numberStr = (line + 1).toString()
            val numberPaint = if (line == cursorLine) activeLineNumberPaint else lineNumberPaint
            canvas.drawText(numberStr, gutterRight - dpToPx(8f), baseline, numberPaint)
        }
        canvas.restore()
    }

    private fun dpToPx(dp: Float): Float = dp * resources.displayMetrics.density

    private fun spToPx(sp: Float): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP,
        sp,
        resources.displayMetrics
    )
}
