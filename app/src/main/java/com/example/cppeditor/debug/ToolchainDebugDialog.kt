package com.example.cppeditor.debug

import android.app.AlertDialog
import android.content.Context
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.File

object ToolchainDebugDialog {

    fun show(
        context: Context,
        cacheSizeProvider: () -> Long = { 0L },
        onClearCache: () -> Int = { 0 },
        onChanged: () -> Unit = {}
    ) {
        val current = MobileToolchainValidator.loadOverride(context).orEmpty()
        val currentReport = MobileToolchainValidator.inspect(current)
        val cacheKb = cacheSizeProvider() / 1024

        val density = context.resources.displayMetrics.density
        val pad = (16 * density).toInt()

        val infoView = TextView(context).apply {
            textSize = 12f
            text = "Estado actual: ${currentReport.summary}\nCaché build_cache: ${cacheKb} KB"
        }

        val input = EditText(context).apply {
            hint = File(context.filesDir, "toolchains/llvm").absolutePath
            setText(current)
            setSingleLine(true)
        }

        val createTestDirBtn = Button(context).apply {
            text = "Crear carpeta prueba (files/toolchains/llvm/bin)"
            setOnClickListener {
                val llvmDir = File(context.filesDir, "toolchains/llvm")
                val binDir = File(llvmDir, "bin")
                val created = binDir.mkdirs() || binDir.exists()
                if (!created) {
                    Toast.makeText(context, "No se pudo crear la carpeta", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                input.setText(llvmDir.absolutePath)
                val report = MobileToolchainValidator.saveOverride(context, llvmDir.absolutePath)
                infoView.text = "Estado actual: ${report.summary}\nCaché build_cache: ${cacheSizeProvider() / 1024} KB"
                Toast.makeText(context, report.summary, Toast.LENGTH_LONG).show()
                onChanged()
            }
        }

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            addView(infoView)
            addView(input)
            addView(createTestDirBtn)
        }

        AlertDialog.Builder(context)
            .setTitle("Toolchain C/C++ (Prueba)")
            .setView(container)
            .setPositiveButton("Guardar y validar") { _, _ ->
                val raw = input.text?.toString().orEmpty()
                val report = MobileToolchainValidator.saveOverride(context, raw)
                Toast.makeText(context, report.summary, Toast.LENGTH_LONG).show()
                onChanged()
            }
            .setNeutralButton("Limpiar caché") { _, _ ->
                val removed = onClearCache()
                Toast.makeText(context, "Archivos eliminados: $removed", Toast.LENGTH_SHORT).show()
                onChanged()
            }
            .setNegativeButton("Quitar override") { _, _ ->
                MobileToolchainValidator.clearOverride(context)
                Toast.makeText(context, "Override eliminado", Toast.LENGTH_SHORT).show()
                onChanged()
            }
            .show()
    }
}
