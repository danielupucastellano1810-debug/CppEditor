package com.example.cppeditor

import android.content.ClipData
import android.content.ClipboardManager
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
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.LineHeightSpan
import android.text.style.ReplacementSpan
import android.util.AttributeSet
import android.util.TypedValue
import android.view.ActionMode
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import androidx.appcompat.widget.AppCompatEditText
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

class EditorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = android.R.attr.editTextStyle
) : AppCompatEditText(context, attrs, defStyleAttr) {

    var onDocumentModified: (() -> Unit)? = null
    var onRequestRenameSymbol: ((String) -> Unit)? = null

    private var suppressWatcher = false
    private var lastKnownTextLength = 0
    private var lastInsertedChar: Char? = null
    private var currentTextSizeSp = 14f
    private var isTyping = false
    private var editorInitialized = false
    @Volatile private var isDisposed = false
    private val postedCallbacksLock = Any()
    private val postedCallbacks = HashSet<Runnable>()

    private val historyManager = EditorHistoryManager()

    private val editorBgColor = Color.parseColor("#1E1E1E")
    private val activeLineColor = Color.parseColor("#2A2D2E")
    private val activeLineAccentColor = Color.parseColor("#007ACC")
    private val gutterBgColor = Color.parseColor("#1E1E1E")
    private val gutterBorderColor = Color.parseColor("#333333")
    private val guideColor = Color.parseColor("#2E2E2E")
    private val activeGuideColor = Color.parseColor("#555555")
    private val foldMarkerColor = Color.parseColor("#9CDCFE")
    private val bracketMatchBgColor = Color.parseColor("#3B4A5A")
    private val foldPillBgColor = Color.parseColor("#2D333B")

    private val lineNumberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#858585")
        textSize = spToPx(12f)
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.RIGHT
    }
    private val activeLineNumberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E6E6E6")
        textSize = spToPx(12f)
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.RIGHT
    }
    private val foldMarkerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = foldMarkerColor
        textSize = spToPx(13f)
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.CENTER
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
    private val activeLineAccentPaint = Paint().apply {
        color = activeLineAccentColor
        style = Paint.Style.FILL
    }
    private val diagnosticBgPaint = Paint().apply {
        style = Paint.Style.FILL
    }

    private val lineNumberRect = Rect()
    private val gutterLeftMarginPx: Int get() = dpToPx(6f).toInt()
    private val gutterRightGapPx: Int get() = dpToPx(10f).toInt()
    private val textAfterGutterGapPx: Int get() = dpToPx(6f).toInt()
    private val foldTouchWidthPx: Int get() = dpToPx(28f).toInt()

    private var lineNumberWidth: Int = dpToPx(64f).toInt()
    private var spaceWidth = 10f

    private val highlightHandler = Handler(Looper.getMainLooper())
    private var highlightExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private var highlightGeneration = 0
    private var highlightRunnable: Runnable? = null
    private var scrollHighlightPending = false

    private val autocompleteHandler = Handler(Looper.getMainLooper())
    private var autocompleteRunnable: Runnable? = null
    private var autocomplete: EditorAutocomplete? = null

    private val decorationHandler = Handler(Looper.getMainLooper())
    private var decorationRunnable: Runnable? = null
    private var decorationGeneration = 0

    private val diagnosticLineColors = HashMap<Int, Int>()

    private val foldMap = HashMap<Int, Int>()
    private val collapsedFoldStarts = HashSet<Int>()
    private val hiddenLineRanges = ArrayList<Pair<Int, Int>>()

    private var bracketMatchOpenOffset: Int = -1
    private var bracketMatchCloseOffset: Int = -1

    private val clipboard: ClipboardManager
        get() = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    init {
        setBackgroundColor(editorBgColor)
        setTextColor(Color.parseColor("#D4D4D4"))
        setHintTextColor(Color.parseColor("#666666"))
        highlightColor = Color.parseColor("#264F78")
        typeface = Typeface.MONOSPACE
        setTextSize(TypedValue.COMPLEX_UNIT_SP, currentTextSizeSp)
        isVerticalScrollBarEnabled = true
        isHorizontalScrollBarEnabled = true
        setHorizontallyScrolling(true)
        isLongClickable = true

        inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS

        updateMetrics()
        updateGutterWidth()

        historyManager.reset(text?.toString() ?: "", selectionStart.coerceAtLeast(0))
        lastKnownTextLength = text?.length ?: 0

        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
                if (suppressWatcher || !editorInitialized || isDisposed) return
                isTyping = true
                val len = s?.length ?: 0
                lastKnownTextLength = len
                historyManager.onBeforeChange(selectionStart.coerceIn(0, len))
            }

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (suppressWatcher || !editorInitialized || isDisposed) return
                lastInsertedChar = if (count == 1 && s != null && start in 0 until s.length) {
                    s[start]
                } else null
            }

            override fun afterTextChanged(s: Editable?) {
                if (suppressWatcher || !editorInitialized || isDisposed || s == null) return

                val currentLen = s.length
                val isDeletion = currentLen < lastKnownTextLength
                val singleInsert = currentLen == lastKnownTextLength + 1 && lastInsertedChar != null

                if (singleInsert) handleAutoIndentAndPairs(s)

                val currentText = s.toString()
                val forceBreak = isDeletion || lastInsertedChar == '\n'
                if (forceBreak) historyManager.breakBlock()
                historyManager.onAfterChange(
                    currentText,
                    selectionStart.coerceIn(0, currentText.length),
                    forceBreak
                )
                if (forceBreak) historyManager.breakBlock()

                lastKnownTextLength = s.length
                onDocumentModified?.invoke()
                scheduleSyntaxHighlight()
                scheduleAutocomplete()
                scheduleDecorations()
                postWhileActive {
                    updateGutterWidth()
                    ensureCursorVisible()
                    postWhileActive(60L) { isTyping = false }
                }
            }
        })

        setCustomSelectionActionModeCallback(object : ActionMode.Callback {
            override fun onCreateActionMode(mode: ActionMode?, menu: Menu?): Boolean {
                menu?.clear()
                menu?.add(0, ACTION_RENAME, 0, "Renombrar variable")
                menu?.add(0, ACTION_COPY, 1, "Copiar")
                menu?.add(0, ACTION_PASTE, 2, "Pegar")
                return true
            }

            override fun onPrepareActionMode(mode: ActionMode?, menu: Menu?): Boolean = true

            override fun onActionItemClicked(mode: ActionMode?, item: MenuItem?): Boolean {
                when (item?.itemId) {
                    ACTION_RENAME -> {
                        val old = getSelectedOrIdentifierAtCursor() ?: ""
                        onRequestRenameSymbol?.invoke(old)
                        mode?.finish()
                        return true
                    }
                    ACTION_COPY -> {
                        copySelectionOrIdentifier()
                        mode?.finish()
                        return true
                    }
                    ACTION_PASTE -> {
                        pasteFromClipboard()
                        mode?.finish()
                        return true
                    }
                }
                return false
            }

            override fun onDestroyActionMode(mode: ActionMode?) {}
        })

        autocomplete = EditorAutocomplete(this)
        isSaveEnabled = false
        editorInitialized = true
    }

    private fun handleAutoIndentAndPairs(s: Editable) {
        val cursor = selectionStart.coerceIn(0, s.length)
        if (cursor <= 0) return
        val inserted = s[cursor - 1]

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

        val isCloseChar = inserted == '}' || inserted == ')' || inserted == ']' ||
                inserted == '"' || inserted == '\''
        if (isCloseChar && cursor < s.length && s[cursor] == inserted) {
            suppressWatcher = true
            try {
                s.delete(cursor - 1, cursor)
                setSelection(cursor)
            } finally {
                suppressWatcher = false
            }
            return
        }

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
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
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

    override fun onTouchEvent(event: MotionEvent?): Boolean {
        if (event != null && event.action == MotionEvent.ACTION_DOWN) {
            if (handleFoldMarkerTap(event.x, event.y)) {
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun handleFoldMarkerTap(x: Float, y: Float): Boolean {
        val layout = layout ?: return false
        if (x < 0f || x > foldTouchWidthPx.toFloat()) return false

        val padTop = compoundPaddingTop
        val scrollYPos = scrollY
        val line = layout.getLineForVertical((y + scrollYPos - padTop).toInt().coerceAtLeast(0))
        if (line !in 0 until layout.lineCount) return false

        val lineTop = (padTop + layout.getLineTop(line) - scrollYPos).toFloat()
        val lineBottom = (padTop + layout.getLineBottom(line) - scrollYPos).toFloat()
        if (y < lineTop || y > lineBottom) return false

        val lineNumber = line + 1
        if (foldMap.containsKey(lineNumber)) {
            toggleFold(lineNumber)
            return true
        }
        return false
    }

    private fun toggleFold(foldStartLine: Int) {
        val wasCollapsed = collapsedFoldStarts.contains(foldStartLine)
        if (wasCollapsed) {
            collapsedFoldStarts.remove(foldStartLine)
        } else {
            collapsedFoldStarts.add(foldStartLine)
        }
        recomputeHiddenRanges()
        applyFoldSpans()

        // Al expandir, DynamicLayout/StaticLayout cachea alturas de LineHeightSpan;
        // re-aplicar el Editable con suppressWatcher limpia el caché sin tocar el historial.
        if (wasCollapsed) {
            val editable = text
            if (editable != null) {
                val selStart = selectionStart.coerceIn(0, editable.length)
                val selEnd = selectionEnd.coerceIn(selStart, editable.length)
                suppressWatcher = true
                try {
                    setText(editable, BufferType.EDITABLE)
                    setSelection(selStart, selEnd)
                } finally {
                    suppressWatcher = false
                }
                applyBracketMatchSpans(
                    text ?: editable,
                    bracketMatchOpenOffset,
                    bracketMatchCloseOffset,
                    decorationGeneration
                )
            }
        }

        requestLayout()
        postWhileActive {
            updateGutterWidth()
            invalidate()
        }
    }

    private fun recomputeHiddenRanges() {
        hiddenLineRanges.clear()
        if (collapsedFoldStarts.isEmpty()) return
        val content = text?.toString() ?: return
        val validStarts = HashSet<Int>()
        for (startLine in collapsedFoldStarts) {
            val endOffset = foldMap[startLine] ?: continue
            if (endOffset !in content.indices) continue
            val endLine = lineForOffset(endOffset) + 1
            if (endLine > startLine) {
                validStarts.add(startLine)
                hiddenLineRanges.add((startLine + 1) to endLine)
            }
        }
        collapsedFoldStarts.retainAll(validStarts)
    }

    private fun applyFoldSpans() {
        val editable = text ?: return
        val content = editable.toString()
        val layout = layout ?: return

        suppressWatcher = true
        try {
            val existingCollapse = editable.getSpans(0, editable.length, FoldCollapseSpan::class.java)
            for (span in existingCollapse) editable.removeSpan(span)
            val existingHeight = editable.getSpans(0, editable.length, FoldZeroHeightSpan::class.java)
            for (span in existingHeight) editable.removeSpan(span)

            for (startLine in collapsedFoldStarts) {
                val endOffset = foldMap[startLine] ?: continue
                if (endOffset !in content.indices) continue
                val startLineIdx = (startLine - 1).coerceIn(0, layout.lineCount - 1)
                val endLineIdx = lineForOffset(endOffset).coerceIn(startLineIdx, layout.lineCount - 1)
                if (endLineIdx <= startLineIdx) continue

                val lineStartOffset = layout.getLineStart(startLineIdx)
                val lineEndOffset = layout.getLineEnd(startLineIdx)
                val lineStartText = content.substring(lineStartOffset, lineEndOffset)
                val braceRel = lineStartText.indexOf('{')
                val collapseStart = if (braceRel >= 0) {
                    (lineStartOffset + braceRel + 1).coerceAtMost(endOffset)
                } else {
                    lineEndOffset.coerceAtMost(endOffset)
                }
                val collapseEnd = (endOffset + 1).coerceAtMost(editable.length)
                if (collapseStart < collapseEnd) {
                    editable.setSpan(
                        FoldCollapseSpan(foldPillBgColor, foldMarkerColor),
                        collapseStart,
                        collapseEnd,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
                for (hiddenIdx in (startLineIdx + 1)..endLineIdx) {
                    val hStart = layout.getLineStart(hiddenIdx)
                    val hEnd = layout.getLineEnd(hiddenIdx)
                    if (hStart < hEnd) {
                        editable.setSpan(
                            FoldZeroHeightSpan(),
                            hStart,
                            hEnd,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                        )
                    }
                }
            }
        } finally {
            suppressWatcher = false
        }
    }

    private fun lineForOffset(offset: Int): Int {
        val content = text ?: return 0
        val len = content.length
        val safe = offset.coerceIn(0, len)
        var line = 0
        for (i in 0 until safe) {
            if (content[i] == '\n') line++
        }
        return line
    }

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        if (!editorInitialized || isDisposed) return
        if (!suppressWatcher && !isTyping) {
            historyManager.breakBlock()
            autocomplete?.dismiss()
        }
        scheduleDecorations()
        postWhileActive { ensureCursorVisible() }
    }

    override fun onScrollChanged(horiz: Int, vert: Int, oldHoriz: Int, oldVert: Int) {
        super.onScrollChanged(horiz, vert, oldHoriz, oldVert)
        if (!editorInitialized || isDisposed) return
        autocomplete?.dismiss()
        postInvalidateOnAnimation()
        if ((text?.length ?: 0) > LARGE_FILE_THRESHOLD && !scrollHighlightPending) {
            scrollHighlightPending = true
            highlightHandler.postDelayed({
                scrollHighlightPending = false
                scheduleSyntaxHighlight()
            }, 60L)
        }
    }

    override fun onFocusChanged(focused: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(focused, direction, previouslyFocusedRect)
        if (!editorInitialized || isDisposed) return
        if (!focused) autocomplete?.dismiss()
    }

    private fun ensureCursorVisible() {
        if (!editorInitialized || isDisposed) return
        val pos = selectionEnd.coerceIn(0, text?.length ?: 0)
        bringPointIntoView(pos)
        postInvalidateOnAnimation()
    }

    fun ensureCursorVisibleNow() {
        if (!editorInitialized || isDisposed) return
        ensureCursorVisible()
    }

    fun syncToNative() {
        text?.toString()?.let { NativeBridge.setText(it) }
    }

    fun syncFromNative() {
        suppressWatcher = true
        try {
            setText(NativeBridge.getText())
            val s = text?.toString() ?: ""
            historyManager.reset(s, selectionStart.coerceIn(0, s.length))
            lastKnownTextLength = s.length
        } finally {
            suppressWatcher = false
        }
        scheduleDecorations()
        postWhileActive {
            updateGutterWidth()
            ensureCursorVisible()
        }
    }

    fun setTextSilently(content: String) {
        suppressWatcher = true
        try {
            setText(content)
            historyManager.updateSnapshot(content, selectionStart.coerceIn(0, content.length))
            lastKnownTextLength = content.length
        } finally {
            suppressWatcher = false
        }
        collapsedFoldStarts.clear()
        foldMap.clear()
        hiddenLineRanges.clear()
        clearBracketMatch()
        scheduleSyntaxHighlight()
        scheduleDecorations()
        postWhileActive {
            updateGutterWidth()
            ensureCursorVisible()
        }
    }

    fun resetUndoHistory() {
        val s = text?.toString() ?: ""
        historyManager.reset(s, selectionStart.coerceIn(0, s.length))
        lastKnownTextLength = s.length
    }

    fun canUndo(): Boolean = historyManager.canUndo()
    fun canRedo(): Boolean = historyManager.canRedo()

    fun undo() {
        val currentText = text?.toString() ?: ""
        val currentSelection = selectionStart.coerceIn(0, currentText.length)
        val previous = historyManager.undo(currentText, currentSelection) ?: return
        restoreHistoryState(previous)
    }

    fun redo() {
        val currentText = text?.toString() ?: ""
        val currentSelection = selectionStart.coerceIn(0, currentText.length)
        val next = historyManager.redo(currentText, currentSelection) ?: return
        restoreHistoryState(next)
    }

    private fun restoreHistoryState(state: EditorHistoryManager.HistoryState) {
        suppressWatcher = true
        try {
            setText(state.text)
            val len = text?.length ?: 0
            val pos = state.selection.coerceIn(0, len)
            setSelection(pos)
            historyManager.updateSnapshot(state.text, pos)
            lastKnownTextLength = state.text.length
        } finally {
            suppressWatcher = false
        }
        onDocumentModified?.invoke()
        scheduleSyntaxHighlight()
        scheduleDecorations()
        postWhileActive {
            updateGutterWidth()
            ensureCursorVisible()
        }
    }

    private fun applyAtomicEdit(newText: String, newSelection: Int) {
        val currentText = text?.toString() ?: ""
        if (currentText == newText) return
        val currentSel = selectionStart.coerceIn(0, currentText.length)
        historyManager.recordAtomicEdit(currentText, currentSel, newText, newSelection)

        suppressWatcher = true
        try {
            setText(newText)
            val pos = newSelection.coerceIn(0, newText.length)
            setSelection(pos)
            lastKnownTextLength = newText.length
        } finally {
            suppressWatcher = false
        }
        onDocumentModified?.invoke()
        scheduleSyntaxHighlight()
        scheduleDecorations()
        postWhileActive {
            updateGutterWidth()
            ensureCursorVisible()
        }
    }

    private fun applyAtomicEditWithSelection(newText: String, selStart: Int, selEnd: Int) {
        val currentText = text?.toString() ?: ""
        if (currentText == newText) return
        val currentSel = selectionStart.coerceIn(0, currentText.length)
        historyManager.recordAtomicEdit(currentText, currentSel, newText, selStart)

        suppressWatcher = true
        try {
            setText(newText)
            val s = selStart.coerceIn(0, newText.length)
            val e = selEnd.coerceIn(s, newText.length)
            setSelection(s, e)
            lastKnownTextLength = newText.length
        } finally {
            suppressWatcher = false
        }
        onDocumentModified?.invoke()
        scheduleSyntaxHighlight()
        scheduleDecorations()
        postWhileActive {
            updateGutterWidth()
            ensureCursorVisible()
        }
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
            if (ch == ' ' || ch == '\t') removeCount++ else break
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

    fun insertSnippet(snippetId: String) {
        val cursor = selectionStart.coerceIn(0, text?.length ?: 0)
        insertSnippetInRange(snippetId, cursor, cursor)
    }

    fun insertSnippetInRange(snippetId: String, start: Int, end: Int) {
        val current = text?.toString() ?: return
        val s = start.coerceIn(0, current.length)
        val e = end.coerceIn(s, current.length)
        val lineStart = if (s == 0) 0 else current.lastIndexOf('\n', s - 1) + 1
        val indent = current.substring(lineStart, s).takeWhile { it == ' ' || it == '\t' }

        val (snippet, cursorOffset) = when (snippetId.lowercase()) {
            "main" -> {
                val block = "int main() {\n$indent    \n$indent    return 0;\n$indent}"
                block to ("int main() {\n$indent    ".length)
            }
            "cout" -> "std::cout << \"\" << std::endl;" to "std::cout << \"".length
            "for" -> {
                val block = "for (int i = 0; i < n; ++i) {\n$indent    \n$indent}"
                block to "for (int i = 0; i < n; ++i) {\n$indent    ".length
            }
            "if" -> {
                val block = "if () {\n$indent    \n$indent}"
                block to "if (".length
            }
            "include" -> "#include <>" to "#include <".length
            else -> return
        }
        val updated = current.substring(0, s) + snippet + current.substring(e)
        applyAtomicEdit(updated, s + cursorOffset)
        autocomplete?.dismiss()
    }

    fun duplicateCurrentLine() {
        val current = text?.toString() ?: ""
        if (current.isEmpty()) return
        val cursor = selectionStart.coerceIn(0, current.length)
        val lineStart = if (cursor == 0) 0 else current.lastIndexOf('\n', cursor - 1) + 1
        val lineEndIdx = current.indexOf('\n', cursor).let { if (it == -1) current.length else it }
        val lineText = current.substring(lineStart, lineEndIdx)
        val updated = current.substring(0, lineEndIdx) + "\n" + lineText + current.substring(lineEndIdx)
        val offsetInLine = cursor - lineStart
        applyAtomicEdit(updated, lineEndIdx + 1 + offsetInLine)
    }

    fun moveCurrentLine(direction: Int) {
        val current = text?.toString() ?: ""
        if (current.isEmpty()) return
        val lines = current.split('\n').toMutableList()
        val cursor = selectionStart.coerceIn(0, current.length)

        var lineIdx = 0
        var acc = 0
        for (i in lines.indices) {
            val end = acc + lines[i].length
            if (cursor <= end || i == lines.lastIndex) {
                lineIdx = i
                break
            }
            acc = end + 1
        }
        val targetIdx = lineIdx + direction
        if (targetIdx !in lines.indices) return

        val offsetInLine = (cursor - acc).coerceIn(0, lines[lineIdx].length)
        val temp = lines[lineIdx]
        lines[lineIdx] = lines[targetIdx]
        lines[targetIdx] = temp

        val updated = lines.joinToString("\n")
        var newCursor = 0
        for (i in 0 until targetIdx) newCursor += lines[i].length + 1
        newCursor += offsetInLine.coerceIn(0, lines[targetIdx].length)
        applyAtomicEdit(updated, newCursor)
    }

    fun goToLine(line: Int, column: Int = 0) {
        val content = text?.toString() ?: return
        if (content.isEmpty()) return
        val lines = content.split('\n')
        val clampedLine = line.coerceIn(1, max(1, lines.size))
        var offset = 0
        for (i in 0 until clampedLine - 1) offset += lines[i].length + 1
        val lineLen = lines.getOrElse(clampedLine - 1) { "" }.length
        val clampedCol = column.coerceIn(0, lineLen)
        val pos = (offset + clampedCol).coerceIn(0, content.length)

        suppressWatcher = true
        try {
            setSelection(pos)
        } finally {
            suppressWatcher = false
        }
        requestFocus()
        postWhileActive {
            bringPointIntoView(pos)
            invalidate()
        }
    }

    fun findNext(query: String, fromIndex: Int = selectionEnd.coerceAtLeast(0)): Int {
        if (query.isEmpty()) return -1
        val content = text?.toString() ?: return -1
        val start = fromIndex.coerceIn(0, content.length)
        var idx = content.indexOf(query, start)
        if (idx == -1 && start > 0) idx = content.indexOf(query, 0)
        if (idx != -1) {
            requestFocus()
            setSelection(idx, idx + query.length)
        }
        return idx
    }

    fun findPrevious(query: String, fromIndex: Int = selectionStart): Int {
        if (query.isEmpty()) return -1
        val content = text?.toString() ?: return -1
        val start = (fromIndex - 1).coerceIn(0, content.length)
        var idx = content.lastIndexOf(query, start)
        if (idx == -1 && fromIndex < content.length) idx = content.lastIndexOf(query)
        if (idx != -1) {
            requestFocus()
            setSelection(idx, idx + query.length)
        }
        return idx
    }

    fun findAllMatches(query: String): List<Int> {
        if (query.isEmpty()) return emptyList()
        val content = text?.toString() ?: return emptyList()
        val result = ArrayList<Int>()
        var idx = content.indexOf(query, 0)
        while (idx != -1) {
            result.add(idx)
            idx = content.indexOf(query, idx + query.length)
        }
        return result
    }

    fun selectRange(start: Int, end: Int) {
        val len = text?.length ?: return
        val s = start.coerceIn(0, len)
        val e = end.coerceIn(s, len)
        suppressWatcher = true
        try {
            setSelection(s, e)
        } finally {
            suppressWatcher = false
        }
        requestFocus()
        postWhileActive {
            bringPointIntoView(e)
            invalidate()
        }
    }

    fun replaceCurrentMatch(query: String, replacement: String): Boolean {
        if (query.isEmpty()) return false
        val current = text?.toString() ?: return false
        val start = selectionStart.coerceIn(0, current.length)
        val end = selectionEnd.coerceIn(start, current.length)
        if (current.substring(start, end) != query) return findNext(query, end) != -1
        val updated = current.substring(0, start) + replacement + current.substring(end)
        val newCursor = start + replacement.length
        applyAtomicEdit(updated, newCursor)
        findNext(query, newCursor)
        return true
    }

    fun replaceAllMatches(query: String, replacement: String): Int {
        if (query.isEmpty()) return 0
        val current = text?.toString() ?: return 0
        var count = 0
        var idx = 0
        val sb = StringBuilder(current.length)
        while (idx < current.length) {
            val found = current.indexOf(query, idx)
            if (found == -1) {
                sb.append(current, idx, current.length)
                break
            }
            sb.append(current, idx, found)
            sb.append(replacement)
            count++
            idx = found + query.length
        }
        if (count > 0) applyAtomicEdit(sb.toString(), selectionStart.coerceIn(0, sb.length))
        return count
    }

    fun toggleCommentSelection() {
        val current = text?.toString() ?: return
        val selStart = selectionStart.coerceIn(0, current.length)
        val selEnd = selectionEnd.coerceIn(0, current.length)
        val start = min(selStart, selEnd)
        val end = max(selStart, selEnd)

        val lineStart = if (start == 0) 0 else current.lastIndexOf('\n', start - 1) + 1
        val lineEnd = current.indexOf('\n', end).let { if (it == -1) current.length else it }
        val block = current.substring(lineStart, lineEnd)
        val lines = block.split('\n')
        val nonEmpty = lines.filter { it.isNotBlank() }
        val allCommented = nonEmpty.isNotEmpty() && nonEmpty.all { it.trimStart().startsWith("//") }

        val newLines = lines.map { line ->
            if (line.isBlank()) line
            else if (allCommented) {
                val idx = line.indexOf("//")
                if (idx >= 0) line.removeRange(idx, idx + 2) else line
            } else {
                val indentLen = line.takeWhile { it == ' ' || it == '\t' }.length
                line.substring(0, indentLen) + "// " + line.substring(indentLen)
            }
        }

        val newBlock = newLines.joinToString("\n")
        val updated = current.substring(0, lineStart) + newBlock + current.substring(lineEnd)
        val delta = newBlock.length - block.length
        val newStart = (start + delta).coerceIn(0, updated.length)
        val newEnd = (end + delta).coerceIn(0, updated.length)
        applyAtomicEditWithSelection(updated, newStart, newEnd)
    }

    fun getIdentifierAtCursor(): String? {
        val content = text?.toString() ?: return null
        return CppCodeAnalyzer.getIdentifierAtCursor(content, selectionStart)
    }

    fun getSelectedOrIdentifierAtCursor(): String? {
        val content = text?.toString() ?: return null
        return CppCodeAnalyzer.getSelectedOrIdentifierAtCursor(content, selectionStart, selectionEnd)
    }

    fun findSymbolOccurrences(name: String): List<SymbolMatch> {
        val content = text?.toString() ?: return emptyList()
        return CppCodeAnalyzer.findSymbolOccurrences(content, name)
    }

    fun countSymbolOccurrences(name: String): Int = findSymbolOccurrences(name).size

    fun listFunctionsAndIncludes(): List<NavItem> {
        val content = text?.toString() ?: return emptyList()
        return CppCodeAnalyzer.listFunctionsAndIncludes(content)
    }

    fun renameSymbol(oldName: String, newName: String): Int {
        val content = text?.toString() ?: return 0
        val result = CppCodeAnalyzer.renameSymbol(content, oldName, newName)
        if (result.replacements < 0) return -1
        if (result.replacements > 0) {
            val pos = selectionStart.coerceIn(0, result.text.length)
            applyAtomicEdit(result.text, pos)
        }
        return result.replacements
    }

    fun insertAutocomplete(suggestion: String, start: Int, end: Int) {
        val current = text?.toString() ?: return
        val s = start.coerceIn(0, current.length)
        val e = end.coerceIn(s, current.length)
        val updated = current.substring(0, s) + suggestion + current.substring(e)
        val newCursor = (s + suggestion.length).coerceIn(0, updated.length)
        applyAtomicEdit(updated, newCursor)
        autocomplete?.dismiss()
    }

    fun insertHeaderAutocomplete(header: String, start: Int, end: Int) {
        val current = text?.toString() ?: return
        val s = start.coerceIn(0, current.length)
        val e = end.coerceIn(s, current.length)
        val hasClosing = e < current.length && current[e] == '>'
        val afterIndex = if (hasClosing) e + 1 else e
        val updated = current.substring(0, s) + header + ">" + current.substring(afterIndex)
        val newCursor = (s + header.length + 1).coerceIn(0, updated.length)
        applyAtomicEdit(updated, newCursor)
        autocomplete?.dismiss()
    }

    fun dismissAutocomplete() {
        autocomplete?.dismiss()
    }

    fun refreshCodeDecorations() {
        scheduleDecorations()
    }

    private fun scheduleDecorations() {
        if (isDisposed) return
        decorationRunnable?.let { decorationHandler.removeCallbacks(it) }
        val runnable = Runnable { applyCodeDecorations() }
        decorationRunnable = runnable
        decorationHandler.postDelayed(runnable, 60L)
    }

    private fun applyCodeDecorations() {
        if (isDisposed) return
        val editable = text ?: return
        val snapshot = editable.toString()
        val generation = ++decorationGeneration

        computeFoldMap(snapshot)

        val cursor = selectionStart.coerceIn(0, snapshot.length)
        val (open, close) = findBracketPairNear(snapshot, cursor)
        bracketMatchOpenOffset = open
        bracketMatchCloseOffset = close

        recomputeHiddenRanges()
        applyBracketMatchSpans(editable, open, close, generation)
        if (collapsedFoldStarts.isNotEmpty()) {
            applyFoldSpans()
        }

        postWhileActive {
            if (generation != decorationGeneration || isDisposed) return@postWhileActive
            invalidate()
        }
    }

    private fun computeFoldMap(content: String) {
        foldMap.clear()
        val stack = ArrayDeque<Int>()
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
                if (c == '\n') {
                    inLineComment = false
                    line++
                }
                i++
                continue
            }
            if (inBlockComment) {
                if (c == '*' && i + 1 < n && content[i + 1] == '/') {
                    inBlockComment = false
                    i += 2
                    continue
                }
                if (c == '\n') line++
                i++
                continue
            }
            if (inString) {
                if (c == '\\' && i + 1 < n) { i += 2; continue }
                if (c == '\n') { inString = false; line++; i++; continue }
                if (c == '"') inString = false
                i++
                continue
            }
            if (inChar) {
                if (c == '\\' && i + 1 < n) { i += 2; continue }
                if (c == '\n') { inChar = false; line++; i++; continue }
                if (c == '\'') inChar = false
                i++
                continue
            }
            if (c == '/' && i + 1 < n && content[i + 1] == '/') { inLineComment = true; i += 2; continue }
            if (c == '/' && i + 1 < n && content[i + 1] == '*') { inBlockComment = true; i += 2; continue }
            if (c == '"') { inString = true; i++; continue }
            if (c == '\'') { inChar = true; i++; continue }
            if (c == '{') {
                stack.addLast(line)
            } else if (c == '}') {
                if (stack.isNotEmpty()) {
                    val openLine = stack.removeLast()
                    foldMap[openLine] = i
                }
            }
            if (c == '\n') line++
            i++
        }
    }

    private fun findBracketPairNear(content: String, cursor: Int): Pair<Int, Int> {
        val n = content.length
        if (n == 0) return -1 to -1
        val candidates = intArrayOf(cursor, cursor - 1)
        for (idx in candidates) {
            if (idx < 0 || idx >= n) continue
            val c = content[idx]
            if (c !in BRACKETS) continue
            val match = findMatching(content, idx)
            if (match >= 0) {
                return if (idx < match) idx to match else match to idx
            }
        }
        return -1 to -1
    }

    private fun findMatching(content: String, offset: Int): Int {
        val c = content[offset]
        val openChar: Char
        val closeChar: Char
        val forward: Boolean
        when (c) {
            '(' -> { openChar = '('; closeChar = ')'; forward = true }
            ')' -> { openChar = '('; closeChar = ')'; forward = false }
            '[' -> { openChar = '['; closeChar = ']'; forward = true }
            ']' -> { openChar = '['; closeChar = ']'; forward = false }
            '{' -> { openChar = '{'; closeChar = '}'; forward = true }
            '}' -> { openChar = '{'; closeChar = '}'; forward = false }
            else -> return -1
        }
        var depth = 0
        var i = offset
        val n = content.length
        while (i in 0 until n) {
            val ch = content[i]
            if (forward) {
                if (ch == openChar) depth++
                else if (ch == closeChar) {
                    depth--
                    if (depth == 0) return i
                }
                i++
            } else {
                if (ch == closeChar) depth++
                else if (ch == openChar) {
                    depth--
                    if (depth == 0) return i
                }
                i--
            }
        }
        return -1
    }

    private fun applyBracketMatchSpans(editable: Editable, open: Int, close: Int, generation: Int) {
        suppressWatcher = true
        try {
            val existing = editable.getSpans(0, editable.length, BracketMatchSpan::class.java)
            for (span in existing) editable.removeSpan(span)
            if (generation != decorationGeneration) return
            val len = editable.length
            if (open in 0 until len) {
                editable.setSpan(
                    BracketMatchSpan(bracketMatchBgColor),
                    open, (open + 1).coerceAtMost(len),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
            if (close in 0 until len && close != open) {
                editable.setSpan(
                    BracketMatchSpan(bracketMatchBgColor),
                    close, (close + 1).coerceAtMost(len),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        } finally {
            suppressWatcher = false
        }
    }

    private fun clearBracketMatch() {
        bracketMatchOpenOffset = -1
        bracketMatchCloseOffset = -1
        val editable = text ?: return
        suppressWatcher = true
        try {
            val existing = editable.getSpans(0, editable.length, BracketMatchSpan::class.java)
            for (span in existing) editable.removeSpan(span)
        } finally {
            suppressWatcher = false
        }
    }

    private fun copySelectionOrIdentifier() {
        val content = text?.toString() ?: return
        val s = selectionStart.coerceIn(0, content.length)
        val e = selectionEnd.coerceIn(0, content.length)
        val toCopy = if (e > s) content.substring(s, e)
        else getSelectedOrIdentifierAtCursor() ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("CppEditor", toCopy))
    }

    private fun pasteFromClipboard() {
        val clip = clipboard.primaryClip ?: return
        if (clip.itemCount == 0) return
        val pasteText = clip.getItemAt(0).coerceToText(context)?.toString() ?: return
        val editable = text ?: return
        val start = selectionStart.coerceIn(0, editable.length)
        val end = selectionEnd.coerceIn(start, editable.length)
        editable.replace(start, end, pasteText)
        setSelection((start + pasteText.length).coerceIn(0, editable.length))
        onDocumentModified?.invoke()
        scheduleSyntaxHighlight()
        scheduleDecorations()
        postWhileActive {
            updateGutterWidth()
            ensureCursorVisible()
        }
    }

    fun adjustFontSize(deltaSp: Float) {
        currentTextSizeSp = (currentTextSizeSp + deltaSp).coerceIn(10f, 24f)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, currentTextSizeSp)
        updateMetrics()
        updateGutterWidth()
        requestLayout()
        invalidate()
    }

    fun getFontSizeSp(): Float = currentTextSizeSp

    fun markDiagnostics(map: Map<Int, Int>) {
        diagnosticLineColors.clear()
        diagnosticLineColors.putAll(map)
        invalidate()
    }

    fun clearDiagnostics() {
        diagnosticLineColors.clear()
        invalidate()
    }

    private fun scheduleAutocomplete() {
        if (isDisposed) return
        autocompleteRunnable?.let { autocompleteHandler.removeCallbacks(it) }
        val runnable = Runnable {
            if (!isDisposed) autocomplete?.refresh()
        }
        autocompleteRunnable = runnable
        autocompleteHandler.postDelayed(runnable, 100L)
    }

    private fun scheduleSyntaxHighlight() {
        if (isDisposed) return
        highlightRunnable?.let { highlightHandler.removeCallbacks(it) }
        val runnable = Runnable { applySyntaxHighlightingAsync() }
        highlightRunnable = runnable
        highlightHandler.postDelayed(runnable, 120L)
    }

    private fun postWhileActive(delayMillis: Long = 0L, action: () -> Unit) {
        if (isDisposed) return
        lateinit var callback: Runnable
        callback = Runnable {
            synchronized(postedCallbacksLock) {
                postedCallbacks.remove(callback)
            }
            if (!isDisposed) action()
        }
        synchronized(postedCallbacksLock) {
            if (isDisposed) return
            postedCallbacks.add(callback)
            val accepted = if (delayMillis > 0L) {
                postDelayed(callback, delayMillis)
            } else {
                post(callback)
            }
            if (!accepted) postedCallbacks.remove(callback)
        }
    }

    private fun cancelPostedCallbacks() {
        val callbacks = synchronized(postedCallbacksLock) {
            postedCallbacks.toList().also { postedCallbacks.clear() }
        }
        callbacks.forEach { removeCallbacks(it) }
    }

    private fun ensureHighlightExecutor() {
        if (highlightExecutor.isShutdown) {
            highlightExecutor = Executors.newSingleThreadExecutor()
        }
    }

    private fun applySyntaxHighlightingAsync() {
        if (isDisposed) return
        val editable = text ?: return
        val snapshot = editable.toString()
        val generation = ++highlightGeneration
        ensureHighlightExecutor()

        if (snapshot.length > LARGE_FILE_THRESHOLD) {
            val layout = this.layout ?: return
            val firstVisible = layout.getLineForVertical(max(0, scrollY))
            val lastVisible = layout.getLineForVertical(min(layout.height, scrollY + height))
            val startLine = max(0, firstVisible - VISIBLE_MARGIN_LINES)
            val endLine = min(layout.lineCount - 1, lastVisible + VISIBLE_MARGIN_LINES)
            val startOffset = layout.getLineStart(startLine).coerceIn(0, snapshot.length)
            val endOffset = layout.getLineEnd(endLine).coerceIn(startOffset, snapshot.length)
            val visibleText = snapshot.substring(startOffset, endOffset)

            highlightExecutor.execute {
                val spans = CppSyntaxHighlighter.computeSpans(visibleText)
                postWhileActive {
                    if (generation != highlightGeneration) return@postWhileActive
                    val current = text ?: return@postWhileActive
                    if (current.length != snapshot.length) return@postWhileActive
                    applySpansToRange(current, spans, startOffset, endOffset)
                }
            }
        } else {
            highlightExecutor.execute {
                val spans = CppSyntaxHighlighter.computeSpans(snapshot)
                postWhileActive {
                    if (generation != highlightGeneration) return@postWhileActive
                    val current = text ?: return@postWhileActive
                    if (current.length != snapshot.length) return@postWhileActive
                    applySpansToEditable(current, spans)
                }
            }
        }
    }

    private fun applySpansToEditable(
        editable: Editable,
        spans: List<CppSyntaxHighlighter.SyntaxSpan>
    ) {
        suppressWatcher = true
        try {
            val existing = editable.getSpans(0, editable.length, CppColorSpan::class.java)
            for (span in existing) editable.removeSpan(span)
            val len = editable.length
            for (s in spans) {
                val start = s.start.coerceIn(0, len)
                val end = s.end.coerceIn(start, len)
                if (start < end) {
                    editable.setSpan(
                        CppColorSpan(s.color), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
            }
        } finally {
            suppressWatcher = false
        }
    }

    private fun applySpansToRange(
        editable: Editable,
        spans: List<CppSyntaxHighlighter.SyntaxSpan>,
        baseOffset: Int,
        endOffset: Int
    ) {
        suppressWatcher = true
        try {
            val existing = editable.getSpans(baseOffset, endOffset, CppColorSpan::class.java)
            for (span in existing) editable.removeSpan(span)
            val len = editable.length
            for (s in spans) {
                val start = (s.start + baseOffset).coerceIn(0, len)
                val end = (s.end + baseOffset).coerceIn(start, len)
                if (start < end) {
                    editable.setSpan(
                        CppColorSpan(s.color), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
            }
        } finally {
            suppressWatcher = false
        }
    }

    private class CppColorSpan(color: Int) : ForegroundColorSpan(color)
    private class BracketMatchSpan(color: Int) : BackgroundColorSpan(color)
    private class FoldZeroHeightSpan : LineHeightSpan {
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
    }

    private class FoldCollapseSpan(
        private val bgColor: Int,
        private val textColor: Int
    ) : ReplacementSpan() {
        private val label = " ... }"
        override fun getSize(
            paint: Paint,
            text: CharSequence?,
            start: Int,
            end: Int,
            fm: Paint.FontMetricsInt?
        ): Int = (paint.measureText(label) + 12f).toInt()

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
        ) {
            val width = paint.measureText(label) + 12f
            val prevColor = paint.color
            paint.color = bgColor
            canvas.drawRoundRect(x, top.toFloat() + 2f, x + width, bottom.toFloat() - 2f, 6f, 6f, paint)
            paint.color = textColor
            canvas.drawText(label, x + 6f, y.toFloat(), paint)
            paint.color = prevColor
        }
    }

    private fun updateMetrics() {
        val textSizePx = paint.textSize
        if (textSizePx > 0f) {
            lineNumberPaint.textSize = textSizePx * 0.85f
            activeLineNumberPaint.textSize = textSizePx * 0.85f
            foldMarkerPaint.textSize = textSizePx * 0.9f
        }
        spaceWidth = paint.measureText(" ").let { if (it > 0f) it else textSizePx * 0.6f }
    }

    private fun updateGutterWidth() {
        val lines = max(1, lineCount)
        val digits = lines.toString().length
        val sample = "9".repeat(digits)
        lineNumberPaint.getTextBounds(sample, 0, sample.length, lineNumberRect)
        val newWidth = foldTouchWidthPx + gutterLeftMarginPx + lineNumberRect.width() + gutterRightGapPx
        val desiredLeftPadding = newWidth + textAfterGutterGapPx
        if (newWidth != lineNumberWidth || paddingLeft != desiredLeftPadding) {
            lineNumberWidth = newWidth
            setPadding(desiredLeftPadding, paddingTop, paddingRight, paddingBottom)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateMetrics()
        updateGutterWidth()
        postWhileActive {
            invalidate()
            ensureCursorVisible()
            postWhileActive(100L) { ensureCursorVisible() }
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (changed) {
            updateGutterWidth()
            postWhileActive {
                invalidate()
                ensureCursorVisible()
            }
        }
    }

    private fun getLineIndentLevel(layout: android.text.Layout, text: CharSequence, line: Int): Int {
        val start = layout.getLineStart(line)
        val end = layout.getLineEnd(line)
        var spaces = 0
        var i = start
        while (i < end) {
            val ch = text[i]
            if (ch == ' ') spaces += 1
            else if (ch == '\t') spaces += 4
            else break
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

        val layoutHeight = layout.height
        val topY = (scrollYPos - padTop).coerceAtLeast(0)
        val bottomY = (scrollYPos + height - padTop).coerceAtMost(layoutHeight)
        val lineCount = layout.lineCount
        val firstVisible = layout.getLineForVertical(topY).coerceIn(0, max(0, lineCount - 1))
        val lastVisible = layout.getLineForVertical(bottomY).coerceIn(firstVisible, max(0, lineCount - 1))

        for (line in firstVisible..lastVisible) {
            val diagColor = diagnosticLineColors[line + 1] ?: continue
            val lineTop = (padTop + layout.getLineTop(line) - scrollYPos).toFloat()
            val lineBottom = (padTop + layout.getLineBottom(line) - scrollYPos).toFloat()
            diagnosticBgPaint.color = (diagColor and 0x00FFFFFF) or 0x30000000
            canvas.drawRect(
                lineNumberWidth.toFloat(),
                lineTop,
                width.toFloat(),
                lineBottom,
                diagnosticBgPaint
            )
        }

        val activeLineTop = padTop + layout.getLineTop(cursorLine) - scrollYPos
        val activeLineBottom = padTop + layout.getLineBottom(cursorLine) - scrollYPos
        canvas.drawRect(
            lineNumberWidth.toFloat(),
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
            while (blockStart > 0 && getLineIndentLevel(layout, contentText, blockStart - 1) >= targetIndent) blockStart--
            while (blockEnd + 1 < lineCount && getLineIndentLevel(layout, contentText, blockEnd + 1) >= targetIndent) blockEnd++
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

        super.onDraw(canvas)

        val gutterRight = lineNumberWidth.toFloat()
        val markerCenterX = foldTouchWidthPx * 0.5f
        val numberRight = gutterRight - gutterRightGapPx
        canvas.save()
        canvas.clipRect(0f, 0f, gutterRight, height.toFloat())
        canvas.drawColor(gutterBgColor)

        canvas.drawRect(0f, activeLineTop.toFloat(), gutterRight, activeLineBottom.toFloat(), activeLineFillPaint)
        canvas.drawRect(0f, activeLineTop.toFloat(), dpToPx(3f), activeLineBottom.toFloat(), activeLineAccentPaint)

        canvas.drawLine(
            gutterRight - dpToPx(0.5f), 0f,
            gutterRight - dpToPx(0.5f), height.toFloat(),
            gutterBorderPaint
        )

        for (line in firstVisible..lastVisible) {
            if (line < 0 || line >= lineCount) continue
            val baseline = (padTop + layout.getLineBaseline(line) - scrollYPos).toFloat()
            val lineNumber = line + 1
            val numberStr = lineNumber.toString()
            val numberPaint = if (line == cursorLine) activeLineNumberPaint else lineNumberPaint
            canvas.drawText(numberStr, numberRight, baseline, numberPaint)

            if (foldMap.containsKey(lineNumber)) {
                val collapsed = collapsedFoldStarts.contains(lineNumber)
                val marker = if (collapsed) "▸" else "▾"
                canvas.drawText(marker, markerCenterX, baseline, foldMarkerPaint)
            }
        }
        canvas.restore()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        highlightGeneration++
        decorationGeneration++
        cancelPostedCallbacks()
        autocompleteHandler.removeCallbacksAndMessages(null)
        autocompleteRunnable = null
        autocomplete?.dismiss()
        highlightHandler.removeCallbacksAndMessages(null)
        highlightRunnable = null
        decorationHandler.removeCallbacksAndMessages(null)
        decorationRunnable = null
        scrollHighlightPending = false
        if (!highlightExecutor.isShutdown) highlightExecutor.shutdownNow()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!isDisposed) ensureHighlightExecutor()
    }

    fun cleanup() {
        if (isDisposed) return
        isDisposed = true
        highlightGeneration++
        decorationGeneration++
        cancelPostedCallbacks()
        autocompleteHandler.removeCallbacksAndMessages(null)
        autocompleteRunnable = null
        autocomplete?.dismiss()
        highlightHandler.removeCallbacksAndMessages(null)
        highlightRunnable = null
        decorationHandler.removeCallbacksAndMessages(null)
        decorationRunnable = null
        if (!highlightExecutor.isShutdown) highlightExecutor.shutdownNow()
    }

    private fun dpToPx(dp: Float): Float = dp * resources.displayMetrics.density

    private fun spToPx(sp: Float): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics
    )

    companion object {
        private val BRACKETS = charArrayOf('(', ')', '[', ']', '{', '}')
    }
}

private const val ACTION_RENAME = 1001
private const val ACTION_COPY = 1002
private const val ACTION_PASTE = 1003
private const val LARGE_FILE_THRESHOLD = 50_000
private const val VISIBLE_MARGIN_LINES = 30
