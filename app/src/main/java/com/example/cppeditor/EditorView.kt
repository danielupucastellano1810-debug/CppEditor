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
import android.text.style.ForegroundColorSpan
import android.util.AttributeSet
import android.util.TypedValue
import android.view.ActionMode
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import androidx.appcompat.widget.AppCompatEditText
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

    private data class HistoryState(val text: String, val selection: Int)
    private val undoStack = ArrayList<HistoryState>()
    private val redoStack = ArrayList<HistoryState>()
    private var lastSnapshot: String = ""
    private var lastSnapshotSelection: Int = 0
    private var selectionBeforeChange: Int = 0
    private val maxHistorySize = 100

    private val editorBgColor = Color.parseColor("#1E1E1E")
    private val activeLineColor = Color.parseColor("#2A2D2E")
    private val activeLineAccentColor = Color.parseColor("#007ACC")
    private val gutterBgColor = Color.parseColor("#1E1E1E")
    private val gutterBorderColor = Color.parseColor("#333333")
    private val guideColor = Color.parseColor("#2E2E2E")
    private val activeGuideColor = Color.parseColor("#555555")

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
    private val gutterLeftMarginPx: Int get() = dpToPx(10f).toInt()
    private val gutterRightGapPx: Int get() = dpToPx(10f).toInt()
    private val textAfterGutterGapPx: Int get() = dpToPx(6f).toInt()

    private var lineNumberWidth: Int = dpToPx(56f).toInt()
    private var spaceWidth = 10f

    private val highlightHandler = Handler(Looper.getMainLooper())
    private val highlightExecutor = Executors.newSingleThreadExecutor()
    private var highlightGeneration = 0
    private var highlightRunnable: Runnable? = null
    private var scrollHighlightPending = false

    private val diagnosticLineColors = HashMap<Int, Int>()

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
                } else null
            }

            override fun afterTextChanged(s: Editable?) {
                if (suppressWatcher || s == null) return
                val currentLen = s.length
                val singleInsert = currentLen == lastKnownTextLength + 1 && lastInsertedChar != null
                if (singleInsert) handleAutoIndentAndPairs(s)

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
                post {
                    updateGutterWidth()
                    ensureCursorVisible()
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

        isSaveEnabled = false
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

        // Skip over close chars if there's already a matching char after cursor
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

        // Auto-close opening chars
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

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        post { ensureCursorVisible() }
    }

    override fun onScrollChanged(horiz: Int, vert: Int, oldHoriz: Int, oldVert: Int) {
        super.onScrollChanged(horiz, vert, oldHoriz, oldVert)
        postInvalidateOnAnimation()
        if ((text?.length ?: 0) > LARGE_FILE_THRESHOLD && !scrollHighlightPending) {
            scrollHighlightPending = true
            highlightHandler.postDelayed({
                scrollHighlightPending = false
                scheduleSyntaxHighlight()
            }, 60L)
        }
    }

    private fun ensureCursorVisible() {
        val pos = selectionEnd.coerceIn(0, text?.length ?: 0)
        bringPointIntoView(pos)
        postInvalidateOnAnimation()
    }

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
        post {
            updateGutterWidth()
            ensureCursorVisible()
        }
    }

    fun setTextSilently(content: String) {
        suppressWatcher = true
        try {
            setText(content)
            lastSnapshot = content
            lastSnapshotSelection = selectionStart.coerceIn(0, content.length)
            lastKnownTextLength = content.length
            selectionBeforeChange = lastSnapshotSelection
        } finally {
            suppressWatcher = false
        }
        scheduleSyntaxHighlight()
        post {
            updateGutterWidth()
            ensureCursorVisible()
        }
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
        if (undoStack.size > maxHistorySize) undoStack.removeAt(0)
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
        post {
            updateGutterWidth()
            ensureCursorVisible()
        }
    }

    private fun applyAtomicEdit(newText: String, newSelection: Int) {
        val currentText = text?.toString() ?: ""
        if (currentText == newText) return
        val currentSel = selectionStart.coerceIn(0, currentText.length)
        pushUndoState(HistoryState(currentText, currentSel))
        redoStack.clear()

        suppressWatcher = true
        try {
            setText(newText)
            val pos = newSelection.coerceIn(0, newText.length)
            setSelection(pos)
            lastSnapshot = newText
            lastSnapshotSelection = pos
            lastKnownTextLength = newText.length
            selectionBeforeChange = pos
        } finally {
            suppressWatcher = false
        }
        onDocumentModified?.invoke()
        scheduleSyntaxHighlight()
        post {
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
        val current = text?.toString() ?: ""
        val cursor = selectionStart.coerceIn(0, current.length)
        val lineStart = if (cursor == 0) 0 else current.lastIndexOf('\n', cursor - 1) + 1
        val indent = current.substring(lineStart, cursor).takeWhile { it == ' ' || it == '\t' }

        val (snippet, cursorOffset) = when (snippetId.lowercase()) {
            "main" -> {
                val block = "int main() {\n$indent    \n$indent    return 0;\n$indent}"
                block to ("int main() {\n$indent    ".length)
            }
            "cout" -> {
                val block = "std::cout << \"\" << std::endl;"
                block to "std::cout << \"".length
            }
            "include" -> {
                val block = "#include <>"
                block to "#include <".length
            }
            "for" -> {
                val block = "for (int i = 0; i < n; ++i) {\n$indent    \n$indent}"
                block to "for (int i = 0; i < n; ++i) {\n$indent    ".length
            }
            else -> return
        }
        val updated = current.substring(0, cursor) + snippet + current.substring(cursor)
        applyAtomicEdit(updated, cursor + cursorOffset)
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
        post {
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

    fun getIdentifierAtCursor(): String? {
        val content = text?.toString() ?: return null
        if (content.isEmpty()) return null
        val cursor = selectionStart.coerceIn(0, content.length)
        var start = cursor
        while (start > 0 && isIdentPart(content[start - 1])) start--
        var end = cursor
        while (end < content.length && isIdentPart(content[end])) end++
        if (start >= end) return null
        val candidate = content.substring(start, end)
        if (!isValidIdentifier(candidate) || candidate in cppKeywords) return null
        return candidate
    }

    fun getSelectedOrIdentifierAtCursor(): String? {
        val content = text?.toString() ?: return null
        val s = selectionStart.coerceIn(0, content.length)
        val e = selectionEnd.coerceIn(0, content.length)
        if (e > s) {
            val sel = content.substring(s, e).trim()
            if (isValidIdentifier(sel) && sel !in cppKeywords) return sel
        }
        return getIdentifierAtCursor()
    }

    data class SymbolMatch(val line: Int, val column: Int, val start: Int, val end: Int)

    fun findSymbolOccurrences(name: String): List<SymbolMatch> {
        if (name.isEmpty() || !isValidIdentifier(name) || name in cppKeywords) return emptyList()
        val content = text?.toString() ?: return emptyList()
        val matches = ArrayList<SymbolMatch>()
        val n = content.length
        var i = 0
        var currentLine = 1
        var lineStart = 0

        while (i < n) {
            val ch = content[i]

            if (ch == '/' && i + 1 < n && content[i + 1] == '/') {
                val endLine = content.indexOf('\n', i).let { if (it == -1) n else it }
                i = endLine
                continue
            }
            if (ch == '/' && i + 1 < n && content[i + 1] == '*') {
                val endBlock = content.indexOf("*/", i + 2).let { if (it == -1) n else it + 2 }
                for (k in i until endBlock) {
                    if (content[k] == '\n') {
                        currentLine++
                        lineStart = k + 1
                    }
                }
                i = endBlock
                continue
            }
            if (ch == '"' || ch == '\'') {
                val quote = ch
                i++
                while (i < n) {
                    val c = content[i]
                    if (c == '\n') {
                        currentLine++
                        lineStart = i + 1
                        i++
                        break
                    }
                    if (c == '\\' && i + 1 < n) {
                        i += 2
                        continue
                    }
                    i++
                    if (c == quote) break
                }
                continue
            }
            if (ch == '\n') {
                i++
                currentLine++
                lineStart = i
                continue
            }
            if (isIdentStart(ch)) {
                var end = i + 1
                while (end < n && isIdentPart(content[end])) end++
                val token = content.substring(i, end)
                if (token == name && token !in cppKeywords) {
                    matches.add(SymbolMatch(currentLine, i - lineStart, i, end))
                }
                i = end
                continue
            }
            i++
        }
        return matches
    }

    fun countSymbolOccurrences(name: String): Int = findSymbolOccurrences(name).size

    data class NavItem(val kind: String, val label: String, val line: Int)

    fun listFunctionsAndIncludes(): List<NavItem> {
        val content = text?.toString() ?: return emptyList()
        val lines = content.split('\n')
        val items = ArrayList<NavItem>()
        val includeRegex = Regex("""^\s*#\s*include\s*([<"][^>"]+[>"])""")
        val functionRegex = Regex("""(\w+)\s*\([^)]*\)\s*(?:const\s*)?(?:override\s*)?(?:noexcept\s*)?\{""")
        val controlFlow = setOf("if", "for", "while", "switch", "catch", "do", "return", "sizeof")

        for ((index, line) in lines.withIndex()) {
            val lineNum = index + 1
            val trimmed = line.trimStart()
            if (trimmed.startsWith("//") || trimmed.startsWith("*")) continue

            val includeMatch = includeRegex.find(line)
            if (includeMatch != null) {
                items.add(NavItem("include", includeMatch.groupValues[1], lineNum))
                continue
            }
            val funcMatch = functionRegex.find(line)
            if (funcMatch != null) {
                val name = funcMatch.groupValues[1]
                if (name !in controlFlow && name !in cppKeywords) {
                    items.add(NavItem("función", name, lineNum))
                }
            }
        }
        return items
    }

    fun markDiagnostics(map: Map<Int, Int>) {
        diagnosticLineColors.clear()
        diagnosticLineColors.putAll(map)
        invalidate()
    }

    fun clearDiagnostics() {
        diagnosticLineColors.clear()
        invalidate()
    }

    fun renameSymbol(oldName: String, newName: String): Int {
        val oldTrim = oldName.trim()
        val newTrim = newName.trim()
        if (!isValidIdentifier(oldTrim) || !isValidIdentifier(newTrim)) return -1
        if (oldTrim in cppKeywords || newTrim in cppKeywords) return -1
        if (oldTrim == newTrim) return 0

        val content = text?.toString() ?: return 0
        val n = content.length
        val out = StringBuilder(n)
        var i = 0
        var replacements = 0

        while (i < n) {
            val ch = content[i]
            if (ch == '/' && i + 1 < n && content[i + 1] == '/') {
                val endLine = content.indexOf('\n', i).let { if (it == -1) n else it }
                out.append(content, i, endLine)
                i = endLine
                continue
            }
            if (ch == '/' && i + 1 < n && content[i + 1] == '*') {
                val endBlock = content.indexOf("*/", i + 2).let { if (it == -1) n else it + 2 }
                out.append(content, i, endBlock)
                i = endBlock
                continue
            }
            if (ch == '"' || ch == '\'') {
                val quote = ch
                out.append(quote)
                i++
                while (i < n) {
                    val c = content[i]
                    out.append(c)
                    if (c == '\\' && i + 1 < n) {
                        out.append(content[i + 1])
                        i += 2
                        continue
                    }
                    i++
                    if (c == quote) break
                }
                continue
            }
            if (isIdentStart(ch)) {
                var end = i + 1
                while (end < n && isIdentPart(content[end])) end++
                val token = content.substring(i, end)
                if (token == oldTrim && token !in cppKeywords) {
                    out.append(newTrim)
                    replacements++
                } else {
                    out.append(token)
                }
                i = end
                continue
            }
            out.append(ch)
            i++
        }

        if (replacements > 0) {
            val pos = selectionStart.coerceIn(0, out.length)
            applyAtomicEdit(out.toString(), pos)
        }
        return replacements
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
        post {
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

    private fun isIdentStart(c: Char): Boolean = c.isLetter() || c == '_'
    private fun isIdentPart(c: Char): Boolean = c.isLetterOrDigit() || c == '_'
    private fun isValidIdentifier(name: String): Boolean =
        name.isNotEmpty() && isIdentStart(name[0]) && name.all { isIdentPart(it) }

    private val cppKeywords = setOf(
        "alignas", "alignof", "and", "and_eq", "asm", "auto", "bitand", "bitor",
        "bool", "break", "case", "catch", "char", "char8_t", "char16_t", "char32_t",
        "class", "compl", "concept", "const", "consteval", "constexpr", "constinit",
        "const_cast", "continue", "co_await", "co_return", "co_yield", "decltype",
        "default", "delete", "do", "double", "dynamic_cast", "else", "enum",
        "explicit", "export", "extern", "false", "float", "for", "friend", "goto",
        "if", "inline", "int", "long", "mutable", "namespace", "new", "noexcept",
        "not", "not_eq", "nullptr", "operator", "or", "or_eq", "private", "protected",
        "public", "register", "reinterpret_cast", "requires", "return", "short",
        "signed", "sizeof", "static", "static_assert", "static_cast", "struct",
        "switch", "template", "this", "thread_local", "throw", "true", "try",
        "typedef", "typeid", "typename", "union", "unsigned", "using", "virtual",
        "void", "volatile", "wchar_t", "while", "xor", "xor_eq"
    )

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

        if (snapshot.length > LARGE_FILE_THRESHOLD) {
            // Visible-only highlighting for large files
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
                post {
                    if (generation != highlightGeneration) return@post
                    val current = text ?: return@post
                    if (current.length != snapshot.length) return@post
                    applySpansToRange(current, spans, startOffset, endOffset)
                }
            }
        } else {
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
    }

    private fun applySpansToEditable(editable: Editable, spans: List<CppSyntaxHighlighter.SyntaxSpan>) {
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
        val newWidth = gutterLeftMarginPx + lineNumberRect.width() + gutterRightGapPx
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
        post {
            invalidate()
            ensureCursorVisible()
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (changed) {
            updateGutterWidth()
            post {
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

        // Diagnostic background lines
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
            val numberStr = (line + 1).toString()
            val numberPaint = if (line == cursorLine) activeLineNumberPaint else lineNumberPaint
            canvas.drawText(numberStr, gutterRight - gutterRightGapPx, baseline, numberPaint)
        }
        canvas.restore()
    }

    private fun dpToPx(dp: Float): Float = dp * resources.displayMetrics.density
    private fun spToPx(sp: Float): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics
    )

    companion object {
        private const val ACTION_RENAME = 1001
        private const val ACTION_COPY = 1002
        private const val ACTION_package com.example.cppeditor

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
import android.text.style.ForegroundColorSpan
import android.util.AttributeSet
import android.util.TypedValue
import android.view.ActionMode
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import androidx.appcompat.widget.AppCompatEditText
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

    private data class HistoryState(val text: String, val selection: Int)
    private val undoStack = ArrayList<HistoryState>()
    private val redoStack = ArrayList<HistoryState>()
    private var lastSnapshot: String = ""
    private var lastSnapshotSelection: Int = 0
    private var selectionBeforeChange: Int = 0
    private val maxHistorySize = 100

    private val editorBgColor = Color.parseColor("#1E1E1E")
    private val activeLineColor = Color.parseColor("#2A2D2E")
    private val activeLineAccentColor = Color.parseColor("#007ACC")
    private val gutterBgColor = Color.parseColor("#1E1E1E")
    private val gutterBorderColor = Color.parseColor("#333333")
    private val guideColor = Color.parseColor("#2E2E2E")
    private val activeGuideColor = Color.parseColor("#555555")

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
    private val gutterLeftMarginPx: Int get() = dpToPx(10f).toInt()
    private val gutterRightGapPx: Int get() = dpToPx(10f).toInt()
    private val textAfterGutterGapPx: Int get() = dpToPx(6f).toInt()

    private var lineNumberWidth: Int = dpToPx(56f).toInt()
    private var spaceWidth = 10f

    private val highlightHandler = Handler(Looper.getMainLooper())
    private val highlightExecutor = Executors.newSingleThreadExecutor()
    private var highlightGeneration = 0
    private var highlightRunnable: Runnable? = null
    private var scrollHighlightPending = false

    private val diagnosticLineColors = HashMap<Int, Int>()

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
                } else null
            }

            override fun afterTextChanged(s: Editable?) {
                if (suppressWatcher || s == null) return
                val currentLen = s.length
                val singleInsert = currentLen == lastKnownTextLength + 1 && lastInsertedChar != null
                if (singleInsert) handleAutoIndentAndPairs(s)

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
                post {
                    updateGutterWidth()
                    ensureCursorVisible()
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

        isSaveEnabled = false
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

        // Skip over close chars if there's already a matching char after cursor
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

        // Auto-close opening chars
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

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        post { ensureCursorVisible() }
    }

    override fun onScrollChanged(horiz: Int, vert: Int, oldHoriz: Int, oldVert: Int) {
        super.onScrollChanged(horiz, vert, oldHoriz, oldVert)
        postInvalidateOnAnimation()
        if ((text?.length ?: 0) > LARGE_FILE_THRESHOLD && !scrollHighlightPending) {
            scrollHighlightPending = true
            highlightHandler.postDelayed({
                scrollHighlightPending = false
                scheduleSyntaxHighlight()
            }, 60L)
        }
    }

    private fun ensureCursorVisible() {
        val pos = selectionEnd.coerceIn(0, text?.length ?: 0)
        bringPointIntoView(pos)
        postInvalidateOnAnimation()
    }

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
        post {
            updateGutterWidth()
            ensureCursorVisible()
        }
    }

    fun setTextSilently(content: String) {
        suppressWatcher = true
        try {
            setText(content)
            lastSnapshot = content
            lastSnapshotSelection = selectionStart.coerceIn(0, content.length)
            lastKnownTextLength = content.length
            selectionBeforeChange = lastSnapshotSelection
        } finally {
            suppressWatcher = false
        }
        scheduleSyntaxHighlight()
        post {
            updateGutterWidth()
            ensureCursorVisible()
        }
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
        if (undoStack.size > maxHistorySize) undoStack.removeAt(0)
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
        post {
            updateGutterWidth()
            ensureCursorVisible()
        }
    }

    private fun applyAtomicEdit(newText: String, newSelection: Int) {
        val currentText = text?.toString() ?: ""
        if (currentText == newText) return
        val currentSel = selectionStart.coerceIn(0, currentText.length)
        pushUndoState(HistoryState(currentText, currentSel))
        redoStack.clear()

        suppressWatcher = true
        try {
            setText(newText)
            val pos = newSelection.coerceIn(0, newText.length)
            setSelection(pos)
            lastSnapshot = newText
            lastSnapshotSelection = pos
            lastKnownTextLength = newText.length
            selectionBeforeChange = pos
        } finally {
            suppressWatcher = false
        }
        onDocumentModified?.invoke()
        scheduleSyntaxHighlight()
        post {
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
        val current = text?.toString() ?: ""
        val cursor = selectionStart.coerceIn(0, current.length)
        val lineStart = if (cursor == 0) 0 else current.lastIndexOf('\n', cursor - 1) + 1
        val indent = current.substring(lineStart, cursor).takeWhile { it == ' ' || it == '\t' }

        val (snippet, cursorOffset) = when (snippetId.lowercase()) {
            "main" -> {
                val block = "int main() {\n$indent    \n$indent    return 0;\n$indent}"
                block to ("int main() {\n$indent    ".length)
            }
            "cout" -> {
                val block = "std::cout << \"\" << std::endl;"
                block to "std::cout << \"".length
            }
            "include" -> {
                val block = "#include <>"
                block to "#include <".length
            }
            "for" -> {
                val block = "for (int i = 0; i < n; ++i) {\n$indent    \n$indent}"
                block to "for (int i = 0; i < n; ++i) {\n$indent    ".length
            }
            else -> return
        }
        val updated = current.substring(0, cursor) + snippet + current.substring(cursor)
        applyAtomicEdit(updated, cursor + cursorOffset)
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
        post {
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

    fun getIdentifierAtCursor(): String? {
        val content = text?.toString() ?: return null
        if (content.isEmpty()) return null
        val cursor = selectionStart.coerceIn(0, content.length)
        var start = cursor
        while (start > 0 && isIdentPart(content[start - 1])) start--
        var end = cursor
        while (end < content.length && isIdentPart(content[end])) end++
        if (start >= end) return null
        val candidate = content.substring(start, end)
        if (!isValidIdentifier(candidate) || candidate in cppKeywords) return null
        return candidate
    }

    fun getSelectedOrIdentifierAtCursor(): String? {
        val content = text?.toString() ?: return null
        val s = selectionStart.coerceIn(0, content.length)
        val e = selectionEnd.coerceIn(0, content.length)
        if (e > s) {
            val sel = content.substring(s, e).trim()
            if (isValidIdentifier(sel) && sel !in cppKeywords) return sel
        }
        return getIdentifierAtCursor()
    }

    data class SymbolMatch(val line: Int, val column: Int, val start: Int, val end: Int)

    fun findSymbolOccurrences(name: String): List<SymbolMatch> {
        if (name.isEmpty() || !isValidIdentifier(name) || name in cppKeywords) return emptyList()
        val content = text?.toString() ?: return emptyList()
        val matches = ArrayList<SymbolMatch>()
        val n = content.length
        var i = 0
        var currentLine = 1
        var lineStart = 0

        while (i < n) {
            val ch = content[i]

            if (ch == '/' && i + 1 < n && content[i + 1] == '/') {
                val endLine = content.indexOf('\n', i).let { if (it == -1) n else it }
                i = endLine
                continue
            }
            if (ch == '/' && i + 1 < n && content[i + 1] == '*') {
                val endBlock = content.indexOf("*/", i + 2).let { if (it == -1) n else it + 2 }
                for (k in i until endBlock) {
                    if (content[k] == '\n') {
                        currentLine++
                        lineStart = k + 1
                    }
                }
                i = endBlock
                continue
            }
            if (ch == '"' || ch == '\'') {
                val quote = ch
                i++
                while (i < n) {
                    val c = content[i]
                    if (c == '\n') {
                        currentLine++
                        lineStart = i + 1
                        i++
                        break
                    }
                    if (c == '\\' && i + 1 < n) {
                        i += 2
                        continue
                    }
                    i++
                    if (c == quote) break
                }
                continue
            }
            if (ch == '\n') {
                i++
                currentLine++
                lineStart = i
                continue
            }
            if (isIdentStart(ch)) {
                var end = i + 1
                while (end < n && isIdentPart(content[end])) end++
                val token = content.substring(i, end)
                if (token == name && token !in cppKeywords) {
                    matches.add(SymbolMatch(currentLine, i - lineStart, i, end))
                }
                i = end
                continue
            }
            i++
        }
        return matches
    }

    fun countSymbolOccurrences(name: String): Int = findSymbolOccurrences(name).size

    data class NavItem(val kind: String, val label: String, val line: Int)

    fun listFunctionsAndIncludes(): List<NavItem> {
        val content = text?.toString() ?: return emptyList()
        val lines = content.split('\n')
        val items = ArrayList<NavItem>()
        val includeRegex = Regex("""^\s*#\s*include\s*([<"][^>"]+[>"])""")
        val functionRegex = Regex("""(\w+)\s*\([^)]*\)\s*(?:const\s*)?(?:override\s*)?(?:noexcept\s*)?\{""")
        val controlFlow = setOf("if", "for", "while", "switch", "catch", "do", "return", "sizeof")

        for ((index, line) in lines.withIndex()) {
            val lineNum = index + 1
            val trimmed = line.trimStart()
            if (trimmed.startsWith("//") || trimmed.startsWith("*")) continue

            val includeMatch = includeRegex.find(line)
            if (includeMatch != null) {
                items.add(NavItem("include", includeMatch.groupValues[1], lineNum))
                continue
            }
            val funcMatch = functionRegex.find(line)
            if (funcMatch != null) {
                val name = funcMatch.groupValues[1]
                if (name !in controlFlow && name !in cppKeywords) {
                    items.add(NavItem("función", name, lineNum))
                }
            }
        }
        return items
    }

    fun markDiagnostics(map: Map<Int, Int>) {
        diagnosticLineColors.clear()
        diagnosticLineColors.putAll(map)
        invalidate()
    }

    fun clearDiagnostics() {
        diagnosticLineColors.clear()
        invalidate()
    }

    fun renameSymbol(oldName: String, newName: String): Int {
        val oldTrim = oldName.trim()
        val newTrim = newName.trim()
        if (!isValidIdentifier(oldTrim) || !isValidIdentifier(newTrim)) return -1
        if (oldTrim in cppKeywords || newTrim in cppKeywords) return -1
        if (oldTrim == newTrim) return 0

        val content = text?.toString() ?: return 0
        val n = content.length
        val out = StringBuilder(n)
        var i = 0
        var replacements = 0

        while (i < n) {
            val ch = content[i]
            if (ch == '/' && i + 1 < n && content[i + 1] == '/') {
                val endLine = content.indexOf('\n', i).let { if (it == -1) n else it }
                out.append(content, i, endLine)
                i = endLine
                continue
            }
            if (ch == '/' && i + 1 < n && content[i + 1] == '*') {
                val endBlock = content.indexOf("*/", i + 2).let { if (it == -1) n else it + 2 }
                out.append(content, i, endBlock)
                i = endBlock
                continue
            }
            if (ch == '"' || ch == '\'') {
                val quote = ch
                out.append(quote)
                i++
                while (i < n) {
                    val c = content[i]
                    out.append(c)
                    if (c == '\\' && i + 1 < n) {
                        out.append(content[i + 1])
                        i += 2
                        continue
                    }
                    i++
                    if (c == quote) break
                }
                continue
            }
            if (isIdentStart(ch)) {
                var end = i + 1
                while (end < n && isIdentPart(content[end])) end++
                val token = content.substring(i, end)
                if (token == oldTrim && token !in cppKeywords) {
                    out.append(newTrim)
                    replacements++
                } else {
                    out.append(token)
                }
                i = end
                continue
            }
            out.append(ch)
            i++
        }

        if (replacements > 0) {
            val pos = selectionStart.coerceIn(0, out.length)
            applyAtomicEdit(out.toString(), pos)
        }
        return replacements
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
        post {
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

    private fun isIdentStart(c: Char): Boolean = c.isLetter() || c == '_'
    private fun isIdentPart(c: Char): Boolean = c.isLetterOrDigit() || c == '_'
    private fun isValidIdentifier(name: String): Boolean =
        name.isNotEmpty() && isIdentStart(name[0]) && name.all { isIdentPart(it) }

    private val cppKeywords = setOf(
        "alignas", "alignof", "and", "and_eq", "asm", "auto", "bitand", "bitor",
        "bool", "break", "case", "catch", "char", "char8_t", "char16_t", "char32_t",
        "class", "compl", "concept", "const", "consteval", "constexpr", "constinit",
        "const_cast", "continue", "co_await", "co_return", "co_yield", "decltype",
        "default", "delete", "do", "double", "dynamic_cast", "else", "enum",
        "explicit", "export", "extern", "false", "float", "for", "friend", "goto",
        "if", "inline", "int", "long", "mutable", "namespace", "new", "noexcept",
        "not", "not_eq", "nullptr", "operator", "or", "or_eq", "private", "protected",
        "public", "register", "reinterpret_cast", "requires", "return", "short",
        "signed", "sizeof", "static", "static_assert", "static_cast", "struct",
        "switch", "template", "this", "thread_local", "throw", "true", "try",
        "typedef", "typeid", "typename", "union", "unsigned", "using", "virtual",
        "void", "volatile", "wchar_t", "while", "xor", "xor_eq"
    )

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

        if (snapshot.length > LARGE_FILE_THRESHOLD) {
            // Visible-only highlighting for large files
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
                post {
                    if (generation != highlightGeneration) return@post
                    val current = text ?: return@post
                    if (current.length != snapshot.length) return@post
                    applySpansToRange(current, spans, startOffset, endOffset)
                }
            }
        } else {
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
    }

    private fun applySpansToEditable(editable: Editable, spans: List<CppSyntaxHighlighter.SyntaxSpan>) {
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
        val newWidth = gutterLeftMarginPx + lineNumberRect.width() + gutterRightGapPx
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
        post {
            invalidate()
            ensureCursorVisible()
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (changed) {
            updateGutterWidth()
            post {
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

        // Diagnostic background lines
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
            val numberStr = (line + 1).toString()
            val numberPaint = if (line == cursorLine) activeLineNumberPaint else lineNumberPaint
            canvas.drawText(numberStr, gutterRight - gutterRightGapPx, baseline, numberPaint)
        }
        canvas.restore()
    }

    private fun dpToPx(dp: Float): Float = dp * resources.displayMetrics.density
    private fun spToPx(sp: Float): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics
    )

    companion object {
        private const val ACTION_RENAME = 1001
        private const val ACTION_COPY = 1002
        private const val ACTION_PASTE = 1003
        private const val LARGE_FILE_THRESHOLD = 50_000
        private const val VISIBLE_MARGIN_LINES = 30
    }
}PASTE = 1003
        private const val LARGE_FILE_THRESHOLD = 50_000
        private const val VISIBLE_MARGIN_LINES = 30
    }
}
