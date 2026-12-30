package com.example.cppeditor

import android.app.Application
import com.example.cppeditor.language.LanguagePluginEntry
import com.example.cppeditor.language.LanguageRegistry
import com.example.cppeditor.language.PlainTextLanguage
import com.example.cppeditor.language.PluginManager
import com.example.cppeditor.languages.c.CLanguage
import com.example.cppeditor.languages.cpp.CppLanguage
import com.example.cppeditor.languages.python.PythonLanguage

class BraceCodeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        LanguageRegistry.register(PlainTextLanguage, isFallback = true)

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
}
