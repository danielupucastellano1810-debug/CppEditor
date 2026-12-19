package com.example.cppeditor

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.documentfile.provider.DocumentFile
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private data class SessionTab(
        val key: String,
        val name: String,
        val file: DocumentFile?,
        var content: String,
        var modified: Boolean = false
    )

    private lateinit var editorView: EditorView
    private lateinit var fileExplorer: FileExplorerDialog
    private var currentFile: DocumentFile? = null
    private var activeTabKey: String = "default:main.cpp"

    private val sessionTabs = ArrayList<SessionTab>()
    private lateinit var tabContainer: LinearLayout
    private lateinit var searchReplaceBar: LinearLayout
    private lateinit var etFind: EditText
    private lateinit var etReplace: EditText

    private lateinit var tvActiveFile: TextView
    private lateinit var tvModifiedIndicator: TextView

    private lateinit var consolePanel: LinearLayout
    private lateinit var tvConsoleOutput: TextView
    private lateinit var consoleScroll: ScrollView

    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    private val openDirectoryLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            result.data?.data?.let { uri ->
                fileExplorer.onDirectorySelected(uri)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        editorView = findViewById(R.id.editorView)
        val quickBar = findViewById<RecyclerView>(R.id.quickBar)
        val btnOpen = findViewById<Button>(R.id.btnOpen)
        val btnSave = findViewById<Button>(R.id.btnSave)
        val btnCompile = findViewById<Button>(R.id.btnCompile)
        val btnToggleConsole = findViewById<Button>(R.id.btnToggleConsole)

        tvActiveFile = findViewById(R.id.tvActiveFile)
        tvModifiedIndicator = findViewById(R.id.tvModifiedIndicator)
        tvModifiedIndicator.text = "●"
        tvModifiedIndicator.setTextColor(Color.parseColor("#E5C07B"))

        consolePanel = findViewById(R.id.consolePanel)
        tvConsoleOutput = findViewById(R.id.tvConsoleOutput)
        consoleScroll = findViewById(R.id.consoleScroll)
        val btnClearConsole = findViewById<Button>(R.id.btnClearConsole)
        val btnCloseConsole = findViewById<Button>(R.id.btnCloseConsole)

        attachSessionTabsAndToolsBar()

        val initialText = if (editorView.text.isNullOrEmpty()) {
            "#include <iostream>\n\nint main() {\n    std::cout << \"Hello CppEditor\" << std::endl;\n    return 0;\n}\n"
        } else {
            editorView.text.toString()
        }

        val initialTab = SessionTab(
            key = activeTabKey,
            name = "main.cpp",
            file = null,
            content = initialText,
            modified = false
        )
        sessionTabs.add(initialTab)
        editorView.setTextSilently(initialText)
        editorView.resetUndoHistory()
        editorView.syncToNative()
        updateActiveTabName("main.cpp")
        setModifiedIndicator(false)
        renderSessionTabs()

        editorView.onDocumentModified = {
            setModifiedIndicator(true)
            currentTab()?.let { tab ->
                tab.content = editorView.text?.toString() ?: ""
                if (!tab.modified) {
                    tab.modified = true
                    renderSessionTabs()
                }
            }
        }

        val actions = listOf(
            QuickBarAdapter.QuickAction("TAB", "Tab"),
            QuickBarAdapter.QuickAction("SHIFT_TAB", "⇤"),
            QuickBarAdapter.QuickAction("UNDO", "↶"),
            QuickBarAdapter.QuickAction("REDO", "↷"),
            QuickBarAdapter.QuickAction("DUP_LINE", "⧉L"),
            QuickBarAdapter.QuickAction("MOVE_UP", "↑L"),
            QuickBarAdapter.QuickAction("MOVE_DOWN", "↓L"),
            QuickBarAdapter.QuickAction("SNIPPETS", "{ }"),
            QuickBarAdapter.QuickAction("FIND", "⌕"),
            QuickBarAdapter.QuickAction("RENAME", "✎Var"),
            QuickBarAdapter.QuickAction("{", "{"),
            QuickBarAdapter.QuickAction("}", "}"),
            QuickBarAdapter.QuickAction("(", "("),
            QuickBarAdapter.QuickAction(")", ")"),
            QuickBarAdapter.QuickAction(";", ";"),
            QuickBarAdapter.QuickAction("LEFT", "←"),
            QuickBarAdapter.QuickAction("RIGHT", "→")
        )
        quickBar.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        quickBar.adapter = QuickBarAdapter(actions) { action ->
            handleQuickAction(action)
        }

        fileExplorer = FileExplorerDialog(this) { file, content ->
            currentFile = file
            val key = file.uri.toString()
            val name = file.name ?: "main.cpp"
            openOrSwitchTab(key, name, file, content)
            appendConsole("[INFO] Archivo abierto: $name")
            Toast.makeText(this, "Abierto: $name", Toast.LENGTH_SHORT).show()
        }

        btnOpen.setOnClickListener {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            openDirectoryLauncher.launch(intent)
        }

        btnSave.setOnClickListener {
            saveCurrentFile()
        }

        btnCompile.setOnClickListener {
            val hasTermux = isPackageInstalled("com.termux")
            val hasTermuxX11 = isPackageInstalled("com.termux.x11")
            val msg = if (hasTermux) {
                "Termux instalado. Compilación disponible (Termux X11: ${if (hasTermuxX11) "sí" else "no"})."
            } else {
                "Termux no instalado"
            }
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            appendConsole("[BUILD] $msg")
            setConsoleVisible(true)
        }

        btnToggleConsole.setOnClickListener {
            setConsoleVisible(consolePanel.visibility != View.VISIBLE)
        }
        btnCloseConsole.setOnClickListener {
            setConsoleVisible(false)
        }
        btnClearConsole.setOnClickListener {
            tvConsoleOutput.text = ""
        }
    }

    private fun attachSessionTabsAndToolsBar() {
        // Seguro solo cuando el padre es LinearLayout vertical con editorView como hijo directo
        val parent = editorView.parent as? LinearLayout ?: return
        if (parent.orientation != LinearLayout.VERTICAL) return
        val index = parent.indexOfChild(editorView)
        if (index < 0) return

        val tabScroll = HorizontalScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setBackgroundColor(Color.parseColor("#252526"))
            isHorizontalScrollBarEnabled = false
        }
        tabContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(6), dp(4), dp(6), dp(4))
        }
        tabScroll.addView(tabContainer)

        searchReplaceBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setBackgroundColor(Color.parseColor("#2D2D30"))
            setPadding(dp(6), dp(4), dp(6), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        etFind = EditText(this).apply {
            hint = "Buscar"
            setHintTextColor(Color.parseColor("#888888"))
            setTextColor(Color.WHITE)
            textSize = 12f
            singleLine = true
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        etReplace = EditText(this).apply {
            hint = "Reemplazar"
            setHintTextColor(Color.parseColor("#888888"))
            setTextColor(Color.WHITE)
            textSize = 12f
            singleLine = true
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        fun miniBtn(label: String, onClick: () -> Unit) = Button(this).apply {
            text = label
            textSize = 11f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#3E3E42"))
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34))
            lp.setMargins(dp(3), 0, 0, 0)
            layoutParams = lp
            setPadding(dp(8), 0, dp(8), 0)
            setOnClickListener { onClick() }
        }

        searchReplaceBar.addView(etFind)
        searchReplaceBar.addView(etReplace)
        searchReplaceBar.addView(miniBtn("Sig") {
            val q = etFind.text.toString()
            if (editorView.findNext(q) == -1) {
                Toast.makeText(this, "Sin coincidencias", Toast.LENGTH_SHORT).show()
            }
        })
        searchReplaceBar.addView(miniBtn("1") {
            editorView.replaceCurrentMatch(etFind.text.toString(), etReplace.text.toString())
            editorView.syncToNative()
        })
        searchReplaceBar.addView(miniBtn("Todo") {
            val q = etFind.text.toString()
            val count = editorView.replaceAllMatches(q, etReplace.text.toString())
            editorView.syncToNative()
            appendConsole("[REPLACE] Reemplazadas $count ocurrencias de '$q'")
            Toast.makeText(this, "Reemplazadas: $count", Toast.LENGTH_SHORT).show()
        })
        searchReplaceBar.addView(miniBtn("✕") {
            searchReplaceBar.visibility = View.GONE
        })

        parent.addView(tabScroll, index)
        parent.addView(searchReplaceBar, index + 1)
    }

    private fun currentTab(): SessionTab? = sessionTabs.firstOrNull { it.key == activeTabKey }

    private fun openOrSwitchTab(key: String, name: String, file: DocumentFile?, content: String) {
        currentTab()?.content = editorView.text?.toString() ?: ""

        var tab = sessionTabs.firstOrNull { it.key == key }
        if (tab == null) {
            tab = SessionTab(key, name, file, content, modified = false)
            sessionTabs.add(0, tab)
            if (sessionTabs.size > 8) {
                sessionTabs.removeAt(sessionTabs.lastIndex)
            }
        } else {
            tab.file = file ?: tab.file
            if (!tab.modified) {
                tab.content = content
            }
        }

        activeTabKey = tab.key
        currentFile = tab.file

        // setTextSilently evita que onDocumentModified marque la pestaña como modificada
        editorView.setTextSilently(tab.content)
        editorView.resetUndoHistory()
        editorView.syncToNative()
        updateActiveTabName(tab.name)
        setModifiedIndicator(tab.modified)
        renderSessionTabs()
    }

    private fun renderSessionTabs() {
        if (!::tabContainer.isInitialized) return
        tabContainer.removeAllViews()

        for (tab in sessionTabs) {
            val selected = tab.key == activeTabKey
            val label = if (tab.modified) "● ${tab.name}" else tab.name
            val btn = Button(this).apply {
                text = label
                textSize = 11f
                isAllCaps = false
                setTextColor(if (selected) Color.WHITE else Color.parseColor("#B5B5B5"))
                setBackgroundColor(if (selected) Color.parseColor("#1E1E1E") else Color.parseColor("#2D2D2D"))
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30))
                lp.setMargins(0, 0, dp(4), 0)
                layoutParams = lp
                setPadding(dp(10), 0, dp(10), 0)
                setOnClickListener {
                    if (tab.key != activeTabKey) {
                        openOrSwitchTab(tab.key, tab.name, tab.file, tab.content)
                    }
                }
            }
            tabContainer.addView(btn)
        }
    }

    private fun saveCurrentFile() {
        val file = currentFile
        if (file == null) {
            Toast.makeText(this, "No hay archivo abierto", Toast.LENGTH_SHORT).show()
            appendConsole("[WARN] No hay archivo abierto para guardar")
            return
        }
        editorView.syncToNative()
        val content = NativeBridge.getText()
        val success = FileExplorerDialog.writeFileContent(this, file, content)
        if (success) {
            currentTab()?.let {
                it.content = content
                it.modified = false
            }
            setModifiedIndicator(false)
            renderSessionTabs()
            appendConsole("[OK] Guardado: ${file.name}")
        } else {
            appendConsole("[ERROR] Error al guardar: ${file.name}")
        }
        Toast.makeText(
            this,
            if (success) "Guardado" else "Error al guardar",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun showSnippetsDialog() {
        val options = arrayOf(
            "main  — int main() { ... }",
            "cout  — std::cout << ... << std::endl;",
            "#include <>",
            "for   — for (int i = 0; i < n; ++i)"
        )
        val ids = arrayOf("main", "cout", "include", "for")
        AlertDialog.Builder(this)
            .setTitle("Snippets C++")
            .setItems(options) { _, which ->
                editorView.insertSnippet(ids[which])
                editorView.syncToNative()
            }
            .show()
    }

    private fun showRenameSymbolDialog() {
        val detected = editorView.getIdentifierAtCursor() ?: ""
        val inputOld = EditText(this).apply {
            hint = "Variable actual"
            setText(detected)
        }
        val inputNew = EditText(this).apply {
            hint = "Nuevo nombre"
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), 0)
            addView(inputOld)
            addView(inputNew)
        }

        AlertDialog.Builder(this)
            .setTitle("Renombrar variable en archivo")
            .setView(box)
            .setPositiveButton("Renombrar") { _, _ ->
                val oldName = inputOld.text.toString().trim()
                val newName = inputNew.text.toString().trim()
                when {
                    oldName.isEmpty() || newName.isEmpty() ->
                        Toast.makeText(this, "Los nombres no pueden estar vacíos", Toast.LENGTH_SHORT).show()
                    oldName == newName ->
                        Toast.makeText(this, "El nombre no cambió", Toast.LENGTH_SHORT).show()
                    else -> {
                        val count = editorView.renameSymbol(oldName, newName)
                        when {
                            count < 0 ->
                                Toast.makeText(this, "Identificador inválido", Toast.LENGTH_SHORT).show()
                            count == 0 ->
                                Toast.makeText(this, "No se encontraron ocurrencias de '$oldName'", Toast.LENGTH_SHORT).show()
                            else -> {
                                editorView.syncToNative()
                                appendConsole("[RENAME] '$oldName' -> '$newName' ($count reemplazos)")
                                Toast.makeText(this, "Renombradas $count ocurrencias", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun handleQuickAction(action: QuickBarAdapter.QuickAction) {
        editorView.requestFocus()
        when (action.id) {
            "TAB" -> editorView.insertIndentTab()
            "SHIFT_TAB" -> editorView.outdentCurrentLine()
            "UNDO" -> {
                if (editorView.canUndo()) {
                    editorView.undo()
                    editorView.syncToNative()
                }
            }
            "REDO" -> {
                if (editorView.canRedo()) {
                    editorView.redo()
                    editorView.syncToNative()
                }
            }
            "DUP_LINE" -> {
                editorView.duplicateCurrentLine()
                editorView.syncToNative()
            }
            "MOVE_UP" -> {
                editorView.moveCurrentLine(-1)
                editorView.syncToNative()
            }
            "MOVE_DOWN" -> {
                editorView.moveCurrentLine(1)
                editorView.syncToNative()
            }
            "SNIPPETS" -> showSnippetsDialog()
            "FIND" -> {
                searchReplaceBar.visibility =
                    if (searchReplaceBar.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                if (searchReplaceBar.visibility == View.VISIBLE) {
                    etFind.requestFocus()
                }
            }
            "RENAME" -> showRenameSymbolDialog()
            "LEFT" -> editorView.moveCursorBy(-1)
            "RIGHT" -> editorView.moveCursorBy(1)
            else -> {
                val cursor = editorView.selectionStart.coerceAtLeast(0)
                editorView.text?.insert(cursor, action.id)
                editorView.syncToNative()
            }
        }
    }

    private fun updateActiveTabName(name: String) {
        tvActiveFile.text = name
    }

    private fun setModifiedIndicator(modified: Boolean) {
        tvModifiedIndicator.visibility = if (modified) View.VISIBLE else View.INVISIBLE
    }

    private fun setConsoleVisible(visible: Boolean) {
        consolePanel.visibility = if (visible) View.VISIBLE else View.GONE
    }

    private fun appendConsole(message: String) {
        val timestamp = timeFormat.format(Date())
        val line = "[$timestamp] $message\n"
        tvConsoleOutput.append(line)
        consoleScroll.post {
            consoleScroll.fullScroll(View.FOCUS_DOWN)
        }
    }

    private fun isPackageInstalled(packageName: String): Boolean {
        return try {
            packageManager.getPackageInfo(packageName, 0)
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
