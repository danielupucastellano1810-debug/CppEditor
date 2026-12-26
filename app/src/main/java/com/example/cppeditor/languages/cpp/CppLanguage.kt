package com.example.cppeditor.languages.cpp

import com.example.cppeditor.R
import com.example.cppeditor.language.AutocompleteProvider
import com.example.cppeditor.language.BuildRunner
import com.example.cppeditor.language.DiagnosticsProvider
import com.example.cppeditor.language.LanguageSupport
import com.example.cppeditor.language.SyntaxHighlighter

object CppLanguage : LanguageSupport {
    override val id: String = "cpp"
    override val displayName: String = "C++"
    override val extensions: Set<String> = setOf("cpp", "cc", "cxx", "hpp", "hxx", "hh")
    override val iconRes: Int = R.drawable.ic_cpp
    override val lineComment: String = "//"

    override val highlighter: SyntaxHighlighter = CppHighlighter()
    override val autocomplete: AutocompleteProvider = CppAutocompleteProvider()
    override val diagnostics: DiagnosticsProvider = CppDiagnosticsProvider()
    override val buildRunner: BuildRunner = CppBuildRunner()
}
