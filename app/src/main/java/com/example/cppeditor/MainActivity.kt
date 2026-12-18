package com.example.cppeditor

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Button
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.documentfile.provider.DocumentFile
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

class MainActivity : AppCompatActivity() {

    private lateinit var editorView: EditorView
    private lateinit var fileExplorer: FileExplorerDialog
    private var currentFile: DocumentFile? = null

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

        // Configurar barra de símbolos rápidos
        val symbols = listOf("{", "}", "(", ")", "[", "]", ";", "::", "->", "\"", "'", "Tab")
        quickBar.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        quickBar.adapter = QuickBarAdapter(symbols) { symbol ->
            insertSymbol(symbol)
        }

        // Explorador de archivos
        fileExplorer = FileExplorerDialog(this) { file, content ->
            currentFile = file
            editorView.setText(content)
            editorView.syncToNative()
            Toast.makeText(this, "Abierto: ${file.name}", Toast.LENGTH_SHORT).show()
        }

        // Botón Abrir carpeta
        btnOpen.setOnClickListener {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            openDirectoryLauncher.launch(intent)
        }

        // Botón Guardar
        btnSave.setOnClickListener {
            val file = currentFile
            if (file == null) {
                Toast.makeText(this, "No hay archivo abierto", Toast.LENGTH_SHORT).show()
            } else {
                editorView.syncToNative()
                val content = NativeBridge.getText()
                val success = FileExplorerDialog.writeFileContent(this, file, content)
                Toast.makeText(
                    this,
                    if (success) "Guardado" else "Error al guardar",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        // Botón Compilar (verifica Termux)
        btnCompile.setOnClickListener {
            if (isPackageInstalled("com.termux")) {
                Toast.makeText(this, "Termux instalado. Compilación disponible.", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Termux no instalado", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun insertSymbol(symbol: String) {
        if (symbol == "Tab") {
            val cursor = editorView.selectionStart
            editorView.text?.insert(cursor, "    ")
        } else {
            val cursor = editorView.selectionStart
            editorView.text?.insert(cursor, symbol)
        }
        editorView.syncToNative()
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
