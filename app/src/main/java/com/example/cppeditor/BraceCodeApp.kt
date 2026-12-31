package com.example.cppeditor

import android.app.Application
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

    override fun onCreate() {
        super.onCreate()
        LanguageRegistry.register(PlainTextLanguage, isFallback = true)

        executionBackend = RoutingExecutionBackend(
            backends = listOf(
                LocalCppBackend(
                    appFilesDir = filesDir,
                    toolchainResolver = { resolveLocalCppToolchainDir() }
                )
            ),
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

    private fun resolveLocalCppToolchainDir(): File? {
        val candidate = File(filesDir, "toolchains/llvm")
        return candidate.takeIf { it.exists() && it.isDirectory }
    }
}
