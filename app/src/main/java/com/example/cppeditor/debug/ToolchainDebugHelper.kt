package com.example.cppeditor.debug

import android.content.Context
import java.io.File

object ToolchainDebugHelper {
    private const val PREFS_NAME = "cpp_editor_prefs"
    private const val KEY_OVERRIDE = "toolchain_llvm_dir_override"

    data class ValidationResult(
        val valid: Boolean,
        val dir: File?,
        val clang: File?,
        val clangPlusPlus: File?,
        val reason: String
    )

    fun setOverrideDir(context: Context, path: String?) {
        val editor = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
        if (path.isNullOrBlank()) {
            editor.remove(KEY_OVERRIDE)
        } else {
            editor.putString(KEY_OVERRIDE, path.trim())
        }
        editor.apply()
    }

    fun getOverrideDir(context: Context): String? =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_OVERRIDE, null)

    fun validateToolchainDir(dirPath: String): ValidationResult {
        val dir = File(dirPath.trim())
        if (!dir.exists() || !dir.isDirectory) {
            return ValidationResult(false, dir, null, null, "La carpeta no existe o no es directorio")
        }

        val clang = File(dir, "bin/clang").takeIf { it.exists() && it.isFile }
        val clangpp = File(dir, "bin/clang++").takeIf { it.exists() && it.isFile }

        if (clang == null && clangpp == null) {
            return ValidationResult(
                false, dir, null, null,
                "No se encontró bin/clang ni bin/clang++ dentro de ${dir.absolutePath}"
            )
        }

        return ValidationResult(
            valid = true,
            dir = dir,
            clang = clang,
            clangPlusPlus = clangpp,
            reason = "Toolchain detectado"
        )
    }
}
