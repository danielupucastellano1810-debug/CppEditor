package com.example.cppeditor

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.text.Editable
import android.text.Layout
import android.text.Spanned
import android.text.TextPaint
import android.text.style.LineHeightSpan
import android.text.style.ReplacementSpan
import android.text.style.UpdateLayout
import android.widget.EditText
import androidx.core.content.ContextCompat
import kotlin.math.abs

class EditorFoldController(
    private val editText: EditText,
    private val setSuppressWatcher: (Boolean) -> Unit
) {
    private val foldMap = HashMap<Int, Int>()
    private val lineToBraceOffset = HashMap<Int, Int>()
    private val collapsedFoldStarts = HashSet<Int>()
    private val collapsedBraceOffsets = HashSet<Int>()
    private val hiddenLines = HashSet<Int>()

    private val foldPillBgColor = Color.parseColor("#162338")
    private val foldPillTextColor = Color.parseColor("#7CC6FE")
    private val foldPillBorderColor = Color.parseColor("#2B466E")

    private val chevronDownDrawable by lazy {
        ContextCompat.getDrawable(editText.context, R.drawable.ic_chevron_down)?.mutate()
    }
    private val chevronRightDrawable by lazy {
        ContextCompat.getDrawable(editText.context, R.drawable.ic_chevron_right)?.mutate()
    }
    private var cachedTintColor: Int? = null

    fun clear() {
        foldMap.clear()
        lineToBraceOffset.clear()
        collapsedFoldStarts.clear()
        collapsedBraceOffsets.clear()
        hiddenLines.clear()
    }

    fun hasFoldAtLine(lineNumber: Int): Boolean = foldMap.containsKey(lineNumber)
    fun isCollapsed(lineNumber: Int): Boolean = collapsedFoldStarts.contains(lineNumber)
    fun isLineHidden(lineNumber: Int): Boolean = hiddenLines.contains(lineNumber)

    /**
     * Si el cursor está justo al final de la línea visible de un bloque plegado
     * (la línea que muestra el pill "… } · N"), devuelve el offset donde debe
     * insertarse el salto de línea para que la nueva línea quede FUERA del bloque
     * plegado, es decir, después de la línea que contiene la llave de cierre '}'.
     * Devuelve -1 si no aplica.
     */
    fun getOffsetAfterCollapsedFoldIfAtStartLineEnd(cursor: Int, content: String): Int {
        if (collapsedFoldStarts.isEmpty() || content.isEmpty()) return -1

        val safeCursor = cursor.coerceIn(0, content.length)
        val starts = computeLineStarts(content)
        val cursorLine = lineForOffset(content, safeCursor)
        val lineNumber = cursorLine + 1

        if (!collapsedFoldStarts.contains(lineNumber)) return -1
        if (isLineHidden(lineNumber)) return -1

        val lineStart = starts.getOrElse(cursorLine) { 0 }
        val rawLineEnd = starts.getOrElse(cursorLine + 1) { content.length }
        val lineEndNoNl = if (rawLineEnd > lineStart && content[rawLineEnd - 1] == '\n') {
            rawLineEnd - 1
        } else {
            rawLineEnd
        }

        if (safeCursor != lineEndNoNl) return -1

        val endOffset = foldMap[lineNumber] ?: return -1
        if (endOffset !in content.indices) return -1

        val endLine = lineForOffset(content, endOffset)
        val endLineStart = starts.getOrElse(endLine) { content.length }
        val endLineRawEnd = starts.getOrElse(endLine + 1) { content.length }
        val endLineNoNl = if (endLineRawEnd > endLineStart && content[endLineRawEnd - 1] == '\n') {
            endLineRawEnd - 1
        } else {
            endLineRawEnd
        }

        return endLineNoNl
    }

    fun computeFoldMap(content: String) {
        foldMap.clear()
        lineToBraceOffset.clear()
        val lineStack = ArrayDeque<Int>()
        val offsetStack = ArrayDeque<Int>()
        val n = content.length
        var line = 1
        var i = 0
        var inLineComment = false
        var inBlockComment = false
        var inString = false
        var inChar = false

        while (i < n) {
            val c = content[i]
            if (inLineComment) {
                if (c == '\n') { inLineComment = false; line++ }
                i++; continue
            }
            if (inBlockComment) {
                if (c == '*' && i + 1 < n && content[i + 1] == '/') { inBlockComment = false; i += 2; continue }
                if (c == '\n') line++
                i++; continue
            }
            if (inString) {
                if (c == '\\' && i + 1 < n) { i += 2; continue }
                if (c == '\n') { inString = false; line++; i++; continue }
                if (c == '"') inString = false
                i++; continue
            }
            if (inChar) {
                if (c == '\\' && i + 1 < n) { i += 2; continue }
                if (c == '\n') { inChar = false; line++; i++; continue }
                if (c == '\'') inChar = false
                i++; continue
            }
            if (c == '/' && i + 1 < n && content[i + 1] == '/') { inLineComment = true; i += 2; continue }
            if (c == '/' && i + 1 < n && content[i + 1] == '*') { inBlockComment = true; i += 2; continue }
            if (c == '"') { inString = true; i++; continue }
            if (c == '\'') { inChar = true; i++; continue }

            if (c == '{') {
                lineStack.addLast(line)
                offsetStack.addLast(i)
            } else if (c == '}') {
                if (lineStack.isNotEmpty()) {
                    val openLine = lineStack.removeLast()
                    val openOffset = offsetStack.removeLast()
                    if (line > openLine) {
                        foldMap[openLine] = i
                        lineToBraceOffset[openLine] = openOffset
                    }
                }
            }
            if (c == '\n') line++
            i++
        }
    }

    fun remapCollapsedFolds(content: String) {
        if (collapsedBraceOffsets.isEmpty()) {
            collapsedFoldStarts.clear()
            hiddenLines.clear()
            return
        }

        val nextStarts = HashSet<Int>()
        val nextOffsets = HashSet<Int>()

        for (oldOffset in collapsedBraceOffsets) {
            val searchStart = (oldOffset - 300).coerceAtLeast(0)
            val searchEnd = (oldOffset + 300).coerceAtMost(content.length)
            var bestOffset = -1
            var bestDist = Int.MAX_VALUE

            for (i in searchStart until searchEnd) {
                if (content[i] == '{') {
                    val d = abs(i - oldOffset)
                    if (d < bestDist) {
                        bestDist = d
                        bestOffset = i
                    }
                }
            }

            if (bestOffset != -1) {
                val newLine = lineForOffset(content, bestOffset) + 1
                if (foldMap.containsKey(newLine)) {
                    nextStarts.add(newLine)
                    nextOffsets.add(lineToBraceOffset[newLine] ?: bestOffset)
                }
            }
        }

        collapsedFoldStarts.clear()
        collapsedFoldStarts.addAll(nextStarts)
        collapsedBraceOffsets.clear()
        collapsedBraceOffsets.addAll(nextOffsets)
        recomputeHiddenLines(content)
    }

    fun recomputeHiddenLines(content: String) {
        hiddenLines.clear()
        if (collapsedFoldStarts.isEmpty()) return

        val validStarts = HashSet<Int>()
        val validOffsets = HashSet<Int>()
        for (startLine in collapsedFoldStarts) {
            val endOffset = foldMap[startLine] ?: continue
            if (endOffset !in content.indices) continue
            val endLine = lineForOffset(content, endOffset) + 1
            if (endLine > startLine) {
                validStarts.add(startLine)
                lineToBraceOffset[startLine]?.let { validOffsets.add(it) }
                for (ln in (startLine + 1)..endLine) hiddenLines.add(ln)
            }
        }
        collapsedFoldStarts.retainAll(validStarts)
        collapsedBraceOffsets.retainAll(validOffsets)
    }

    fun toggleFold(
        foldStartLine: Int,
        onBeforeLayoutReset: () -> Unit,
        onAfterLayoutReset: () -> Unit,
        onAfterFoldChanged: (() -> Unit)? = null
    ) {
        if (!foldMap.containsKey(foldStartLine)) return

        val braceOffset = lineToBraceOffset[foldStartLine]
        if (collapsedFoldStarts.contains(foldStartLine)) {
            collapsedFoldStarts.remove(foldStartLine)
            if (braceOffset != null) collapsedBraceOffsets.remove(braceOffset)
        } else {
            collapsedFoldStarts.add(foldStartLine)
            if (braceOffset != null) collapsedBraceOffsets.add(braceOffset)
        }

        val editable = editText.text ?: return
        recomputeHiddenLines(editable.toString())

        val selStart = editText.selectionStart.coerceIn(0, editable.length)
        val selEnd = editText.selectionEnd.coerceIn(selStart, editable.length)

        onBeforeLayoutReset()
        applyFoldSpans(editable)
        editText.setSelection(selStart, selEnd)
        onAfterLayoutReset()
        onAfterFoldChanged?.invoke()
        editText.requestLayout()
        editText.invalidate()
    }

    private fun clearFoldSpans(editable: Editable) {
        editable.getSpans(0, editable.length, FoldCollapseSpan::class.java).forEach { editable.removeSpan(it) }
        editable.getSpans(0, editable.length, FoldHiddenLineSpan::class.java).forEach { editable.removeSpan(it) }
        editable.getSpans(0, editable.length, FoldCompactHeightSpan::class.java).forEach { editable.removeSpan(it) }
    }

    private fun computeLineStarts(content: String): IntArray {
        val starts = ArrayList<Int>()
        starts.add(0)
        for (i in content.indices) {
            if (content[i] == '\n') starts.add(i + 1)
        }
        return starts.toIntArray()
    }

    fun applyFoldSpans(editable: Editable) {
        val content = editable.toString()
        val lineStarts = computeLineStarts(content)
        val lastLineIdx = lineStarts.lastIndex

        setSuppressWatcher(true)
        try {
            clearFoldSpans(editable)
            if (collapsedFoldStarts.isEmpty()) return

            for (startLine in collapsedFoldStarts.sorted()) {
                val endOffset = foldMap[startLine] ?: continue
                if (endOffset !in content.indices) continue

                val startIdx = (startLine - 1).coerceIn(0, lastLineIdx)
                val endIdx = lineForOffset(content, endOffset).coerceIn(startIdx, lastLineIdx)
                if (endIdx <= startIdx) continue

                val lineStartOffset = lineStarts[startIdx].coerceIn(0, content.length)
                val rawLineEndOffset = lineStarts.getOrElse(startIdx + 1) { content.length }
                    .coerceIn(lineStartOffset, content.length)
                val lineEndOffset = if (rawLineEndOffset > lineStartOffset && content[rawLineEndOffset - 1] == '\n') {
                    rawLineEndOffset - 1
                } else {
                    rawLineEndOffset
                }

                val hiddenCount = (endIdx - startIdx).coerceAtLeast(1)
                val lineText = content.substring(lineStartOffset, lineEndOffset)
                val braceRel = lineText.indexOf('{')
                val pillStart = if (braceRel >= 0) {
                    (lineStartOffset + braceRel + 1).coerceAtMost(lineEndOffset)
                } else {
                    lineEndOffset
                }

                if (pillStart < lineEndOffset) {
                    editable.setSpan(
                        FoldCollapseSpan(
                            label = " … } · $hiddenCount",
                            bgColor = foldPillBgColor,
                            borderColor = foldPillBorderColor,
                            textColor = foldPillTextColor
                        ),
                        pillStart,
                        lineEndOffset,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }

                for (ln in (startIdx + 1)..endIdx) {
                    val lStart = lineStarts[ln].coerceIn(0, content.length)
                    val rawEnd = lineStarts.getOrElse(ln + 1) { content.length }
                        .coerceIn(lStart, content.length)
                    val textEnd = if (rawEnd > lStart && content[rawEnd - 1] == '\n') rawEnd - 1 else rawEnd

                    if (lStart < rawEnd) {
                        editable.setSpan(
                            FoldCompactHeightSpan(),
                            lStart,
                            rawEnd,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                        )
                    }

                    if (lStart < textEnd) {
                        editable.setSpan(
                            FoldHiddenLineSpan(),
                            lStart,
                            textEnd,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                        )
                    }
                }
            }
        } finally {
            setSuppressWatcher(false)
        }
    }

    fun drawGutterFoldMarkers(
        canvas: Canvas,
        layout: Layout,
        firstVisible: Int,
        lastVisible: Int,
        padTop: Int,
        scrollYPos: Int,
        markerCenterX: Float,
        numberRight: Float,
        activeLine: Int,
        normalPaint: Paint,
        activePaint: Paint,
        markerPaint: Paint
    ) {
        val tintColor = markerPaint.color
        if (cachedTintColor != tintColor) {
            val filter = PorterDuffColorFilter(tintColor, PorterDuff.Mode.SRC_IN)
            chevronDownDrawable?.colorFilter = filter
            chevronRightDrawable?.colorFilter = filter
            cachedTintColor = tintColor
        }

        val halfSize = (markerPaint.textSize * 0.62f).coerceAtLeast(7f).toInt()
        val centerX = markerCenterX.toInt()
        val minLineGap = (normalPaint.fontSpacing * 0.75f).coerceAtLeast(10f)
        var lastDrawnTop = Float.NEGATIVE_INFINITY

        for (line in firstVisible..lastVisible) {
            val lineNumber = line + 1
            if (isLineHidden(lineNumber)) continue

            val top = (padTop + layout.getLineTop(line) - scrollYPos).toFloat()
            if (top - lastDrawnTop < minLineGap) continue
            lastDrawnTop = top

            val baseline = (padTop + layout.getLineBaseline(line) - scrollYPos).toFloat()
            val paint = if (line == activeLine) activePaint else normalPaint
            canvas.drawText(lineNumber.toString(), numberRight, baseline, paint)

            if (hasFoldAtLine(lineNumber)) {
                val centerY = (
                    (padTop + layout.getLineTop(line) + padTop + layout.getLineBottom(line)) * 0.5f - scrollYPos
                ).toInt()
                val icon = if (isCollapsed(lineNumber)) chevronRightDrawable else chevronDownDrawable
                icon?.apply {
                    setBounds(centerX - halfSize, centerY - halfSize, centerX + halfSize, centerY + halfSize)
                    draw(canvas)
                }
            }
        }
    }

    private fun lineForOffset(content: String, offset: Int): Int {
        val safe = offset.coerceIn(0, content.length)
        var line = 0
        for (i in 0 until safe) if (content[i] == '\n') line++
        return line
    }

    private class FoldHiddenLineSpan : ReplacementSpan() {
        override fun getSize(
            paint: Paint,
            text: CharSequence?,
            start: Int,
            end: Int,
            fm: Paint.FontMetricsInt?
        ): Int {
            fm?.let {
                it.ascent = 0
                it.descent = 0
                it.top = 0
                it.bottom = 0
                it.leading = 0
            }
            return 0
        }

        override fun draw(
            canvas: Canvas,
            text: CharSequence?,
            start: Int,
            end: Int,
            x: Float,
            top: Int,
            y: Int,
            bottom: Int,
            paint: Paint
        ) = Unit
    }

    private class FoldCompactHeightSpan : LineHeightSpan.WithDensity, UpdateLayout {
        override fun chooseHeight(
            text: CharSequence?,
            start: Int,
            end: Int,
            spanstartv: Int,
            v: Int,
            fm: Paint.FontMetricsInt
        ) {
            fm.ascent = 0
            fm.descent = 0
            fm.top = 0
            fm.bottom = 0
            fm.leading = 0
        }

        override fun chooseHeight(
            text: CharSequence?,
            start: Int,
            end: Int,
            spanstartv: Int,
            v: Int,
            fm: Paint.FontMetricsInt,
            paint: TextPaint?
        ) {
            chooseHeight(text, start, end, spanstartv, v, fm)
        }
    }

    private class FoldCollapseSpan(
        private val label: String,
        private val bgColor: Int,
        private val borderColor: Int,
        private val textColor: Int
    ) : ReplacementSpan() {
        override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int =
            (paint.measureText(label) + 18f).toInt()

        override fun draw(canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
            val width = paint.measureText(label) + 18f
            val prevColor = paint.color
            val prevStyle = paint.style
            val prevStroke = paint.strokeWidth

            paint.color = bgColor
            paint.style = Paint.Style.FILL
            canvas.drawRoundRect(x + 4f, top.toFloat() + 3f, x + width - 2f, bottom.toFloat() - 3f, 8f, 8f, paint)

            paint.color = borderColor
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.5f
            canvas.drawRoundRect(x + 4f, top.toFloat() + 3f, x + width - 2f, bottom.toFloat() - 3f, 8f, 8f, paint)

            paint.color = textColor
            paint.style = Paint.Style.FILL
            canvas.drawText(label, x + 11f, y.toFloat(), paint)

            paint.color = prevColor
            paint.style = prevStyle
            paint.strokeWidth = prevStroke
        }
    }
}
