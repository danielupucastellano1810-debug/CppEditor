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
 * Explorador SAF tipo Obsidian.
 * - Persiste permisos de árbol y guarda la última treeUri en SharedPreferences.
 * - Renderiza carpetas/archivos compatibles con íconos vectoriales.
 * - Toque en carpeta: abrirla. Toque en archivo: abrirlo.
 * - Pulsación larga en carpeta: crear subcarpeta, renombrar, eliminar (recursivo).
 * - Pulsación larga en archivo: renombrar, eliminar.
 * - Crear archivo/carpeta desde la barra inferior (MainActivity).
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

    fun createFileInCurrent() {
        val folder = currentDocument
        if (folder == null) {
            Toast.makeText(context, "Abre una carpeta primero", Toast.LENGTH_SHORT).show()
            return
        }
        promptNewFile(folder)
    }

    fun createFolderInCurrent() {
        val folder = currentDocument
        if (folder == null) {
            Toast.makeText(context, "Abre una carpeta primero", Toast.LENGTH_SHORT).show()
            return
        }
        promptNewFolder(folder)
    }

    private fun render() {
        val container = container ?: return
        container.removeAllViews()
        val doc = currentDocument
        if (doc == null) {
            val hint = Button(context).apply {
                text = "Sin carpeta seleccionada"
                isEnabled = false
                textSize = 11f
                isAllCaps = false
                setTextColor(Color.parseColor("#666666"))
                setBackgroundColor(Color.TRANSPARENT)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(34)
                )
            }
            container.addView(hint)
            return
        }

        if (rootDocument != null && doc.uri != rootDocument?.uri) {
            container.addView(
                makeButton("..", R.drawable.ic_folder_up, {
                    currentDocument = doc.parentFile ?: rootDocument
                    render()
                }, null)
            )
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
                text = "(carpeta vacía)"
                isEnabled = false
                textSize = 10f
                isAllCaps = false
                setTextColor(Color.parseColor("#666666"))
                setBackgroundColor(Color.TRANSPARENT)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(30)
                )
            }
            container.addView(empty)
            return
        }

        for (file in children) {
            val icon = if (file.isDirectory) R.drawable.ic_folder else R.drawable.ic_file
            val label = file.name ?: "?"
            container.addView(
                makeButton(label, icon, {
                    if (file.isDirectory) {
                        currentDocument = file
                        render()
                    } else {
                        val content = readFileContent(context, file)
                        if (content != null) onFileSelected(file, content)
                    }
                }, {
                    if (file.isDirectory) showFolderMenu(file) else showFileMenu(file)
                })
            )
        }
    }

    private fun showFolderMenu(folder: DocumentFile) {
        val options = arrayOf("Crear subcarpeta", "Renombrar", "Eliminar")
        AlertDialog.Builder(context)
            .setTitle(folder.name ?: "Carpeta")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> promptNewFolder(folder)
                    1 -> promptRename(folder)
                    2 -> confirmDelete(folder)
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun showFileMenu(file: DocumentFile) {
        val options = arrayOf("Renombrar", "Eliminar")
        AlertDialog.Builder(context)
            .setTitle(file.name ?: "Archivo")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> promptRename(file)
                    1 -> confirmDelete(file)
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun promptNewFile(parent: DocumentFile) {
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
                val finalName = normalizeFileName(input.text.toString().trim())
                createFile(parent, finalName)
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun promptNewFolder(parent: DocumentFile) {
        val input = EditText(context).apply {
            hint = "nombre_carpeta"
            inputType = InputType.TYPE_CLASS_TEXT
        }
        AlertDialog.Builder(context)
            .setTitle("Nueva carpeta")
            .setView(input)
            .setPositiveButton("Crear") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isEmpty()) {
                    Toast.makeText(context, "Nombre vacío", Toast.LENGTH_SHORT).show()
                } else {
                    val created = parent.createDirectory(name)
                    if (created == null) {
                        Toast.makeText(context, "No se pudo crear la carpeta", Toast.LENGTH_SHORT).show()
                    }
                    render()
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun promptRename(file: DocumentFile) {
        val input = EditText(context).apply {
            setText(file.name ?: "")
            setSelection(text.length)
            inputType = InputType.TYPE_CLASS_TEXT
        }
        AlertDialog.Builder(context)
            .setTitle("Renombrar")
            .setView(input)
            .setPositiveButton("Renombrar") { _, _ ->
                val newName = input.text.toString().trim()
                if (newName.isEmpty() || newName == file.name) return@setPositiveButton
                val ok = file.renameTo(newName)
                if (!ok) {
                    Toast.makeText(context, "No se pudo renombrar", Toast.LENGTH_SHORT).show()
                }
                render()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun confirmDelete(file: DocumentFile) {
        val label = if (file.isDirectory) "carpeta y todo su contenido" else "archivo"
        AlertDialog.Builder(context)
            .setTitle("Eliminar")
            .setMessage("¿Eliminar $label '${file.name}'?")
            .setPositiveButton("Eliminar") { _, _ ->
                val ok = deleteRecursive(file)
                if (!ok) {
                    Toast.makeText(context, "No se pudo eliminar", Toast.LENGTH_SHORT).show()
                } else if (currentDocument?.uri == file.uri) {
                    currentDocument = rootDocument
                }
                render()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun deleteRecursive(file: DocumentFile): Boolean {
        if (file.isDirectory) {
            for (child in file.listFiles()) {
                if (!deleteRecursive(child)) return false
            }
        }
        return file.delete()
    }

    private fun createFile(parent: DocumentFile, name: String) {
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

    private fun makeButton(
        label: String,
        iconRes: Int?,
        onClick: () -> Unit,
        onLongClick: (() -> Unit)?
    ): Button {
        return Button(context).apply {
            text = label
            textSize = 12f
            isAllCaps = false
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            setTextColor(Color.parseColor("#E6E6E6"))
            setBackgroundResource(R.drawable.bg_button)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(36)
            ).apply { setMargins(0, 0, 0, dp(2)) }
            setPadding(dp(10), 0, dp(10), 0)
            if (iconRes != null) {
                setCompoundDrawablesWithIntrinsicBounds(iconRes, 0, 0, 0)
                compoundDrawablePadding = dp(8)
            }
            setOnClickListener { onClick() }
            if (onLongClick != null) {
                setOnLongClickListener { onLongClick(); true }
            }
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
