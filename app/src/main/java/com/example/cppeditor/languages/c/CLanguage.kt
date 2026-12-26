package com.example.cppeditor.languages.c

import com.example.cppeditor.R
import com.example.cppeditor.language.AutocompleteProvider
import com.example.cppeditor.language.BuildRunner
import com.example.cppeditor.language.DiagnosticsProvider
import com.example.cppeditor.language.LanguageSupport
import com.example.cppeditor.language.SyntaxHighlighter
import com.example.cppeditor.languages.cpp.CppAutocompleteProvider
import com.example.cppeditor.languages.cpp.CppDiagnosticsProvider
import com.example.cppeditor.languages.cpp.CppHighlighter

object CLanguage : LanguageSupport {
    override val id: String = "c"
    override val displayName: String = "C"
    override val extensions: Set<String> = setOf("c", "h")
    override val iconRes: Int = R.drawable.ic_cpp
    override val lineComment: String = "//"

    override val highlighter: SyntaxHighlighter = CppHighlighter()
    override val autocomplete: AutocompleteProvider = CppAutocompleteProvider()
    override val diagnostics: DiagnosticsProvider = CppDiagnosticsProvider()
    override val buildRunner: BuildRunner = object : BuildRunner {
        override fun buildCommand(fileName: String, workDir: String, profileFlags: String): String {
            val safeFile = fileName.replace("'", "'\\''")
            val safeDir = workDir.replace("'", "'\\''")
            return "cd '$safeDir' && " +
                "COMPILER=\$(command -v clang >/dev/null 2>&1 && echo 'clang' || echo 'gcc'); " +
                "\$COMPILER -std=c17 $profileFlags -I. '$safeFile' -o \"\$HOME/.cache/brace_app_out\" && " +
                "chmod +x \"\$HOME/.cache/brace_app_out\" && \"\$HOME/.cache/brace_app_out\""
        }
    }
}
