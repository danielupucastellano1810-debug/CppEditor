package com.example.cppeditor.languages.cpp

import com.example.cppeditor.language.AutocompleteProvider
import com.example.cppeditor.language.CompletionItem

class CppAutocompleteProvider : AutocompleteProvider {
    private val headers = listOf(
        "iostream", "vector", "string", "algorithm", "cmath", "cstdio", "cstdlib",
        "cstring", "map", "set", "unordered_map", "unordered_set", "utility",
        "memory", "fstream", "sstream", "iomanip", "array", "queue", "stack",
        "optional", "functional", "numeric", "limits", "chrono", "thread"
    )

    private val stdSymbols = listOf(
        "cout", "cin", "cerr", "endl", "vector", "string", "pair", "tuple",
        "map", "set", "unordered_map", "unordered_set", "array", "queue", "stack",
        "unique_ptr", "shared_ptr", "make_unique", "make_shared",
        "sort", "find", "min", "max", "swap", "move", "accumulate", "lower_bound", "upper_bound"
    )

    private val memberMethods = listOf(
        CompletionItem("push_back()", "push_back()", "method"),
        CompletionItem("emplace_back()", "emplace_back()", "method"),
        CompletionItem("pop_back()", "pop_back()", "method"),
        CompletionItem("size()", "size()", "method"),
        CompletionItem("empty()", "empty()", "method"),
        CompletionItem("clear()", "clear()", "method"),
        CompletionItem("reserve()", "reserve()", "method"),
        CompletionItem("resize()", "resize()", "method"),
        CompletionItem("front()", "front()", "method"),
        CompletionItem("back()", "back()", "method"),
        CompletionItem("at()", "at()", "method"),
        CompletionItem("begin()", "begin()", "method"),
        CompletionItem("end()", "end()", "method"),
        CompletionItem("find()", "find()", "method"),
        CompletionItem("substr()", "substr()", "method"),
        CompletionItem("c_str()", "c_str()", "method")
    )

    private val keywords = listOf(
        "auto", "bool", "break", "case", "catch", "char", "class", "const",
        "constexpr", "continue", "default", "delete", "do", "double", "else",
        "enum", "explicit", "export", "extern", "false", "float", "for", "friend",
        "if", "inline", "int", "long", "namespace", "new", "noexcept", "nullptr",
        "operator", "private", "protected", "public", "return", "sizeof", "static",
        "struct", "switch", "template", "this", "throw", "true", "try", "typedef",
        "typename", "using", "virtual", "void", "volatile", "while"
    )

    override fun suggestions(text: String, cursor: Int): List<CompletionItem> {
        val safeCursor = cursor.coerceIn(0, text.length)
        val lineStart = text.lastIndexOf('\n', safeCursor - 1) + 1
        val linePrefix = text.substring(lineStart, safeCursor)

        // 1) Modo #include <...>
        val incIdx = linePrefix.indexOf("#include")
        if (incIdx != -1) {
            val angleIdx = linePrefix.indexOf('<', incIdx)
            if (angleIdx != -1 && !linePrefix.substring(angleIdx + 1).contains('>')) {
                val query = linePrefix.substring(angleIdx + 1).trim()
                return headers
                    .filter { query.isEmpty() || it.startsWith(query, ignoreCase = true) }
                    .map { CompletionItem(it, it, "header") }
            }
        }

        // 2) Acceso a miembros con '.' o '->' (incluyendo prefijo parcial como vec.pu / vec.push_)
        var memberStart = safeCursor
        while (memberStart > lineStart && (text[memberStart - 1] == '_' || text[memberStart - 1].isLetterOrDigit())) {
            memberStart--
        }
        val memberPrefix = text.substring(memberStart, safeCursor)

        val isArrowMember = memberStart >= lineStart + 2 &&
            text[memberStart - 2] == '-' && text[memberStart - 1] == '>'
        val isDotMember = memberStart >= lineStart + 1 &&
            text[memberStart - 1] == '.'

        if (isArrowMember || isDotMember) {
            if (memberPrefix.isEmpty()) return memberMethods
            return memberMethods.filter { item ->
                item.label.startsWith(memberPrefix, ignoreCase = true) ||
                    item.label.contains(memberPrefix, ignoreCase = true)
            }
        }

        // 3) Prefijo normal / std::
        var start = safeCursor
        while (start > 0 && (text[start - 1] == '_' || text[start - 1].isLetterOrDigit() || text[start - 1] == ':')) {
            start--
        }
        val prefix = text.substring(start, safeCursor)
        if (prefix.length < 2) return emptyList()

        val hasUsingStd = text.contains("using namespace std;")
        val out = ArrayList<CompletionItem>()

        if (prefix.startsWith("std::")) {
            val sub = prefix.removePrefix("std::")
            stdSymbols
                .filter { it.startsWith(sub, ignoreCase = true) }
                .forEach { sym -> out.add(CompletionItem("std::$sym", "std::$sym", "std")) }
            return out
        }

        if (hasUsingStd) {
            stdSymbols
                .filter { it.startsWith(prefix, ignoreCase = true) }
                .forEach { sym -> out.add(CompletionItem(sym, sym, "std")) }
        } else {
            stdSymbols
                .filter { "std::$it".startsWith(prefix, ignoreCase = true) || it.startsWith(prefix, ignoreCase = true) }
                .forEach { sym -> out.add(CompletionItem("std::$sym", "std::$sym", "std")) }
        }

        keywords
            .filter { it.startsWith(prefix, ignoreCase = true) }
            .forEach { kw -> out.add(CompletionItem(kw, kw, "keyword")) }

        return out.distinctBy { it.label }
    }
}
