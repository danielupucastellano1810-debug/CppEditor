package com.example.cppeditor

import android.app.Application
import android.content.Context
import android.os.Build
import com.example.cppeditor.language.ExecutionBackend
import com.example.cppeditor.language.LanguagePluginEntry
import com.example.cppeditor.language.LanguageRegistry
import com.example.cppeditor.language.PlainTextLanguage
import com.example.cppeditor.language.PluginManager
import com.example.cppeditor.language.RoutingExecutionBackend
import com.example.cppeditor.language.UnconfiguredBackend
import com.example.cppeditor.languages.c.CLanguage
import com.example.cppeditor.languages.cpp.CppLanguage
import com.example.cppeditor.languages.cpp.LocalCppBackend
import com.example.cppeditor.languages.python.PythonLanguage
import java.io.File

class BraceCodeApp : Application() {

    lateinit var executionBackend: ExecutionBackend
        private set

    lateinit var localCppBackend: LocalCppBackend
        private set

    override fun onCreate() {
        super.onCreate()
        LanguageRegistry.register(PlainTextLanguage, isFallback = true)

        val cppBackend = LocalCppBackend(
            appFilesDir = filesDir,
            nativeLibraryDir = applicationInfo.nativeLibraryDir,
            toolchainResolver = { resolveLocalCppToolchainDir() },
            targetTriple = resolveTargetTriple()
        )
        localCppBackend = cppBackend

        executionBackend = RoutingExecutionBackend(
            backends = listOf(cppBackend),
            fallback = UnconfiguredBackend()
        )

        PluginManager.init(
            context = this,
            availablePlugins = listOf(
                LanguagePluginEntry(
                    id = CLanguage.id,
                    displayName = "C",
                    description = "Resaltado, autocompletado y compilación para C",
                    support = CLanguage
                ),
                LanguagePluginEntry(
                    id = CppLanguage.id,
                    displayName = "C++",
                    description = "Resaltado, autocompletado, diagnósticos y compilación para C++",
                    support = CppLanguage
                ),
                LanguagePluginEntry(
                    id = PythonLanguage.id,
                    displayName = "Python",
                    description = "Resaltado y ejecución básica para Python",
                    support = PythonLanguage
                )
            )
        )
    }

    private fun resolveTargetTriple(): String {
        val prefs = getSharedPreferences("cpp_editor_prefs", Context.MODE_PRIVATE)
        val overrideTriple = prefs.getString("toolchain_target_triple_override", null)
        if (!overrideTriple.isNullOrBlank()) {
            return overrideTriple.trim()
        }

        val primaryAbi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty()
        return when (primaryAbi) {
            "armeabi-v7a" -> "armv7a-linux-androideabi24"
            "x86_64" -> "x86_64-linux-android24"
            "x86" -> "i686-linux-android24"
            else -> "aarch64-linux-android24"
        }
    }

    private fun resolveLocalCppToolchainDir(): File? {
        val prefs = getSharedPreferences("cpp_editor_prefs", Context.MODE_PRIVATE)
        val overridePath = prefs.getString("toolchain_llvm_dir_override", null)
        if (!overridePath.isNullOrBlank()) {
            val overrideDir = File(overridePath)
            if (overrideDir.exists() && overrideDir.isDirectory) {
                return overrideDir
            }
        }

        val installedDir = File(filesDir, "toolchains/llvm")
        if (installedDir.exists() && installedDir.isDirectory) {
            return installedDir
        }

        val nativeLibDir = applicationInfo.nativeLibraryDir
        if (!nativeLibDir.isNullOrBlank()) {
            val nativeDir = File(nativeLibDir)
            if (nativeDir.exists() && nativeDir.isDirectory) {
                val hasToolchainLib = nativeDir.listFiles()?.any { file ->
                    file.name.startsWith("lib") &&
                        (file.name.contains("clang", ignoreCase = true) || file.name.contains("lld", ignoreCase = true))
                } == true
                if (hasToolchainLib) {
                    return nativeDir
                }
            }

            val nativeToolchainDir = File(nativeLibDir, "llvm")
            if (nativeToolchainDir.exists() && nativeToolchainDir.isDirectory) {
                return nativeToolchainDir
            }
        }

        return null
    }
}
