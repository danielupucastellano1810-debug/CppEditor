package com.example.cppeditor.debug

import android.content.Context
import android.net.Uri
import java.io.File

object MobileToolchainValidator {

    private const val PREFS_NAME = "cpp_editor_prefs"
    private const val KEY_OVERRIDE = "toolchain_llvm_dir_override"

    data class Report(
        val inputPath: String,
        val normalizedDir: File?,
        val exists: Boolean,
        val isDirectory: Boolean,
        val hasBinClang: Boolean,
        val hasBinClangPlusPlus: Boolean,
        val hasNativeSoFallback: Boolean,
        val anyExecutable: Boolean,
        val isInExternalStorage: Boolean,
        val summary: String
    )

    fun normalizePath(rawPath: String): String {
        val trimmed = rawPath.trim()
        if (trimmed.startsWith("content://") || trimmed.startsWith("file://")) {
            val parsed = Uri.parse(trimmed)
            parsed.path?.let { return it }
        }
        return trimmed
    }

    fun inspect(rawPath: String): Report {
        val normalized = normalizePath(rawPath)
        if (normalized.isBlank()) {
            return Report(
                inputPath = rawPath,
                normalizedDir = null,
                exists = false,
                isDirectory = false,
                hasBinClang = false,
                hasBinClangPlusPlus = false,
                hasNativeSoFallback = false,
                anyExecutable = false,
                isInExternalStorage = false,
                summary = "Ruta vacía: se usará la detección automática (filesDir / nativeLibraryDir)."
            )
        }

        val dir = File(normalized)
        val exists = dir.exists()
        val isDir = exists && dir.isDirectory

        val clangBin = File(dir, "bin/clang")
        val clangPpBin = File(dir, "bin/clang++")
        val soClang = File(dir, "libclang.so")
        val soClangPp = File(dir, "libclang++.so")

        val hasBinClang = clangBin.exists() && clangBin.isFile
        val hasBinClangPp = clangPpBin.exists() && clangPpBin.isFile
        val hasSo = (soClang.exists() && soClang.isFile) || (soClangPp.exists() && soClangPp.isFile)

        val anyExec = listOf(clangBin, clangPpBin, soClang, soClangPp).any { it.exists() && it.canExecute() }
        val external = normalized.startsWith("/storage/") || normalized.startsWith("/sdcard/")

        val summary = buildString {
            when {
                !exists -> append("No existe la ruta: $normalized")
                !isDir -> append("La ruta no es una carpeta: $normalized")
                !hasBinClang && !hasBinClangPp && !hasSo ->
                    append("Carpeta sin bin/clang, bin/clang++ ni libclang*.so")
                external ->
                    append("Toolchain detectado en almacenamiento externo (Android 10+ suele bloquear exec() aquí)")
                !anyExec ->
                    append("Binarios encontrados, pero sin permiso de ejecución (canExecute=false)")
                else ->
                    append("Toolchain válido y con al menos un binario ejecutable")
            }
        }

        return Report(
            inputPath = rawPath,
            normalizedDir = dir,
            exists = exists,
            isDirectory = isDir,
            hasBinClang = hasBinClang,
            hasBinClangPlusPlus = hasBinClangPp,
            hasNativeSoFallback = hasSo,
            anyExecutable = anyExec,
            isInExternalStorage = external,
            summary = summary
        )
    }

    fun saveOverride(context: Context, rawPath: String): Report {
        val report = inspect(rawPath)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
        val clean = normalizePath(rawPath)
        if (clean.isBlank()) {
            prefs.remove(KEY_OVERRIDE)
        } else {
            prefs.putString(KEY_OVERRIDE, clean)
        }
        prefs.apply()
        return report
    }

    fun loadOverride(context: Context): String? =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_OVERRIDE, null)

    fun clearOverride(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_OVERRIDE)
            .apply()
    }
}
