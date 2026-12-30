package com.example.cppeditor.language

import android.content.Context
import android.view.LayoutInflater
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.switchmaterial.SwitchMaterial

object PluginsDialog {
    fun show(
        context: Context,
        onPluginsChanged: () -> Unit
    ) {
        val catalog = PluginManager.catalog()
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (16 * context.resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
        }

        if (catalog.isEmpty()) {
            container.addView(TextView(context).apply {
                text = "No hay extensiones disponibles."
            })
        } else {
            catalog.forEach { entry ->
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    val padV = (8 * context.resources.displayMetrics.density).toInt()
                    setPadding(0, padV, 0, padV)
                }

                val sw = SwitchMaterial(context).apply {
                    text = entry.displayName
                    isChecked = PluginManager.isEnabled(entry.id)
                    setOnCheckedChangeListener { _, isChecked ->
                        PluginManager.setEnabled(entry.id, isChecked)
                        onPluginsChanged()
                    }
                }

                val desc = TextView(context).apply {
                    text = entry.description
                    textSize = 12f
                    alpha = 0.75f
                }

                row.addView(sw)
                row.addView(desc)
                container.addView(row)
            }
        }

        AlertDialog.Builder(context)
            .setTitle("Extensiones / Lenguajes")
            .setView(container)
            .setPositiveButton("Cerrar", null)
            .show()
    }
}
