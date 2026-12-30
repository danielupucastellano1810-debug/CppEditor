package com.example.cppeditor

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.AttributeSet
import android.util.TypedValue
import android.view.ActionMode
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.widget.OverScroller
import androidx.appcompat.widget.AppCompatEditText
import com.example.cppeditor.editor.BufferSearchEngine
import com.example.cppeditor.editor.EditorAutocomplete
import com.example.cppeditor.editor.EditorSyntaxController
import com.example.cppeditor.editor.SearchMatch
import com.example.cppeditor.language.FallbackSymbolSupport
import com.example.cppeditor.language.LanguageSupport
import com.example.cppeditor.language.NavSymbolItem
import com.example.cppeditor.language.PlainTextLanguage
import com.example.cppeditor.language.SymbolOccurrence
import com.example.cppeditor.language.SymbolSupport
import kotlin.math.abs
import kotlin.math.max

class EditorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = android.R.attr.editTextStyle
) : AppCompatEditText(context, attrs, defStyleAttr) {

    var onDocumentModified: (() -> Unit)? = null
    var onRequestRenameSymbol: ((String) -> Unit)? = null
    var onCursorChanged: ((Int, Int) -> Unit)? = null

    private var currentLanguageSupport: LanguageSupport = PlainTextLanguage
    private var suppressWatcher = false
    private var isReadOnly = false
    private var lastKnownTextLength = 0
    private var lastInsertedChar: Char? = null
    private var currentTextSizeSp = 11f
    private var isTyping = false
    private var editorInitialized = false
    @Volatile private var isDisposed = false

    private val postedCallbacksLock = Any()
    private val postedCallbacks = HashSet<Runnable>()
    private val historyManager = EditorHistoryManager()

    private val foldController = EditorFoldController(this) { suppressWatcher = it }
    private val bracketMatcher = EditorBracketMatcher()
    private val syntaxController = EditorSyntaxController(
        editText = this,
        setSuppressWatcher = { suppressWatcher = it },
        isDisposed = { isDisposed },
        postWhileActive = { delay, action -> postWhileActive(delay, action) },
        onAfterSpansApplied = { editable ->
            if (!isDisposed) {
                val snapshot = editable.toString()
                foldController.computeFoldMap(snapshot)
                foldController.remapCollapsedFolds(snapshot)
                foldController.applyFoldSpans(editable)
                invalidate()
            }
        }
    )

    private val editorBgColor = Color.parseColor("#111419")
    private val activeLineColor = Color.parseColor("#1D232C")
    private val activeLineAccentColor = Color.parseColor("#4FB3C8")
    private val gutterBgColor = Color.parseColor("#181C22")
    private val gutterBorderColor = Color.parseColor("#2C333F")
    private val guideColor = Color.parseColor("#2C333F")
    private val activeGuideColor = Color.parseColor("#4B5B73")
    private val foldMarkerColor = Color.parseColor("#A6B1C2")

    private val lineNumberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#727E91")
        textSize = spToPx(9.5f)
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.RIGHT
    }
    private val activeLineNumberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E6ECF5")
        textSize = spToPx(9.5f)
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.RIGHT
    }
    private val foldMarkerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = foldMarkerColor
        textSize = spToPx(11.5f)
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
    private val diagnosticBgPaint = Paint().apply { style = Paint.Style.FILL }

    private val searchMatchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#383B82F6")
        style = Paint.Style.FILL
    }
    private val activeSearchMatchFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#55F59E0B")
        style = Paint.Style.FILL
    }
    private val activeSearchMatchBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F59E0B")
        style = Paint.Style.STROKE
        strokeWidth = dpToPx(1.35f)
    }
    private val searchHighlightRect = RectF()

    private var searchHighlights: List<SearchMatch> = emptyList()
    private var activeSearchHighlightIndex: Int = -1

    private val lineNumberRect = Rect()
    private val gutterLeftMarginPx: Int get() = dpToPx(6f).toInt()
    private val gutterRightGapPx: Int get() = dpToPx(10f).toInt()
    private val textAfterGutterGapPx: Int get() = dpToPx(6f).toInt()
    private val foldTouchWidthPx: Int get() = dpToPx(28f).toInt()

    private var lineNumberWidth: Int = dpToPx(64f).toInt()
    private var spaceWidth = 10f

    private val autocompleteHandler = Handler(Looper.getMainLooper())
    private var autocompleteRunnable: Runnable? = null
    private var autocomplete: EditorAutocomplete? = null

    private val decorationHandler = Handler(Looper.getMainLooper())
    private var decorationRunnable: Runnable? = null
    private var decorationGeneration = 0

    private val diagnosticLineColors = HashMap<Int, Int>()

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val minFlingVelocity = ViewConfiguration.get(context).scaledMinimumFlingVelocity
    private val maxFlingVelocity = ViewConfiguration.get(context).scaledMaximumFlingVelocity
    private val scroller = OverScroller(context)
    private var velocityTracker: VelocityTracker? = null

    private var downX = 0f
    private var downY = 0f
    private var lastPanX = 0f
    private var isHorizontalPanning = false
    private var touchStartedInFoldGutter = false

    private val clipboard: ClipboardManager
        get() = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    init {
        setBackgroundColor(editorBgColor)
        setTextColor(Color.parseColor("#E6ECF5"))
        setHintTextColor(Color.parseColor("#727E91"))
        highlightColor = Color.parseColor("#264F78")
        typeface = Typeface.MONOSPACE
        setTextSize(TypedValue.COMPLEX_UNIT_SP, currentTextSizeSp)
        isVerticalScrollBarEnabled = true
        isHorizontalScrollBarEnabled = true
        setHorizontallyScrolling(true)
        isLongClickable = true
        showSoftInputOnFocus = true

        inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS

        updateMetrics()
        updateGutterWidth()

        historyManager.reset(text?.toString() ?: "", selectionStart.coerceAtLeast(0))
        lastKnownTextLength = text?.length ?: 0

        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
                if (suppressWatcher || isReadOnly || !editorInitialized || isDisposed) return
                isTyping = true
                val len = s?.length ?: 0
                lastKnownTextLength = len
                historyManager.onBeforeChange(selectionStart.coerceIn(0, len))
            }

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (suppressWatcher || isReadOnly || !editorInitialized || isDisposed) return
                lastInsertedChar = if (count == 1 && s != null && start in 0 until s.length) s[start] else null
            }

            override fun afterTextChanged(s: Editable?) {
                if (suppressWatcher || isReadOnly || !editorInitialized || isDisposed || s == null) return

                val currentLen = s.length
                val isDeletion = currentLen < lastKnownTextLength
                val singleInsert = currentLen == lastKnownTextLength + 1 && lastInsertedChar != null

                if (singleInsert) {
                    EditorEditActions.handleAutoIndentAndPairs(
                        s = s,
                        cursor = selectionStart.coerceIn(0, s.length),
                        setSelection = { setSelection(it) },
                        setSuppressWatcher = { suppressWatcher = it }
                    )
                }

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
                notifyCursorPosition(selectionStart)
                onDocumentModified?.invoke()
                syntaxController.schedule()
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
                if (!isReadOnly) {
                    menu?.add(0, ACTION_RENAME, 0, "Renombrar variable")
                }
                menu?.add(0, ACTION_COPY, 1, "Copiar")
                if (!isReadOnly) {
                    menu?.add(0, ACTION_PASTE, 2, "Pegar")
                }
                return true
            }

            override fun onPrepareActionMode(mode: ActionMode?, menu: Menu?): Boolean = true

            override fun onActionItemClicked(mode: ActionMode?, item: MenuItem?): Boolean = when (item?.itemId) {
                ACTION_RENAME -> {
                    if (!isReadOnly) onRequestRenameSymbol?.invoke(getSelectedOrIdentifierAtCursor() ?: "")
                    mode?.finish()
                    true
                }
                ACTION_COPY -> {
                    copySelectionOrIdentifier()
                    mode?.finish()
                    true
                }
                ACTION_PASTE -> {
                    if (!isReadOnly) pasteFromClipboard()
                    mode?.finish()
                    true
                }
                else -> false
            }

            override fun onDestroyActionMode(mode: ActionMode?) {}
        })

        autocomplete = EditorAutocomplete(context, this)
        syntaxController.setLanguageSupport(currentLanguageSupport, reschedule = false)
        isSaveEnabled = false
        editorInitialized = true
    }

    fun setReadOnly(readOnly: Boolean) {
        isReadOnly = readOnly
        showSoftInputOnFocus = !readOnly
        isCursorVisible = !readOnly
        isLongClickable = !readOnly
        setTextIsSelectable(true)
        if (readOnly) {
            clearFocus()
            autocomplete?.dismiss()
        } else {
            isFocusable = true
            isFocusableInTouchMode = true
        }
        invalidate()
    }

    fun isReadOnly(): Boolean = isReadOnly

    fun setSearchHighlights(matches: List<SearchMatch>, activeIndex: Int) {
        searchHighlights = matches
        activeSearchHighlightIndex = activeIndex
        invalidate()
    }

    fun clearSearchHighlights() {
        searchHighlights = emptyList()
        activeSearchHighlightIndex = -1
        invalidate()
    }

    fun scrollToOffsetPreview(offset: Int) {
        val layout = layout ?: return
        val len = text?.length ?: return
        val safe = offset.coerceIn(0, len)
        val line = layout.getLineForOffset(safe)
        val targetY = (layout.getLineTop(line) - height / 3).coerceAtLeast(0)
        scrollTo(scrollX, targetY)
        invalidate()
    }

    fun setLanguageSupport(support: LanguageSupport) {
        currentLanguageSupport = support
        syntaxController.setLanguageSupport(support, reschedule = !isDisposed)
    }

    fun getLanguageSupport(): LanguageSupport = currentLanguageSupport

    private fun adjustSelectionForCollapsedFoldBeforeEnter() {
        val editable = text ?: return
        val cursor = selectionStart.coerceIn(0, editable.length)
        val content = editable.toString()
        val target = foldController.getOffsetAfterCollapsedFoldIfAtStartLineEnd(cursor, content)
        if (target >= 0 && target != cursor) {
            setSelectionSilently(target)
        }
    }

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val base = super.onCreateInputConnection(outAttrs) ?: return null
        return object : InputConnectionWrapper(base, true) {
            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                if (isReadOnly) return false
                if (text != null && text.length == 1 && text[0] == '\n') {
                    adjustSelectionForCollapsedFoldBeforeEnter()
                }
                return super.commitText(text, newCursorPosition)
            }

            override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
                if (isReadOnly) return false
                return super.setComposingText(text, newCursorPosition)
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                if (isReadOnly) return false
                return super.deleteSurroundingText(beforeLength, afterLength)
            }

            override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean {
                if (isReadOnly) return false
                return super.deleteSurroundingTextInCodePoints(beforeLength, afterLength)
            }

            override fun performContextMenuAction(id: Int): Boolean {
                if (isReadOnly && (id == android.R.id.paste || id == android.R.id.cut)) {
                    return false
                }
                return super.performContextMenuAction(id)
            }

            override fun sendKeyEvent(event: KeyEvent?): Boolean {
                if (isReadOnly && event != null && event.action == KeyEvent.ACTION_DOWN) {
                    val isNavKey = event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT ||
                        event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT ||
                        event.keyCode == KeyEvent.KEYCODE_DPAD_UP ||
                        event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                    if (!isNavKey) return false
                }
                if (event != null && event.action == KeyEvent.ACTION_DOWN &&
                    (event.keyCode == KeyEvent.KEYCODE_ENTER || event.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)
                ) {
                    adjustSelectionForCollapsedFoldBeforeEnter()
                }
                return super.sendKeyEvent(event)
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (isReadOnly) {
            val isNavKey = keyCode == KeyEvent.KEYCODE_DPAD_LEFT ||
                keyCode == KeyEvent.KEYCODE_DPAD_RIGHT ||
                keyCode == KeyEvent.KEYCODE_DPAD_UP ||
                keyCode == KeyEvent.KEYCODE_DPAD_DOWN
            if (!isNavKey) return true
            return super.onKeyDown(keyCode, event)
        }

        if ((keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) &&
            event?.action == KeyEvent.ACTION_DOWN
        ) {
            adjustSelectionForCollapsedFoldBeforeEnter()
        }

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
        if (event == null) return super.onTouchEvent(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!scroller.isFinished) scroller.abortAnimation()
                downX = event.x
                downY = event.y
                lastPanX = event.x
                isHorizontalPanning = false
                touchStartedInFoldGutter = event.x in 0f..foldTouchWidthPx.toFloat()

                initOrResetVelocityTracker()
                velocityTracker?.addMovement(event)

                if (touchStartedInFoldGutter && handleFoldMarkerTap(event.x, event.y)) {
                    return true
                }
                parent?.requestDisallowInterceptTouchEvent(false)
                return super.onTouchEvent(event)
            }

            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(event)
                if (touchStartedInFoldGutter) return true

                val dxFromDown = event.x - downX
                val dyFromDown = event.y - downY

                if (!isHorizontalPanning &&
                    abs(dxFromDown) > touchSlop &&
                    abs(dxFromDown) > abs(dyFromDown) * 1.35f
                ) {
                    isHorizontalPanning = true
                    lastPanX = event.x
                    autocomplete?.dismiss()
                    parent?.requestDisallowInterceptTouchEvent(true)

                    val cancelEvent = MotionEvent.obtain(event).apply {
                        action = MotionEvent.ACTION_CANCEL
                    }
                    super.onTouchEvent(cancelEvent)
                    cancelEvent.recycle()
                }

                if (isHorizontalPanning) {
                    val deltaX = (event.x - lastPanX).toInt()
                    lastPanX = event.x
                    val maxScrollX = computeMaxScrollX()
                    val targetX = (scrollX - deltaX).coerceIn(0, maxScrollX)
                    scrollTo(targetX, scrollY)
                    return true
                }

                return super.onTouchEvent(event)
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val wasPanning = isHorizontalPanning
                isHorizontalPanning = false
                touchStartedInFoldGutter = false
                parent?.requestDisallowInterceptTouchEvent(false)

                if (wasPanning) {
                    velocityTracker?.let { vt ->
                        vt.addMovement(event)
                        vt.computeCurrentVelocity(1000, maxFlingVelocity.toFloat())
                        val vx = vt.xVelocity
                        if (abs(vx) > minFlingVelocity) {
                            val maxScrollX = computeMaxScrollX()
                            scroller.fling(
                                scrollX,
                                scrollY,
                                (-vx).toInt(),
                                0,
                                0,
                                maxScrollX,
                                scrollY,
                                scrollY
                            )
                            postInvalidateOnAnimation()
                        }
                    }
                    recycleVelocityTracker()
                    return true
                }

                recycleVelocityTracker()
                return super.onTouchEvent(event)
            }
        }

        return super.onTouchEvent(event)
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            val oldX = scrollX
            val oldY = scrollY
            val x = scroller.currX
            val y = scroller.currY
            if (x != oldX || y != oldY) {
                scrollTo(x, y)
            }
            postInvalidateOnAnimation()
        } else {
            super.computeScroll()
        }
    }

    private fun computeMaxScrollX(): Int {
        val layout = layout ?: return 0
        var maxLineWidth = 0f
        for (i in 0 until layout.lineCount) {
            val w = layout.getLineWidth(i)
            if (w > maxLineWidth) maxLineWidth = w
        }
        val visibleWidth = (width - compoundPaddingLeft - compoundPaddingRight).coerceAtLeast(0)
        val totalContentWidth = (maxLineWidth + compoundPaddingLeft + dpToPx(24f)).toInt()
        return (totalContentWidth - visibleWidth).coerceAtLeast(0)
    }

    private fun initOrResetVelocityTracker() {
        if (velocityTracker == null) {
            velocityTracker = VelocityTracker.obtain()
        } else {
            velocityTracker?.clear()
        }
    }

    private fun recycleVelocityTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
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
        if (!foldController.hasFoldAtLine(lineNumber)) return false

        foldController.toggleFold(
            foldStartLine = lineNumber,
            onBeforeLayoutReset = { bracketMatcher.clear(text) { suppressWatcher = it } },
            onAfterLayoutReset = {
                text?.let {
                    bracketMatcher.applySpans(it, { suppressWatcher = it }, { true })
                }
                syntaxController.schedule(40L)
                updateGutterWidth()
            },
            onAfterFoldChanged = {
                syntaxController.schedule(0L)
                scheduleDecorations()
            }
        )
        return true
    }

    private fun setSelectionSilently(pos: Int) {
        val len = text?.length ?: return
        val safe = pos.coerceIn(0, len)
        suppressWatcher = true
        try {
            setSelection(safe)
        } finally {
            suppressWatcher = false
        }
    }

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        if (!editorInitialized || isDisposed) return

        val content = text?.toString() ?: ""
        val safePos = selStart.coerceIn(0, content.length)
        val currentLayout = layout
        if (currentLayout != null && !suppressWatcher && selStart == selEnd) {
            val line = currentLayout.getLineForOffset(safePos) + 1
            if (foldController.isLineHidden(line)) {
                var targetLine = line - 1
                while (targetLine > 1 && foldController.isLineHidden(targetLine)) {
                    targetLine--
                }
                val lineIdx = (targetLine - 1).coerceIn(0, currentLayout.lineCount - 1)
                val targetPos = currentLayout.getLineStart(lineIdx)
                setSelectionSilently(targetPos)
                notifyCursorPosition(targetPos)
                return
            }
        }

        notifyCursorPosition(selStart)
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
        if ((text?.length ?: 0) > 50_000) syntaxController.schedule(60L)
    }

    override fun onFocusChanged(focused: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(focused, direction, previouslyFocusedRect)
        if (!editorInitialized || isDisposed) return
        if (!focused) autocomplete?.dismiss()
    }

    fun notifyCursorPosition(offset: Int = selectionStart) {
        val content = text?.toString() ?: ""
        val safe = offset.coerceIn(0, content.length)
        var line = 1
        var lineStart = 0
        for (i in 0 until safe) {
            if (content[i] == '\n') {
                line++
                lineStart = i + 1
            }
        }
        val col = (safe - lineStart) + 1
        onCursorChanged?.invoke(line, col)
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
        notifyCursorPosition()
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
        notifyCursorPosition()
        foldController.clear()
        bracketMatcher.clear(text) { suppressWatcher = it }
        syntaxController.schedule()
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
        if (isReadOnly) return
        val currentText = text?.toString() ?: ""
        val prev = historyManager.undo(currentText, selectionStart.coerceIn(0, currentText.length)) ?: return
        restoreHistoryState(prev)
    }

    fun redo() {
        if (isReadOnly) return
        val currentText = text?.toString() ?: ""
        val next = historyManager.redo(currentText, selectionStart.coerceIn(0, currentText.length)) ?: return
        restoreHistoryState(next)
    }

    private fun restoreHistoryState(state: EditorHistoryManager.HistoryState) {
        suppressWatcher = true
        try {
            setText(state.text)
            val pos = state.selection.coerceIn(0, text?.length ?: 0)
            setSelection(pos)
            historyManager.updateSnapshot(state.text, pos)
            lastKnownTextLength = state.text.length
        } finally {
            suppressWatcher = false
        }
        notifyCursorPosition()
        onDocumentModified?.invoke()
        syntaxController.schedule()
        scheduleDecorations()
        postWhileActive {
            updateGutterWidth()
            ensureCursorVisible()
        }
    }

    private fun applyAtomicEdit(newText: String, newSelection: Int) {
        if (isReadOnly) return
        val currentText = text?.toString() ?: ""
        if (currentText == newText) return
        historyManager.recordAtomicEdit(currentText, selectionStart.coerceIn(0, currentText.length), newText, newSelection)
        suppressWatcher = true
        try {
            setText(newText)
            setSelection(newSelection.coerceIn(0, newText.length))
            lastKnownTextLength = newText.length
        } finally {
            suppressWatcher = false
        }
        notifyCursorPosition()
        onDocumentModified?.invoke()
        syntaxController.schedule()
        scheduleDecorations()
        postWhileActive {
            updateGutterWidth()
            ensureCursorVisible()
        }
    }

    private fun applyAtomicEditWithSelection(newText: String, selStart: Int, selEnd: Int) {
        if (isReadOnly) return
        val currentText = text?.toString() ?: ""
        if (currentText == newText) return
        historyManager.recordAtomicEdit(currentText, selectionStart.coerceIn(0, currentText.length), newText, selStart)
        suppressWatcher = true
        try {
            setText(newText)
            val s = selStart.coerceIn(0, newText.length)
            setSelection(s, selEnd.coerceIn(s, newText.length))
            lastKnownTextLength = newText.length
        } finally {
            suppressWatcher = false
        }
        notifyCursorPosition()
        onDocumentModified?.invoke()
        syntaxController.schedule()
        scheduleDecorations()
        postWhileActive {
            updateGutterWidth()
            ensureCursorVisible()
        }
    }

    fun replaceRangeAtomic(start: Int, end: Int, replacement: String): Int {
        if (isReadOnly) return selectionStart.coerceAtLeast(0)
        val current = text?.toString() ?: return 0
        val s = start.coerceIn(0, current.length)
        val e = end.coerceIn(s, current.length)
        cancelPendingAutocompleteAndDismiss()
        val updated = StringBuilder(current.length - (e - s) + replacement.length)
            .append(current, 0, s)
            .append(replacement)
            .append(current, e, current.length)
            .toString()
        val newCursor = (s + replacement.length).coerceIn(0, updated.length)
        applyAtomicEdit(updated, newCursor)
        return newCursor
    }

    fun insertIndentTab() {
        if (isReadOnly) return
        val editable = text ?: return
        val start = selectionStart.coerceIn(0, editable.length)
        val lineStart = editable.lastIndexOf('\n', start - 1) + 1
        val spaces = " ".repeat(4 - ((start - lineStart) % 4))
        editable.insert(start, spaces)
        setSelection(start + spaces.length)
    }

    fun outdentCurrentLine() {
        if (isReadOnly) return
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
        setSelection((selectionStart.coerceAtLeast(0) + delta).coerceIn(0, editable.length))
    }

    fun insertSnippet(snippetId: String) {
        if (isReadOnly) return
        val cursor = selectionStart.coerceIn(0, text?.length ?: 0)
        insertSnippetInRange(snippetId, cursor, cursor)
    }

    fun insertSnippetInRange(snippetId: String, start: Int, end: Int) {
        if (isReadOnly) return
        val current = text?.toString() ?: return
        val s = start.coerceIn(0, current.length)
        val e = end.coerceIn(s, current.length)
        val lineStart = if (s == 0) 0 else current.lastIndexOf('\n', s - 1) + 1
        val indent = current.substring(lineStart, s).takeWhile { it == ' ' || it == '\t' }
        val (snippet, cursorOffset) = EditorEditActions.snippet(snippetId, indent) ?: return
        applyAtomicEdit(current.substring(0, s) + snippet + current.substring(e), s + cursorOffset)
        cancelPendingAutocompleteAndDismiss()
    }

    fun duplicateCurrentLine() {
        if (isReadOnly) return
        val current = text?.toString() ?: return
        val (updated, cursor) = EditorEditActions.duplicateLine(current, selectionStart) ?: return
        applyAtomicEdit(updated, cursor)
    }

    fun moveCurrentLine(direction: Int) {
        if (isReadOnly) return
        val current = text?.toString() ?: return
        val (updated, cursor) = EditorEditActions.moveLine(current, selectionStart, direction) ?: return
        applyAtomicEdit(updated, cursor)
    }

    fun goToLine(line: Int, column: Int = 0) {
        val content = text?.toString() ?: return
        if (content.isEmpty()) return
        val lines = content.split('\n')
        val clampedLine = line.coerceIn(1, max(1, lines.size))
        var offset = 0
        for (i in 0 until clampedLine - 1) offset += lines[i].length + 1
        val pos = (offset + column.coerceIn(0, lines.getOrElse(clampedLine - 1) { "" }.length)).coerceIn(0, content.length)
        suppressWatcher = true
        try { setSelection(pos) } finally { suppressWatcher = false }
        notifyCursorPosition(pos)
        requestFocus()
        postWhileActive { bringPointIntoView(pos); invalidate() }
    }

    fun findNext(query: String, fromIndex: Int = selectionEnd.coerceAtLeast(0)): Int {
        if (query.isEmpty()) return -1
        val content = text?.toString() ?: return -1
        val start = fromIndex.coerceIn(0, content.length)
        var idx = content.indexOf(query, start)
        if (idx == -1 && start > 0) idx = content.indexOf(query, 0)
        if (idx != -1) { requestFocus(); setSelection(idx, idx + query.length) }
        return idx
    }

    fun findPrevious(query: String, fromIndex: Int = selectionStart): Int {
        if (query.isEmpty()) return -1
        val content = text?.toString() ?: return -1
        val start = (fromIndex - 1).coerceIn(0, content.length)
        var idx = content.lastIndexOf(query, start)
        if (idx == -1 && fromIndex < content.length) idx = content.lastIndexOf(query)
        if (idx != -1) { requestFocus(); setSelection(idx, idx + query.length) }
        return idx
    }

    fun findAllMatches(query: String): List<Int> {
        if (query.isEmpty()) return emptyList()
        val content = text?.toString() ?: return emptyList()
        val result = ArrayList<Int>()
        var idx = content.indexOf(query, 0)
        while (idx != -1) { result.add(idx); idx = content.indexOf(query, idx + query.length) }
        return result
    }

    fun selectRange(start: Int, end: Int) {
        val len = text?.length ?: return
        val s = start.coerceIn(0, len)
        val e = end.coerceIn(s, len)
        suppressWatcher = true
        try { setSelection(s, e) } finally { suppressWatcher = false }
        notifyCursorPosition(s)
        requestFocus()
        postWhileActive { bringPointIntoView(e); invalidate() }
    }

    fun replaceCurrentMatch(query: String, replacement: String): Boolean {
        if (isReadOnly || query.isEmpty()) return false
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

    fun replaceAllMatches(
        query: String,
        replacement: String,
        caseSensitive: Boolean = false,
        wholeWord: Boolean = false
    ): Int {
        if (isReadOnly) return 0
        val current = text?.toString() ?: return 0
        val matches = BufferSearchEngine.findMatches(
            text = current,
            query = query,
            caseSensitive = caseSensitive,
            wholeWord = wholeWord
        )
        if (matches.isEmpty()) return 0

        cancelPendingAutocompleteAndDismiss()
        val result = BufferSearchEngine.replaceAll(
            text = current,
            matches = matches,
            replacement = replacement
        )
        applyAtomicEditWithSelection(
            newText = result.newText,
            selStart = result.newSelectionStart,
            selEnd = result.newSelectionEnd
        )
        return result.replacedCount
    }

    fun toggleCommentSelection() {
        if (isReadOnly) return
        val current = text?.toString() ?: return
        val (updated, s, e) = EditorEditActions.toggleComment(current, selectionStart, selectionEnd)
        applyAtomicEditWithSelection(updated, s, e)
    }

    private fun symbolProvider(): SymbolSupport =
        currentLanguageSupport as? SymbolSupport ?: FallbackSymbolSupport

    fun getIdentifierAtCursor(): String? =
        text?.toString()?.let { symbolProvider().identifierAt(it, selectionStart) }

    fun getSelectedOrIdentifierAtCursor(): String? =
        text?.toString()?.let { symbolProvider().selectedOrIdentifierAt(it, selectionStart, selectionEnd) }

    fun findSymbolOccurrences(name: String): List<SymbolOccurrence> =
        text?.toString()?.let { symbolProvider().findOccurrences(it, name) } ?: emptyList()

    fun countSymbolOccurrences(name: String): Int = findSymbolOccurrences(name).size

    fun listOutlineSymbols(): List<NavSymbolItem> =
        text?.toString()?.let { symbolProvider().listOutline(it) } ?: emptyList()

    fun renameSymbol(oldName: String, newName: String): Int {
        if (isReadOnly) return 0
        val content = text?.toString() ?: return 0
        val res = symbolProvider().renameSymbol(content, oldName, newName)
        if (res.replacements < 0) return -1
        if (res.replacements > 0) applyAtomicEdit(res.text, selectionStart.coerceIn(0, res.text.length))
        return res.replacements
    }

    private fun cancelPendingAutocompleteAndDismiss() {
        autocompleteRunnable?.let { autocompleteHandler.removeCallbacks(it) }
        autocompleteRunnable = null
        autocomplete?.dismiss()
    }

    fun insertAutocomplete(suggestion: String, start: Int, end: Int) {
        if (isReadOnly) return
        val current = text?.toString() ?: return
        val s = start.coerceIn(0, current.length)
        val e = end.coerceIn(s, current.length)
        applyAtomicEdit(current.substring(0, s) + suggestion + current.substring(e), s + suggestion.length)
        cancelPendingAutocompleteAndDismiss()
    }

    fun insertHeaderAutocomplete(header: String, start: Int, end: Int) {
        if (isReadOnly) return
        val current = text?.toString() ?: return
        val s = start.coerceIn(0, current.length)
        val e = end.coerceIn(s, current.length)
        val replaceEnd = if (e < current.length && current[e] == '>') e + 1 else e
        val replacement = "$header>"
        applyAtomicEdit(
            current.substring(0, s) + replacement + current.substring(replaceEnd),
            s + replacement.length
        )
        cancelPendingAutocompleteAndDismiss()
    }

    fun dismissAutocomplete() = autocomplete?.dismiss()
    fun refreshCodeDecorations() = scheduleDecorations()

    private fun scheduleDecorations() {
        if (isDisposed) return
        decorationRunnable?.let { decorationHandler.removeCallbacks(it) }
        val r = Runnable { applyCodeDecorations() }
        decorationRunnable = r
        decorationHandler.postDelayed(r, 60L)
    }

    private fun applyCodeDecorations() {
        if (isDisposed) return
        val editable = text ?: return
        val snapshot = editable.toString()
        val gen = ++decorationGeneration

        foldController.computeFoldMap(snapshot)
        foldController.remapCollapsedFolds(snapshot)
        bracketMatcher.findPairNear(snapshot, selectionStart.coerceIn(0, snapshot.length))
        bracketMatcher.applySpans(editable, { suppressWatcher = it }, { gen == decorationGeneration })
        foldController.applyFoldSpans(editable)

        postWhileActive(0L) {
            if (gen == decorationGeneration && !isDisposed) invalidate()
        }
    }

    private fun copySelectionOrIdentifier() {
        val content = text?.toString() ?: return
        val s = selectionStart.coerceIn(0, content.length)
        val e = selectionEnd.coerceIn(s, content.length)
        val toCopy = if (e > s) content.substring(s, e) else getSelectedOrIdentifierAtCursor() ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("CppEditor", toCopy))
    }

    private fun pasteFromClipboard() {
        if (isReadOnly) return
        val clip = clipboard.primaryClip ?: return
        if (clip.itemCount == 0) return
        val pasteText = clip.getItemAt(0).coerceToText(context)?.toString() ?: return
        val editable = text ?: return
        val s = selectionStart.coerceIn(0, editable.length)
        val e = selectionEnd.coerceIn(s, editable.length)
        editable.replace(s, e, pasteText)
        setSelection((s + pasteText.length).coerceIn(0, editable.length))
        notifyCursorPosition()
        onDocumentModified?.invoke()
        syntaxController.schedule()
        scheduleDecorations()
        postWhileActive(0L) { updateGutterWidth(); ensureCursorVisible() }
    }

    fun adjustFontSize(deltaSp: Float) {
        currentTextSizeSp = (currentTextSizeSp + deltaSp).coerceIn(9f, 24f)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, currentTextSizeSp)
        updateMetrics()
        updateGutterWidth()
        requestLayout()
        invalidate()
    }

    fun getFontSizeSp(): Float = currentTextSizeSp
    fun markDiagnostics(map: Map<Int, Int>) { diagnosticLineColors.clear(); diagnosticLineColors.putAll(map); invalidate() }
    fun clearDiagnostics() { diagnosticLineColors.clear(); invalidate() }

    private fun scheduleAutocomplete() {
        if (isDisposed || isReadOnly) return
        autocompleteRunnable?.let { autocompleteHandler.removeCallbacks(it) }
        val r = Runnable { if (!isDisposed && !isReadOnly) autocomplete?.scheduleUpdate() }
        autocompleteRunnable = r
        autocompleteHandler.postDelayed(r, 100L)
    }

    private fun postWhileActive(delayMillis: Long = 0L, action: () -> Unit) {
        if (isDisposed) return
        lateinit var callback: Runnable
        callback = Runnable {
            synchronized(postedCallbacksLock) { postedCallbacks.remove(callback) }
            if (!isDisposed) action()
        }
        synchronized(postedCallbacksLock) {
            if (isDisposed) return
            postedCallbacks.add(callback)
            val ok = if (delayMillis > 0L) postDelayed(callback, delayMillis) else post(callback)
            if (!ok) postedCallbacks.remove(callback)
        }
    }

    private fun cancelPostedCallbacks() {
        val list = synchronized(postedCallbacksLock) { postedCallbacks.toList().also { postedCallbacks.clear() } }
        list.forEach { removeCallbacks(it) }
    }

    private fun updateMetrics() {
        val px = paint.textSize
        if (px > 0f) {
            lineNumberPaint.textSize = px * 0.86f
            activeLineNumberPaint.textSize = px * 0.86f
            foldMarkerPaint.textSize = px * 1.05f
        }
        spaceWidth = paint.measureText(" ").let { if (it > 0f) it else px * 0.6f }
    }

    private fun updateGutterWidth() {
        val digits = max(1, lineCount).toString().length
        val sample = "9".repeat(digits)
        lineNumberPaint.getTextBounds(sample, 0, sample.length, lineNumberRect)
        val newWidth = foldTouchWidthPx + gutterLeftMarginPx + lineNumberRect.width() + gutterRightGapPx
        val desiredPad = newWidth + textAfterGutterGapPx
        if (newWidth != lineNumberWidth || paddingLeft != desiredPad) {
            lineNumberWidth = newWidth
            setPadding(desiredPad, paddingTop, paddingRight, paddingBottom)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateMetrics()
        updateGutterWidth()
        postWhileActive(0L) { invalidate(); ensureCursorVisible() }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (changed) { updateGutterWidth(); postWhileActive(0L) { invalidate(); ensureCursorVisible() } }
    }

    private fun getLineIndentLevel(layout: android.text.Layout, text: CharSequence, line: Int): Int {
        val start = layout.getLineStart(line)
        val end = layout.getLineEnd(line)
        var spaces = 0
        var i = start
        while (i < end) {
            val ch = text[i]
            if (ch == ' ') spaces += 1 else if (ch == '\t') spaces += 4 else break
            i++
        }
        return spaces / 4
    }

    private fun drawSearchHighlights(
        canvas: Canvas,
        layout: android.text.Layout,
        firstVisible: Int,
        lastVisible: Int,
        padTop: Int,
        padLeft: Int,
        gutterRight: Float,
        viewRight: Float
    ) {
        if (searchHighlights.isEmpty()) return
        val contentLen = text?.length ?: return

        canvas.save()
        canvas.clipRect(
            gutterRight,
            (padTop + layout.getLineTop(firstVisible)).toFloat(),
            viewRight,
            (padTop + layout.getLineBottom(lastVisible)).toFloat()
        )

        val radius = dpToPx(2.5f)
        searchHighlights.forEachIndexed { idx, match ->
            val start = match.start.coerceIn(0, contentLen)
            val end = match.end.coerceIn(start, contentLen)
            if (start == end) return@forEachIndexed

            val startLine = layout.getLineForOffset(start)
            val endLine = layout.getLineForOffset(end)
            if (endLine < firstVisible || startLine > lastVisible) return@forEachIndexed

            val isActive = idx == activeSearchHighlightIndex
            val fillPaint = if (isActive) activeSearchMatchFillPaint else searchMatchPaint

            for (line in startLine.coerceAtLeast(firstVisible)..endLine.coerceAtMost(lastVisible)) {
                if (foldController.isLineHidden(line + 1)) continue
                val lineStart = layout.getLineStart(line)
                val lineEnd = layout.getLineEnd(line)
                val segStart = start.coerceAtLeast(lineStart)
                val segEnd = end.coerceAtMost(lineEnd)
                if (segEnd <= segStart) continue

                val left = padLeft + layout.getPrimaryHorizontal(segStart)
                val right = (padLeft + layout.getPrimaryHorizontal(segEnd))
                    .coerceAtLeast(left + spaceWidth * 0.5f)

                val top = (padTop + layout.getLineTop(line)).toFloat()
                val bottom = (padTop + layout.getLineBottom(line)).toFloat()

                searchHighlightRect.set(left, top, right, bottom)
                canvas.drawRoundRect(searchHighlightRect, radius, radius, fillPaint)
                if (isActive) {
                    canvas.drawRoundRect(searchHighlightRect, radius, radius, activeSearchMatchBorderPaint)
                }
            }
        }

        canvas.restore()
    }

    override fun onDraw(canvas: Canvas) {
        val layout = layout ?: run { super.onDraw(canvas); return }

        val scrollYPos = scrollY
        val scrollXPos = scrollX
        val padTop = compoundPaddingTop
        val padLeft = compoundPaddingLeft
        val contentText = text ?: ""
        val cursorLine = layout.getLineForOffset(selectionStart.coerceIn(0, contentText.length))

        val topY = (scrollYPos - padTop).coerceAtLeast(0)
        val bottomY = (scrollYPos + height - padTop).coerceAtMost(layout.height)
        val firstVisible = layout.getLineForVertical(topY).coerceIn(0, max(0, layout.lineCount - 1))
        val lastVisible = layout.getLineForVertical(bottomY).coerceIn(firstVisible, max(0, layout.lineCount - 1))

        val gutterLeft = scrollXPos.toFloat()
        val gutterRight = (scrollXPos + lineNumberWidth).toFloat()
        val viewTop = scrollYPos.toFloat()
        val viewBottom = (scrollYPos + height).toFloat()
        val viewRight = (scrollXPos + width).toFloat()

        for (line in firstVisible..lastVisible) {
            if (foldController.isLineHidden(line + 1)) continue
            val diagColor = diagnosticLineColors[line + 1] ?: continue
            diagnosticBgPaint.color = (diagColor and 0x00FFFFFF) or 0x30000000
            canvas.drawRect(
                gutterRight,
                (padTop + layout.getLineTop(line)).toFloat(),
                viewRight,
                (padTop + layout.getLineBottom(line)).toFloat(),
                diagnosticBgPaint
            )
        }

        val activeLineTop = padTop + layout.getLineTop(cursorLine)
        val activeLineBottom = padTop + layout.getLineBottom(cursorLine)
        if (!isReadOnly) {
            canvas.drawRect(
                gutterRight,
                activeLineTop.toFloat(),
                viewRight,
                activeLineBottom.toFloat(),
                activeLineFillPaint
            )
        }

        val cursorIndent = getLineIndentLevel(layout, contentText, cursorLine)
        val activeBlockLevel = cursorIndent - 1
        var blockStart = cursorLine
        var blockEnd = cursorLine
        if (activeBlockLevel >= 0) {
            val targetIndent = activeBlockLevel + 1
            while (blockStart > 0 && getLineIndentLevel(layout, contentText, blockStart - 1) >= targetIndent) blockStart--
            while (blockEnd + 1 < layout.lineCount && getLineIndentLevel(layout, contentText, blockEnd + 1) >= targetIndent) blockEnd++
        }

        for (line in firstVisible..lastVisible) {
            if (foldController.isLineHidden(line + 1)) continue
            val indent = getLineIndentLevel(layout, contentText, line)
            if (indent <= 0) continue
            val lineTop = (padTop + layout.getLineTop(line)).toFloat()
            val lineBottom = (padTop + layout.getLineBottom(line)).toFloat()
            val baseX = padLeft.toFloat()
            for (level in 0 until indent) {
                val x = baseX + (level * 4 * spaceWidth) + dpToPx(0.5f)
                guidePaint.color = if (!isReadOnly && level == activeBlockLevel && line in blockStart..blockEnd) activeGuideColor else guideColor
                canvas.drawLine(x, lineTop, x, lineBottom, guidePaint)
            }
        }

        drawSearchHighlights(
            canvas = canvas,
            layout = layout,
            firstVisible = firstVisible,
            lastVisible = lastVisible,
            padTop = padTop,
            padLeft = padLeft,
            gutterRight = gutterRight,
            viewRight = viewRight
        )

        super.onDraw(canvas)

        canvas.save()
        canvas.clipRect(gutterLeft, viewTop, gutterRight, viewBottom)
        canvas.drawColor(gutterBgColor)
        if (!isReadOnly) {
            canvas.drawRect(gutterLeft, activeLineTop.toFloat(), gutterRight, activeLineBottom.toFloat(), activeLineFillPaint)
            canvas.drawRect(gutterLeft, activeLineTop.toFloat(), gutterLeft + dpToPx(3f), activeLineBottom.toFloat(), activeLineAccentPaint)
        }
        canvas.drawLine(gutterRight - dpToPx(0.5f), viewTop, gutterRight - dpToPx(0.5f), viewBottom, gutterBorderPaint)

        foldController.drawGutterFoldMarkers(
            canvas = canvas,
            layout = layout,
            firstVisible = firstVisible,
            lastVisible = lastVisible,
            padTop = padTop,
            scrollYPos = 0,
            markerCenterX = gutterLeft + foldTouchWidthPx * 0.5f,
            numberRight = gutterRight - gutterRightGapPx,
            activeLine = if (isReadOnly) -1 else cursorLine,
            normalPaint = lineNumberPaint,
            activePaint = activeLineNumberPaint,
            markerPaint = foldMarkerPaint
        )
        canvas.restore()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        if (!scroller.isFinished) scroller.abortAnimation()
        recycleVelocityTracker()
        decorationGeneration++
        cancelPostedCallbacks()
        autocompleteHandler.removeCallbacksAndMessages(null)
        autocompleteRunnable = null
        autocomplete?.dismiss()
        decorationHandler.removeCallbacksAndMessages(null)
        decorationRunnable = null
        syntaxController.cleanup()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!isDisposed) syntaxController.onAttached()
    }

    fun cleanup() {
        if (isDisposed) return
        isDisposed = true
        if (!scroller.isFinished) scroller.abortAnimation()
        recycleVelocityTracker()
        decorationGeneration++
        cancelPostedCallbacks()
        autocompleteHandler.removeCallbacksAndMessages(null)
        autocompleteRunnable = null
        autocomplete?.cleanup()
        autocomplete = null
        decorationHandler.removeCallbacksAndMessages(null)
        decorationRunnable = null
        syntaxController.cleanup()
    }

    private fun dpToPx(dp: Float): Float = dp * resources.displayMetrics.density
    private fun spToPx(sp: Float): Float = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics)

    companion object {
        private const val ACTION_RENAME = 1001
        private const val ACTION_COPY = 1002
        private const val ACTION_PASTE = 1003
    }
}
