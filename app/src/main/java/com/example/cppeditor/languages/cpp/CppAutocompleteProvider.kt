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

    private val genericMemberMethods = listOf(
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

        // 2) Acceso a miembros con '.' o '->'
        var memberStart = safeCursor
        while (memberStart > lineStart && (text[memberStart - 1] == '_' || text[memberStart - 1].isLetterOrDigit())) {
            memberStart--
        }
        val memberPrefix = text.substring(memberStart, safeCursor)

        val opEnd = memberStart
        val isArrowMember = opEnd >= lineStart + 2 && text[opEnd - 2] == '-' && text[opEnd - 1] == '>'
        val isDotMember = opEnd >= lineStart + 1 && text[opEnd - 1] == '.'

        if (isArrowMember || isDotMember) {
            val opLen = if (isArrowMember) 2 else 1
            val receiverName = extractReceiverName(text, opEnd - opLen)
            val userMembers = if (receiverName != null) {
                resolveUserTypePublicMembers(text, receiverName)
            } else {
                emptyList()
            }

            val combined = if (userMembers.isNotEmpty()) {
                userMembers
            } else {
                genericMemberMethods
            }

            if (memberPrefix.isEmpty()) return combined
            return combined.filter { item ->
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

    private fun extractReceiverName(text: String, beforeOpIndex: Int): String? {
        var i = beforeOpIndex.coerceAtMost(text.length)
        while (i > 0 && text[i - 1].isWhitespace()) i--
        val end = i
        while (i > 0 && (text[i - 1] == '_' || text[i - 1].isLetterOrDigit())) i--
        if (i == end) return null
        return text.substring(i, end)
    }

    private fun resolveUserTypePublicMembers(text: String, receiverName: String): List<CompletionItem> {
        val types = parseUserTypes(text)
        if (types.isEmpty()) return emptyList()

        // Buscar declaración de variable/puntero del receptor (ej: Persona p;, Persona* ptr;, auto / std::vector)
        val escapedVar = Regex.escape(receiverName)
        val varDeclRegex = Regex(
            """\b([A-Za-z_][A-Za-z0-9_]*)\s*(?:[*&]\s*|\s+)$escapedVar\b"""
        )
        val typeName = varDeclRegex.findAll(text)
            .map { it.groupValues[1] }
            .firstOrNull { it in types }
            ?: return emptyList()

        return types[typeName].orEmpty()
    }

    private fun parseUserTypes(text: String): Map<String, List<CompletionItem>> {
        val result = HashMap<String, List<CompletionItem>>()
        val headerRegex = Regex("""\b(class|struct)\s+([A-Za-z_][A-Za-z0-9_]*)\b[^{;]*\{""")

        for (match in headerRegex.findAll(text)) {
            val kind = match.groupValues[1]
            val typeName = match.groupValues[2]
            val bodyStart = match.range.last + 1
            val bodyEnd = findMatchingBrace(text, bodyStart - 1) ?: continue
            val body = text.substring(bodyStart, bodyEnd)

            val members = extractPublicMembers(body, isClass = kind == "class")
            result[typeName] = members
        }
        return result
    }

    private fun findMatchingBrace(text: String, openBraceIndex: Int): Int? {
        var depth = 0
        var i = openBraceIndex
        while (i < text.length) {
            when (text[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
            i++
        }
        return null
    }

    private fun extractPublicMembers(body: String, isClass: Boolean): List<CompletionItem> {
        val members = ArrayList<CompletionItem>()
        var isPublic = !isClass // struct -> public por defecto; class -> private por defecto
        var braceDepth = 0

        for (rawLine in body.split('\n')) {
            val line = rawLine.substringBefore("//").trim()
            if (line.isEmpty()) continue

            if (braceDepth == 0) {
                when {
                    line.startsWith("public:") -> {
                        isPublic = true
                        continue
                    }
                    line.startsWith("private:") -> {
                        isPublic = false
                        continue
                    }
                    line.startsWith("protected:") -> {
                        isPublic = false
                        continue
                    }
                }
            }

            if (isPublic && braceDepth == 0) {
                // Método o función miembro: ej. void saludar() { o int sumar(int a, int b);
                val methodMatch = Regex("""([A-Za-z_][A-Za-z0-9_]*)\s*\(([^)]*)\)\s*(?:const\s*)?(?:\{|;)""")
                    .find(line)
                if (methodMatch != null) {
                    val name = methodMatch.groupValues[1]
                    val params = methodMatch.groupValues[2].trim()
                    if (name != "public" && name != "private" && name != "protected") {
                        val insert = if (params.isEmpty()) "$name()" else "$name()"
                        val detail = if (params.isEmpty()) "method()" else "method($params)"
                        members.add(CompletionItem(name, insert, detail))
                    }
                } else if (!line.endsWith("{") && !line.startsWith("friend ")) {
                    // Variable miembro: ej. int edad; o std::string nombre;
                    val cleaned = line.removeSuffix(";").trim()
                    val fieldMatch = Regex("""([A-Za-z_][A-Za-z0-9_]*)\s*(?:\[[^\]]*\])?\s*(?:=.*)?$""")
                        .find(cleaned)
                    val fieldName = fieldMatch?.groupValues?.get(1)
                    if (fieldName != null && fieldName !in setOf("public", "private", "protected")) {
                        members.add(CompletionItem(fieldName, fieldName, "field"))
                    }
                }
            }

            for (ch in line) {
                if (ch == '{') braceDepth++
                else if (ch == '}') braceDepth = (braceDepth - 1).coerceAtLeast(0)
            }
        }

        return members.distinctBy { it.label }
    }
}
