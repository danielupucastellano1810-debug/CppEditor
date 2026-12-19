package com.example.cppeditor

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.GravityCompat
import androidx.documentfile.provider.DocumentFile
import androidx.drawerlayout.widget.DrawerLayout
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

    private lateinit var drawerLayout: DrawerLayout
    private lateinit var editorView: EditorView
    private lateinit var fileExplorer: FileExplorerDialog
    private var currentFile: DocumentFile? = null
    private var activeTabKey: String = "default:main.cpp"

    private val sessionTabs = ArrayList<SessionTab>()
    private lateinit var tabContainer: LinearLayout

    private lateinit var tvActiveFile: TextView
    private lateinit var tvModifiedIndicator: TextView

    private lateinit var consolePanel: LinearLayout
    private lateinit var tvConsoleOutput: TextView
    private lateinit var consoleScroll: ScrollView

    private lateinit var tvTermuxStatus: TextView
    private lateinit var btnInstallTermux: Button
    private lateinit var tvFontSize: TextView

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

        drawerLayout = findViewById(R.id.drawerLayout)
        editorView = findViewById(R.id.editorView)
        val quickBar = findViewById<RecyclerView>(R.id.quickBar)
        val btnOpen = findViewById<Button>(R.id.btnOpen)
        val btnSave = findViewById<Button>(R.id.btnSave)
        val btnCompile = findViewById<Button>(R.id.btnCompile)
        val btnLeftDrawer = findViewById<Button>(R.id.btnLeftDrawer)
        val btnRightDrawer = findViewById<Button>(R.id.btnRightDrawer)

        tvActiveFile = findViewById(R.id.tvActiveFile)
        tvModifiedIndicator = findViewById(R.id.tvModifiedIndicator)
        tvModifiedIndicator.text = "●"
        tvModifiedIndicator.setTextColor(Color.parseColor("#E5C07B"))

        consolePanel = findViewById(R.id.consolePanel)
        tvConsoleOutput = findViewById(R.id.tvConsoleOutput)
        consoleScroll = findViewById(R.id.consoleScroll)
        val btnClearConsole = findViewById<Button>(R.id.btnClearConsole)

        tvTermuxStatus = findViewById(R.id.tvTermuxStatus)
        btnInstallTermux = findViewById(R.id.btnInstallTermux)
        tvFontSize = findViewById(R.id.tvFontSize)
        val btnFontMinus = findViewById<Button>(R.id.btnFontMinus)
        val btnFontPlus = findViewById<Button>(R.id.btnFontPlus)

        tabContainer = findViewById(R.id.tabContainer)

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
        tvFontSize.text = "${editorView.getFontSizeSp().toInt()}sp"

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

        editorView.onRequestRenameSymbol = { oldName ->
            showRenameSymbolDialog(oldName)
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
            refreshTermuxStatus()
            drawerLayout.openDrawer(GravityCompat.END)
        }

        btnClearConsole.setOnClickListener {
            tvConsoleOutput.text = ""
        }

        btnLeftDrawer.setOnClickListener {
            if (drawerLayout.isDrawerOpen(GravityCompat.START)) {
                drawerLayout.closeDrawer(GravityCompat.START)
            } else {
                drawerLayout.openDrawer(GravityCompat.START)
            }
        }

        btnRightDrawer.setOnClickListener {
            if (drawerLayout.isDrawerOpen(GravityCompat.END)) {
                drawerLayout.closeDrawer(GravityCompat.END)
            } else {
                refreshTermuxStatus()
                drawerLayout.openDrawer(GravityCompat.END)
            }
        }

        btnInstallTermux.setOnClickListener {
            try {
                val intent = Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("https://f-droid.org/packages/com.termux/")
                )
                startActivity(intent)
            } catch (e: Exception) {
                Toast.makeText(this, "No se pudo abrir el enlace de Termux", Toast.LENGTH_SHORT).show()
            }
        }

        btnFontMinus.setOnClickListener {
            editorView.adjustFontSize(-1f)
            tvFontSize.text = "${editorView.getFontSizeSp().toInt()}sp"
        }

        btnFontPlus.setOnClickListener {
            editorView.adjustFontSize(1f)
            tvFontSize.text = "${editorView.getFontSizeSp().toInt()}sp"
        }

        refreshTermuxStatus()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        when {
            drawerLayout.isDrawerOpen(GravityCompat.START) -> drawerLayout.closeDrawer(GravityCompat.START)
            drawerLayout.isDrawerOpen(GravityCompat.END) -> drawerLayout.closeDrawer(GravityCompat.END)
            else -> super.onBackPressed()
        }
    }

    private fun refreshTermuxStatus() {
        val hasTermux = isPackageInstalled("com.termux")
        val hasX11 = isPackageInstalled("com.termux.x11")
        tvTermuxStatus.text = if (hasTermux) {
            "Termux: instalado\nTermux:X11: ${if (hasX11) "instalado" else "no instalado"}"
        } else {
            "Termux: no instalado\nInstálalo para habilitar compilación."
        }
        btnInstallTermux.visibility = if (hasTermux) View.GONE else View.VISIBLE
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
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                setTextColor(if (selected) Color.WHITE else Color.parseColor("#B5B5B5"))
                setBackgroundColor(if (selected) Color.parseColor("#1E1E1E") else Color.parseColor("#2D2D2D"))
                val lp = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(34)
                )
                lp.setMargins(0, 0, 0, dp(4))
                layoutParams = lp
                setPadding(dp(10), 0, dp(10), 0)
                setOnClickListener {
                    if (tab.key != activeTabKey) {
                        openOrSwitchTab(tab.key, tab.name, tab.file, tab.content)
                        drawerLayout.closeDrawer(GravityCompat.START)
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

    private fun showRenameSymbolDialog(prefillOld: String? = null) {
        val detected = prefillOld ?: editorView.getSelectedOrIdentifierAtCursor() ?: ""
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
