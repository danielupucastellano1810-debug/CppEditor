package com.example.cppeditor

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.documentfile.provider.DocumentFile
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter

/**
 * Explorador SAF basado en contenedor.
 * - Persiste permisos de árbol y guarda la última treeUri en SharedPreferences.
 * - Renderiza árbol de carpetas/archivos compatibles con íconos vectoriales.
 * - "Nuevo archivo" con extensión .cpp por defecto si no se indica extensión.
 */
class FileExplorerDialog(
    private val context: Context,
    private val onFileSelected: (DocumentFile, String) -> Unit
) {
    private var rootDocument: DocumentFile? = null
    private var currentDocument: DocumentFile? = null
    private var container: LinearLayout? = null

    fun attachTo(container: LinearLayout) {
        this.container = container
        render()
    }

    fun onDirectorySelected(treeUri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        try {
            context.contentResolver.takePersistableUriPermission(treeUri, flags)
        } catch (_: SecurityException) {
        }
        val doc = DocumentFile.fromTreeUri(context, treeUri)
        if (doc == null) {
            clearSavedTreeUri(context)
            return
        }
        rootDocument = doc
        currentDocument = doc
        saveTreeUri(context, treeUri)
        render()
    }

    private fun render() {
        val container = container ?: return
        container.removeAllViews()
        val doc = currentDocument ?: run {
            val hint = Button(context).apply {
                text = "Sin carpeta seleccionada"
                isEnabled = false
                textSize = 11f
                isAllCaps = false
                setTextColor(Color.parseColor("#666666"))
                setBackgroundColor(Color.TRANSPARENT)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(34)
                )
            }
            container.addView(hint)
            return
        }

        if (rootDocument != null && doc.uri != rootDocument?.uri) {
            container.addView(makeButton("..", R.drawable.ic_folder_up) {
                currentDocument = doc.parentFile ?: rootDocument
                render()
            })
        }

        if (doc.isDirectory) {
            container.addView(makeButton("Nuevo archivo", R.drawable.ic_add_file) {
                showNewFileDialog(doc)
            })
        }

        val children = doc.listFiles().filter { file ->
            if (file.isDirectory) return@filter true
            val name = file.name ?: return@filter false
            allowedNames.contains(name) || allowedExtensions.any { name.endsWith(it, ignoreCase = true) }
        }.sortedWith(
            compareBy({ !it.isDirectory }, { it.name?.lowercase() ?: "" })
        )

        if (children.isEmpty()) {
            val empty = Button(context).apply {
                text = "(carpeta vacía o sin archivos compatibles)"
                isEnabled = false
                textSize = 10f
                isAllCaps = false
                setTextColor(Color.parseColor("#666666"))
                setBackgroundColor(Color.TRANSPARENT)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(30)
                )
            }
            container.addView(empty)
            return
        }

        for (file in children) {
            val icon = if (file.isDirectory) R.drawable.ic_folder else R.drawable.ic_file
            val label = file.name ?: "?"
            container.addView(makeButton(label, icon) {
                if (file.isDirectory) {
                    currentDocument = file
                    render()
                } else {
                    val content = readFileContent(context, file)
                    if (content != null) {
                        onFileSelected(file, content)
                    }
                }
            })
        }
    }

    private fun showNewFileDialog(parent: DocumentFile) {
        val input = EditText(context).apply {
            hint = "nombre.cpp"
            setText("nuevo.cpp")
            inputType = InputType.TYPE_CLASS_TEXT
        }
        AlertDialog.Builder(context)
            .setTitle("Nuevo archivo")
            .setMessage("Si no indicas extensión, se creará como .cpp")
            .setView(input)
            .setPositiveButton("Crear") { _, _ ->
                val rawName = input.text.toString().trim()
                val finalName = normalizeFileName(rawName)
                createNewFile(parent, finalName)
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun createNewFile(parent: DocumentFile, name: String) {
        try {
            val newFile = parent.createFile("text/x-c++src", name)
                ?: parent.createFile("text/plain", name)
            if (newFile != null) {
                onFileSelected(newFile, "")
            } else {
                Toast.makeText(context, "No se pudo crear el archivo", Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            Toast.makeText(context, "Error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
        render()
    }

    private fun normalizeFileName(rawName: String): String {
        val trimmed = rawName.trim().ifEmpty { "nuevo.cpp" }
        val lastDot = trimmed.lastIndexOf('.')
        val lastSep = trimmed.lastIndexOfAny(charArrayOf('/', '\\'))
        val hasExtension = lastDot > lastSep && lastDot < trimmed.length - 1
        return if (hasExtension) trimmed else "$trimmed.cpp"
    }

    private fun makeButton(label: String, iconRes: Int? = null, onClick: () -> Unit): Button {
        return Button(context).apply {
            text = label
            textSize = 12f
            isAllCaps = false
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            setTextColor(Color.parseColor("#E6E6E6"))
            setBackgroundResource(R.drawable.bg_button)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(36)
            ).apply {
                setMargins(0, 0, 0, dp(2))
            }
            setPadding(dp(10), 0, dp(10), 0)
            if (iconRes != null) {
                setCompoundDrawablesWithIntrinsicBounds(iconRes, 0, 0, 0)
                compoundDrawablePadding = dp(8)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).toInt()

    companion object {
        private const val PREFS_NAME = "cpp_editor_prefs"
        private const val KEY_TREE_URI = "last_tree_uri"

        private val allowedExtensions = listOf(
            ".cpp", ".cc", ".cxx", ".c++",
            ".h", ".hpp", ".hh", ".hxx",
            ".c", ".txt"
        )
        private val allowedNames = listOf("CMakeLists.txt")

        private fun saveTreeUri(context: Context, uri: Uri) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_TREE_URI, uri.toString())
                .apply()
        }

        fun getSavedTreeUri(context: Context): Uri? {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val saved = prefs.getString(KEY_TREE_URI, null) ?: return null
            return try {
                Uri.parse(saved)
            } catch (_: Exception) {
                null
            }
        }

        fun clearSavedTreeUri(context: Context) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_TREE_URI)
                .apply()
        }

        fun readFileContent(context: Context, file: DocumentFile): String? {
            return try {
                context.contentResolver.openInputStream(file.uri)?.use { input ->
                    BufferedReader(InputStreamReader(input)).readText()
                }
            } catch (_: Exception) {
                null
            }
        }

        fun writeFileContent(context: Context, file: DocumentFile, content: String): Boolean {
            return try {
                context.contentResolver.openOutputStream(file.uri, "wt")?.use { output ->
                    OutputStreamWriter(output).use { writer ->
                        writer.write(content)
                    }
                }
                true
            } catch (_: Exception) {
                false
            }
        }
    }
}
