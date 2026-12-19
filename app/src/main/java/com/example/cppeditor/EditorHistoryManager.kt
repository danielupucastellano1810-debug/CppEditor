package com.example.cppeditor

/**
 * Historial ligero de deshacer/rehacer por snapshots.
 * Mantiene el texto y la selección antes/después de cada edición atómica.
 */
class EditorHistoryManager(private val maxHistorySize: Int = 100) {

    data class HistoryState(val text: String, val selection: Int)

    private val undoStack = ArrayList<HistoryState>()
    private val redoStack = ArrayList<HistoryState>()

    var lastSnapshot: String = ""
        private set
    var lastSnapshotSelection: Int = 0
        private set
    var selectionBeforeChange: Int = 0
        set

    fun reset(text: String, selection: Int) {
        undoStack.clear()
        redoStack.clear()
        updateSnapshot(text, selection)
    }

    fun updateSnapshot(text: String, selection: Int) {
        lastSnapshot = text
        lastSnapshotSelection = selection.coerceIn(0, text.length)
        selectionBeforeChange = lastSnapshotSelection
    }

    fun onBeforeChange(selection: Int) {
        selectionBeforeChange = selection
    }

    fun onAfterChange(currentText: String, currentSelection: Int) {
        if (currentText == lastSnapshot) return
        pushUndo(HistoryState(lastSnapshot, selectionBeforeChange.coerceIn(0, lastSnapshot.length)))
        redoStack.clear()
        updateSnapshot(currentText, currentSelection)
    }

    fun recordAtomicEdit(
        previousText: String,
        previousSelection: Int,
        newText: String,
        newSelection: Int
    ) {
        if (previousText == newText) return
        pushUndo(HistoryState(previousText, previousSelection.coerceIn(0, previousText.length)))
        redoStack.clear()
        updateSnapshot(newText, newSelection)
    }

    fun canUndo(): Boolean = undoStack.isNotEmpty()
    fun canRedo(): Boolean = redoStack.isNotEmpty()

    fun undo(currentText: String, currentSelection: Int): HistoryState? {
        if (undoStack.isEmpty()) return null
        val previous = undoStack.removeAt(undoStack.size - 1)
        redoStack.add(HistoryState(currentText, currentSelection.coerceIn(0, currentText.length)))
        if (redoStack.size > maxHistorySize) redoStack.removeAt(0)
        updateSnapshot(previous.text, previous.selection)
        return previous
    }

    fun redo(currentText: String, currentSelection: Int): HistoryState? {
        if (redoStack.isEmpty()) return null
        val next = redoStack.removeAt(redoStack.size - 1)
        undoStack.add(HistoryState(currentText, currentSelection.coerceIn(0, currentText.length)))
        if (undoStack.size > maxHistorySize) undoStack.removeAt(0)
        updateSnapshot(next.text, next.selection)
        return next
    }

    private fun pushUndo(state: HistoryState) {
        undoStack.add(state)
        if (undoStack.size > maxHistorySize) undoStack.removeAt(0)
    }

    fun clear() {
        undoStack.clear()
        redoStack.clear()
    }
}
