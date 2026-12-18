package com.example.cppeditor

import android.os.Bundle
import android.view.View
import android.widget.Button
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

    private lateinit var editorView: EditorView
    private lateinit var fileExplorer: FileExplorerDialog
    private var currentFile: DocumentFile? = null

    // Barra superior
    private lateinit var tvActiveFile: TextView
    private lateinit var tvModifiedIndicator: TextView

    // Panel de consola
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

        consolePanel = findViewById(R.id.consolePanel)
        tvConsoleOutput = findViewById(R.id.tvConsoleOutput)
        consoleScroll = findViewById(R.id.consoleScroll)
        val btnClearConsole = findViewById<Button>(R.id.btnClearConsole)
        val btnCloseConsole = findViewById<Button>(R.id.btnCloseConsole)

        // Texto inicial por defecto
        if (editorView.text.isNullOrEmpty()) {
            editorView.setText("#include <iostream>\n\nint main() {\n    std::cout << \"Hello CppEditor\" << std::endl;\n    return 0;\n}\n")
            editorView.syncToNative()
        }
        updateActiveTabName("main.cpp")
        setModifiedIndicator(false)

        // Marcar cambios sin guardar al editar
        editorView.onDocumentModified = {
            setModifiedIndicator(true)
        }

        // Barra inferior deslizable sobre el teclado
        val actions = listOf(
            QuickBarAdapter.QuickAction("TAB", "Tab"),
            QuickBarAdapter.QuickAction("SHIFT_TAB", "⇤"),
            QuickBarAdapter.QuickAction("UNDO", "↶"),
            QuickBarAdapter.QuickAction("REDO", "↷"),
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

        // Explorador de archivos (contrato original intacto)
        fileExplorer = FileExplorerDialog(this) { file, content ->
            currentFile = file
            editorView.setText(content)
            editorView.syncToNative()
            updateActiveTabName(file.name ?: "main.cpp")
            setModifiedIndicator(false)
            appendConsole("[INFO] Archivo abierto: ${file.name ?: "desconocido"}")
            Toast.makeText(this, "Abierto: ${file.name}", Toast.LENGTH_SHORT).show()
        }

        // Botón Abrir carpeta
        btnOpen.setOnClickListener {
            val intent = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT_TREE)
            openDirectoryLauncher.launch(intent)
        }

        // Botón Guardar
        btnSave.setOnClickListener {
            val file = currentFile
            if (file == null) {
                Toast.makeText(this, "No hay archivo abierto", Toast.LENGTH_SHORT).show()
                appendConsole("[WARN] No hay archivo abierto para guardar")
            } else {
                editorView.syncToNative()
                val content = NativeBridge.getText()
                val success = FileExplorerDialog.writeFileContent(this, file, content)
                if (success) {
                    setModifiedIndicator(false)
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
        }

        // Botón Compilar (conserva verificación de Termux y escribe en consola)
        btnCompile.setOnClickListener {
            val hasTermux = isPackageInstalled("com.termux")
            val hasTermuxX11 = isPackageInstalled("com.termux.x11")
            if (hasTermux) {
                val msg = "Termux instalado. Compilación disponible (Termux X11: ${if (hasTermuxX11) "sí" else "no"})."
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                appendConsole("[BUILD] $msg")
            } else {
                val msg = "Termux no instalado"
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                appendConsole("[BUILD] $msg")
            }
            setConsoleVisible(true)
        }

        // Panel de consola plegable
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
}
