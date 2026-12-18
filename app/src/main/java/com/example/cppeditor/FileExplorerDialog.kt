package com.example.cppeditor

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.documentfile.provider.DocumentFile
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter

/**
 * Diálogo explorador de archivos basado en Storage Access Framework.
 * Lista archivos .cpp, .h, .hpp, .txt y CMakeLists.txt de un árbol de directorios.
 */
class FileExplorerDialog(
    private val context: Context,
    private val onFileSelected: (DocumentFile, String) -> Unit
) {

    private var rootDocument: DocumentFile? = null
    private var currentDocument: DocumentFile? = null
    private var dialog: AlertDialog? = null

    private val allowedExtensions = listOf(".cpp", ".h", ".hpp", ".txt")
    private val allowedNames = listOf("CMakeLists.txt")

    fun show() {
        val builder = AlertDialog.Builder(context)
        builder.setTitle("Explorador de archivos")
        builder.setNegativeButton("Cancelar", null)
        dialog = builder.create()
        dialog?.show()
    }

    /**
     * Debe llamarse desde onActivityResult con el Uri del árbol seleccionado.
     */
    fun onDirectorySelected(treeUri: Uri) {
        // Persistir permisos
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        context.contentResolver.takePersistableUriPermission(treeUri, flags)

        rootDocument = DocumentFile.fromTreeUri(context, treeUri)
        currentDocument = rootDocument
        refreshList()
    }

    private fun refreshList() {
        val doc = currentDocument ?: return
        val children = doc.listFiles().filter { file ->
            if (file.isDirectory) return@filter true
            val name = file.name ?: return@filter false
            allowedNames.contains(name) || allowedExtensions.any { name.endsWith(it) }
        }.sortedWith(compareBy({ !it.isDirectory }, { it.name }))

        // Construir vista de lista simple
        val recyclerView = RecyclerView(context).apply {
            layoutManager = LinearLayoutManager(context)
            adapter = FileListAdapter(children) { file ->
                if (file.isDirectory) {
                    currentDocument = file
                    refreshList()
                } else {
                    val content = readFileContent(file)
                    if (content != null) {
                        onFileSelected(file, content)
                        dialog?.dismiss()
                    }
                }
            }
        }
        dialog?.setView(recyclerView)
    }

    private fun readFileContent(file: DocumentFile): String? {
        return try {
            context.contentResolver.openInputStream(file.uri)?.use { input ->
                BufferedReader(InputStreamReader(input)).readText()
            }
        } catch (e: Exception) {
            null
        }
    }

    companion object {
        fun writeFileContent(context: Context, file: DocumentFile, content: String): Boolean {
            return try {
                context.contentResolver.openOutputStream(file.uri, "wt")?.use { output ->
                    OutputStreamWriter(output).use { writer ->
                        writer.write(content)
                    }
                }
                true
            } catch (e: Exception) {
                false
            }
        }
    }

    private class FileListAdapter(
        private val files: List<DocumentFile>,
        private val onClick: (DocumentFile) -> Unit
    ) : RecyclerView.Adapter<FileListAdapter.ViewHolder>() {

        class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val name: TextView = view.findViewById(android.R.id.text1)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(android.R.layout.simple_list_item_1, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val file = files[position]
            val prefix = if (file.isDirectory) "📁 " else "📄 "
            holder.name.text = prefix + (file.name ?: "?")
            holder.itemView.setOnClickListener { onClick(file) }
        }

        override fun getItemCount(): Int = files.size
    }
}
