package com.example.cppeditor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.text.Editable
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

    // Colores del tema VS Code Dark+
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

    private val lineNumberRect = Rect()
    private var lineNumberWidth = dpToPx(40f)
    private var spaceWidth = 10f

    // Debounce + hilo de cálculo de resaltado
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

        // Desactivar corrector ortográfico / sugerencias
        inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS

        updateMetrics()
        updateGutterWidth()

        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
                lastKnownTextLength = s?.length ?: 0
            }

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (suppressWatcher) return
                lastInsertedChar = if (count == 1 && start < (s?.length ?: 0)) s?.get(start) else null
            }

            override fun afterTextChanged(s: Editable?) {
                if (suppressWatcher || s == null) return

                val currentLen = s.length
                val singleInsert = currentLen == lastKnownTextLength + 1 && lastInsertedChar != null

                if (singleInsert) {
                    handleAutoIndentAndPairs(s)
                }

                lastKnownTextLength = s.length
                onDocumentModified?.invoke()
                scheduleSyntaxHighlight()
                post { updateGutterWidth() }
            }
        })

        // Evita que el teclado virtual sea sustituido por autocompletado agresivo
        isSaveEnabled = false
    }

    private fun handleAutoIndentAndPairs(s: Editable) {
        val cursor = selectionStart.coerceIn(0, s.length)
        if (cursor <= 0) return
        val inserted = s[cursor - 1]

        // 1) Auto-indentación al pulsar Enter
        if (inserted == '\n') {
            val prevLineStart = s.lastIndexOf('\n', cursor - 2) + 1
            var indent = ""
            var k = prevLineStart
            while (k < cursor - 1 && (s[k] == ' ' || s[k] == '\t')) {
                indent += s[k]
                k++
            }
            val prevChar = if (cursor >= 2) s[cursor - 2] else null
            val nextChar = if (cursor < s.length) s[cursor] else null

            suppressWatcher = true
            try {
                if (prevChar == '{') {
                    val innerIndent = indent + "    "
                    if (nextChar == '}') {
                        // Formato en bloque al pulsar Enter entre llaves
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
                    setSelection(cursor)
                } finally {
                    suppressWatcher = false
                }
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        // Borrado inteligente de pares vacíos { }, ( ), [ ], "", ''
        if (keyCode == KeyEvent.KEYCODE_DEL && event?.action == KeyEvent.ACTION_DOWN) {
            val text = text
            if (text != null) {
                val start = selectionStart
                val end = selectionEnd
                if (start == end && start > 0 && start < text.length) {
                    val prev = text[start - 1]
                    val next = text[start]
                    val isPair = (prev == '{' && next == '}') ||
                            (prev == '(' && next == ')') ||
                            (prev == '[' && next == ']') ||
                            (prev == '"' && next == '"') ||
                            (prev == '\'' && next == '\'')
                    if (isPair) {
                        suppressWatcher = true
                        try {
                            text.delete(start - 1, start + 1)
                            setSelection(start - 1)
                        } finally {
                            suppressWatcher = false
                        }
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
        setText(NativeBridge.getText())
    }

    fun markSavedClean() {
        // Solo notifica visualmente; MainActivity controla el indicador
    }

    fun insertIndentTab() {
        val editable = text ?: return
        val start = selectionStart.coerceIn(0, editable.length)
        val lineStart = editable.lastIndexOf('\n', start - 1) + 1
        val column = start - lineStart
        val spacesToNextTab = 4 - (column % 4)
        val spaces = " ".repeat(spacesToNextTab)
        suppressWatcher = true
        try {
            editable.insert(start, spaces)
            setSelection(start + spaces.length)
        } finally {
            suppressWatcher = false
        }
        onDocumentModified?.invoke()
        scheduleSyntaxHighlight()
        post { updateGutterWidth() }
    }

    fun outdentCurrentLine() {
        val editable = text ?: return
        val start = selectionStart.coerceIn(0, editable.length)
        val lineStart = editable.lastIndexOf('\n', start - 1) + 1
        var removeCount = 0
        while (removeCount < 4 && lineStart + removeCount < editable.length) {
            val ch = editable[lineStart + removeCount]
            if (ch == ' ') {
                removeCount++
            } else if (ch == '\t') {
                removeCount++
                break
            } else {
                break
            }
        }
        if (removeCount > 0) {
            suppressWatcher = true
            try {
                editable.delete(lineStart, lineStart + removeCount)
                setSelection(max(lineStart, start - removeCount))
            } finally {
                suppressWatcher = false
            }
            onDocumentModified?.invoke()
            scheduleSyntaxHighlight()
            post { updateGutterWidth() }
        }
    }

    fun moveCursorBy(delta: Int) {
        val editable = text ?: return
        val pos = (selectionStart + delta).coerceIn(0, editable.length)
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
        editable.beginBatchEdit()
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
            editable.endBatchEdit()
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
        val newWidth = lineNumberRect.width() + dpToPx(24f)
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
        val padTop = extendedPaddingTop
        val padLeft = extendedPaddingLeft

        val contentText = text ?: ""
        val cursorOffset = selectionStart.coerceIn(0, contentText.length)
        val cursorLine = layout.getLineForOffset(cursorOffset)

        val topLayoutY = scrollYPos - padTop
        val bottomLayoutY = scrollYPos + height - padTop
        val firstVisible = layout.getLineForVertical(max(0, topLayoutY))
        val lastVisible = layout.getLineForVertical(min(layout.height, bottomLayoutY))

        // 1) Resaltado sutil de la línea activa + guías de indentación (detrás del texto)
        val activeLineTop = padTop + layout.getLineTop(cursorLine) - scrollYPos
        val activeLineBottom = padTop + layout.getLineBottom(cursorLine) - scrollYPos
        canvas.drawRect(0f, activeLineTop.toFloat(), width.toFloat(), activeLineBottom.toFloat(), activeLineFillPaint)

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
            while (blockEnd + 1 < totalLines && getLineIndentLevel(layout, contentText, blockEnd + 1) >= targetIndent) {
                blockEnd++
            }
        }

        for (line in firstVisible..lastVisible) {
            val indent = getLineIndentLevel(layout, contentText, line)
            if (indent <= 0) continue

            val lineTop = (padTop + layout.getLineTop(line) - scrollYPos).toFloat()
            val lineBottom = (padTop + layout.getLineBottom(line) - scrollYPos).toFloat()
            val baseX = padLeft - scrollXPos

            for (level in 0 until indent) {
                val x = baseX + (level * 4 * spaceWidth) + dpToPx(0.5f)
                val isActive = level == activeBlockLevel && line in blockStart..blockEnd
                guidePaint.color = if (isActive) activeGuideColor else guideColor
                canvas.drawLine(x, lineTop, x, lineBottom, guidePaint)
            }
        }

        // 2) Texto principal
        super.onDraw(canvas)

        // 3) Gutter izquierdo fijo (números de línea + borde)
        val gutterRight = lineNumberWidth.toFloat()
        canvas.save()
        canvas.clipRect(0f, 0f, gutterRight, height.toFloat())
        canvas.drawColor(gutterBgColor)
        canvas.drawLine(gutterRight - dpToPx(0.5f), 0f, gutterRight - dpToPx(0.5f), height.toFloat(), gutterBorderPaint)

        for (line in firstVisible..lastVisible) {
            if (line < 0 || line >= layout.lineCount) continue
            val baseline = (padTop + layout.getLineBaseline(line) - scrollYPos).toFloat()
            val numberStr = (line + 1).toString()
            val numberPaint = if (line == cursorLine) activeLineNumberPaint else lineNumberPaint
            canvas.drawText(numberStr, gutterRight - dpToPx(8f), baseline, numberPaint)
        }
        canvas.restore()
    }

    private val activeLineFillPaint = Paint().apply {
        color = activeLineColor
        style = Paint.Style.FILL
    }

    private fun dpToPx(dp: Float): Float = dp * resources.displayMetrics.density

    private fun spToPx(sp: Float): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP,
        sp,
        resources.displayMetrics
    )
}
