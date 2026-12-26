package com.example.cppeditor

import android.app.Application
import com.example.cppeditor.language.LanguageRegistry
import com.example.cppeditor.language.PlainTextLanguage
import com.example.cppeditor.languages.c.CLanguage
import com.example.cppeditor.languages.cpp.CppLanguage
import com.example.cppeditor.languages.python.PythonLanguage

class BraceCodeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        LanguageRegistry.register(PlainTextLanguage, isFallback = true)
        LanguageRegistry.register(CppLanguage)
        LanguageRegistry.register(CLanguage)
        LanguageRegistry.register(PythonLanguage)
    }
}
