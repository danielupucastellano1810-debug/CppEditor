package com.example.cppeditor

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.provider.DocumentsContract
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.AppCompatButton
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat

class EditorDialogs(
    private val activity: MainActivity,
    private val applyPressFeedback: (View) -> Unit
) {
    fun resolveRenameIconRes(): Int {
        val pencilId = activity.resources.getIdentifier("ic_rename_pencil", "drawable", activity.packageName)
        return if (pencilId != 0) pencilId else R.drawable.ic_rename_var
    }

    fun makeDialogInput(
        text: String = "",
        hint: String = "",
        enabled: Boolean = true
    ): EditText {
        val d = activity.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()
        return EditText(activity).apply {
            setText(text)
            this.hint = hint
            isEnabled = enabled
            isFocusable = enabled
            isFocusableInTouchMode = enabled
            setSingleLine(true)
            textSize = 14f
            background = ContextCompat.getDrawable(activity, R.drawable.bg_dialog_input)
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            setTextColor(
                ContextCompat.getColor(
                    activity,
                    if (enabled) R.color.text_primary else R.color.text_secondary
                )
            )
            setHintTextColor(ContextCompat.getColor(activity, R.color.text_muted))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
    }

    fun showStyledDialog(
        title: String,
        iconRes: Int? = null,
        message: String? = null,
        contentView: View? = null,
        positiveText: String = "Aceptar",
        positiveIsPrimary: Boolean = true,
        negativeText: String? = "Cancelar",
        onPositive: (() -> Unit)? = null
    ) {
        val d = activity.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = ContextCompat.getDrawable(activity, R.drawable.bg_dialog_surface)
            setPadding(dp(20f), dp(18f), dp(20f), dp(16f))
        }

        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val tvTitle = TextView(activity).apply {
            text = title
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(activity, R.color.text_primary))
        }
        header.addView(tvTitle)

        if (iconRes != null) {
            val ivIcon = ImageView(activity).apply {
                setImageResource(iconRes)
                ImageViewCompat.setImageTintList(
                    this,
                    ColorStateList.valueOf(ContextCompat.getColor(activity, R.color.text_secondary))
                )
                layoutParams = LinearLayout.LayoutParams(dp(18f), dp(18f)).apply {
                    marginStart = dp(8f)
                }
            }
            header.addView(ivIcon)
        }
        root.addView(header)

        if (!message.isNullOrBlank()) {
            val tvMsg = TextView(activity).apply {
                text = message
                textSize = 13.5f
                setLineSpacing(0f, 1.25f)
                setTextColor(ContextCompat.getColor(activity, R.color.text_secondary))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10f) }
            }
            root.addView(tvMsg)
        }

        if (contentView != null) {
            val container = FrameLayout(activity).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(12f) }
            }
            container.addView(contentView)
            root.addView(container)
        }

        val actions = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(18f) }
        }

        val dialog = AlertDialog.Builder(activity).setView(root).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        if (negativeText != null) {
            val btnNeg = AppCompatButton(activity).apply {
                text = negativeText
                textSize = 13f
                isAllCaps = false
                background = ContextCompat.getDrawable(activity, R.drawable.bg_btn_settings)
                setTextColor(ContextCompat.getColor(activity, R.color.text_primary))
                setPadding(dp(16f), 0, dp(16f), 0)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40f)).apply {
                    marginEnd = dp(10f)
                }
                applyPressFeedback(this)
                setOnClickListener { dialog.dismiss() }
            }
            actions.addView(btnNeg)
        }

        val btnPos = AppCompatButton(activity).apply {
            text = positiveText
            textSize = 13f
            isAllCaps = false
            setTypeface(typeface, Typeface.BOLD)
            background = ContextCompat.getDrawable(
                activity,
                if (positiveIsPrimary) R.drawable.bg_btn_primary else R.drawable.bg_btn_settings
            )
            setTextColor(ContextCompat.getColor(activity, R.color.text_primary))
            setPadding(dp(18f), 0, dp(18f), 0)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40f))
            applyPressFeedback(this)
            setOnClickListener {
                onPositive?.invoke()
                dialog.dismiss()
            }
        }
        actions.addView(btnPos)

        root.addView(actions)
        dialog.show()
    }

    fun showRenameSymbolDialog(
        initialName: String,
        onRename: (oldName: String, newName: String) -> Unit
    ) {
        val d = activity.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()

        val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

        val lblCurrent = TextView(activity).apply {
            text = if (initialName.isNotEmpty()) "Nombre actual: $initialName" else "Variable a renombrar:"
            textSize = 12.5f
            setTextColor(ContextCompat.getColor(activity, R.color.text_secondary))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6f) }
        }
        val etCurrent = makeDialogInput(
            text = initialName,
            hint = "Variable a renombrar...",
            enabled = true
        ).apply { setSelection(initialName.length) }

        val lblNew = TextView(activity).apply {
            text = "Nuevo nombre:"
            textSize = 12.5f
            setTextColor(ContextCompat.getColor(activity, R.color.text_secondary))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(14f)
                bottomMargin = dp(6f)
            }
        }
        val etNew = makeDialogInput(hint = "Nuevo nombre...", enabled = true)

        box.addView(lblCurrent)
        box.addView(etCurrent)
        box.addView(lblNew)
        box.addView(etNew)

        showStyledDialog(
            title = "Renombrar símbolo",
            iconRes = resolveRenameIconRes(),
            contentView = box,
            positiveText = "Renombrar",
            negativeText = "Cancelar",
            onPositive = {
                val oldName = etCurrent.text?.toString()?.trim().orEmpty()
                val newName = etNew.text?.toString()?.trim().orEmpty()
                if (oldName.isNotEmpty() && newName.isNotEmpty() && oldName != newName) {
                    onRename(oldName, newName)
                }
            }
        )

        if (initialName.isNotEmpty()) etNew.requestFocus() else etCurrent.requestFocus()
    }

    fun showEntryContextMenu(
        entry: TreeExplorerController.Entry,
        isRoot: Boolean,
        parentDocId: String?,
        onCreateFile: (String?) -> Unit,
        onCreateFolder: (String?) -> Unit,
        onRename: (TreeExplorerController.Entry, String?) -> Unit,
        onDelete: (TreeExplorerController.Entry, Boolean, String?) -> Unit
    ) {
        val options = when {
            entry.isDirectory && isRoot -> arrayOf("Nuevo archivo", "Nueva carpeta")
            entry.isDirectory -> arrayOf("Nuevo archivo", "Nueva carpeta", "Renombrar", "Borrar")
            else -> arrayOf("Renombrar", "Borrar")
        }

        val d = activity.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = ContextCompat.getDrawable(activity, R.drawable.bg_dialog_surface)
            setPadding(dp(12f), dp(14f), dp(12f), dp(12f))
        }

        val tvTitle = TextView(activity).apply {
            text = entry.name
            textSize = 16f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(activity, R.color.text_primary))
            setPadding(dp(8f), 0, dp(8f), dp(10f))
        }
        root.addView(tvTitle)

        val dialog = AlertDialog.Builder(activity).setView(root).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        for (option in options) {
            val row = AppCompatButton(activity).apply {
                text = option
                textSize = 13.5f
                isAllCaps = false
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                background = ContextCompat.getDrawable(activity, R.drawable.bg_btn_settings)
                setTextColor(ContextCompat.getColor(activity, R.color.text_primary))
                setPadding(dp(14f), 0, dp(14f), 0)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(42f)
                ).apply { topMargin = dp(6f) }
                applyPressFeedback(this)
                setOnClickListener {
                    dialog.dismiss()
                    when (option) {
                        "Nuevo archivo" -> onCreateFile(entry.docId)
                        "Nueva carpeta" -> onCreateFolder(entry.docId)
                        "Renombrar" -> onRename(entry, parentDocId)
                        "Borrar" -> onDelete(entry, isRoot, parentDocId)
                    }
                }
            }
            root.addView(row)
        }
        dialog.show()
    }

    fun showCreateFileDialog(
        targetDocId: String?,
        onCreate: (fileName: String, targetDocId: String?) -> Unit
    ) {
        val input = makeDialogInput(hint = "Ej: main.cpp, script.py o nota")
        showStyledDialog(
            title = "Nuevo archivo",
            iconRes = R.drawable.ic_new_file,
            contentView = input,
            positiveText = "Crear",
            negativeText = "Cancelar",
            onPositive = {
                val fileName = input.text?.toString()?.trim().orEmpty()
                if (fileName.isNotEmpty()) onCreate(fileName, targetDocId)
            }
        )
        input.requestFocus()
    }

    fun showCreateFolderDialog(
        targetDocId: String?,
        onCreate: (folderName: String, targetDocId: String?) -> Unit
    ) {
        val input = makeDialogInput(hint = "src")
        showStyledDialog(
            title = "Nueva carpeta",
            iconRes = R.drawable.ic_new_folder,
            contentView = input,
            positiveText = "Crear",
            negativeText = "Cancelar",
            onPositive = {
                val name = input.text?.toString()?.trim().orEmpty()
                if (name.isNotEmpty()) onCreate(name, targetDocId)
            }
        )
        input.requestFocus()
    }

    fun showRenameEntryDialog(
        entry: TreeExplorerController.Entry,
        parentDocId: String?,
        onRename: (TreeExplorerController.Entry, String?, String) -> Unit
    ) {
        val input = makeDialogInput(text = entry.name, hint = "Nuevo nombre...")
        input.setSelection(entry.name.length)
        showStyledDialog(
            title = "Renombrar",
            iconRes = resolveRenameIconRes(),
            contentView = input,
            positiveText = "Renombrar",
            negativeText = "Cancelar",
            onPositive = {
                val newName = input.text?.toString()?.trim().orEmpty()
                if (newName.isNotEmpty() && newName != entry.name) {
                    onRename(entry, parentDocId, newName)
                }
            }
        )
        input.requestFocus()
    }

    fun confirmDeleteEntry(
        entry: TreeExplorerController.Entry,
        isRoot: Boolean,
        parentDocId: String?,
        onDeleteConfirmed: () -> Unit
    ) {
        if (isRoot) return
        val kind = if (entry.isDirectory) "la carpeta" else "el archivo"
        showStyledDialog(
            title = "Borrar",
            message = "¿Borrar $kind \"${entry.name}\"?",
            positiveText = "Borrar",
            positiveIsPrimary = false,
            negativeText = "Cancelar",
            onPositive = onDeleteConfirmed
        )
    }

    fun helperCreateDocument(
        treeUri: android.net.Uri,
        parentDocId: String,
        mimeType: String,
        name: String
    ): android.net.Uri? {
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
        return runCatching {
            DocumentsContract.createDocument(activity.contentResolver, parentUri, mimeType, name)
        }.getOrNull()
    }
}
