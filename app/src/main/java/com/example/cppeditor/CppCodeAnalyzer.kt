package com.example.cppeditor

data class SymbolMatch(
    val line: Int,
    val column: Int,
    val start: Int,
    val end: Int
)

data class NavItem(
    val kind: String,
    val label: String,
    val line: Int
)

/**
 * Análisis textual/semántico ligero de C++ sin dependencias externas.
 */
object CppCodeAnalyzer {

    data class RenameResult(val text: String, val replacements: Int)

    private val cppKeywords = setOf(
        "alignas", "alignof", "and", "and_eq", "asm", "auto", "bitand", "bitor",
        "bool", "break", "case", "catch", "char", "char8_t", "char16_t", "char32_t",
        "class", "compl", "concept", "const", "consteval", "constexpr", "constinit",
        "const_cast", "continue", "co_await", "co_return", "co_yield", "decltype",
        "default", "delete", "do", "double", "dynamic_cast", "else", "enum",
        "explicit", "export", "extern", "false", "float", "for", "friend", "goto",
        "if", "inline", "int", "long", "mutable", "namespace", "new", "noexcept",
        "not", "not_eq", "nullptr", "operator", "or", "or_eq", "private", "protected",
        "public", "register", "reinterpret_cast", "requires", "return", "short",
        "signed", "sizeof", "static", "static_assert", "static_cast", "struct",
        "switch", "template", "this", "thread_local", "throw", "true", "try",
        "typedef", "typeid", "typename", "union", "unsigned", "using", "virtual",
        "void", "volatile", "wchar_t", "while", "xor", "xor_eq"
    )

    fun isKeyword(name: String): Boolean = name in cppKeywords

    private fun isIdentStart(c: Char): Boolean = c.isLetter() || c == '_'
    private fun isIdentPart(c: Char): Boolean = c.isLetterOrDigit() || c == '_'

    fun isValidIdentifier(name: String): Boolean =
        name.isNotEmpty() && isIdentStart(name[0]) && name.all { isIdentPart(it) }

    fun getIdentifierAtCursor(content: String, cursor: Int): String? {
        if (content.isEmpty()) return null
        val pos = cursor.coerceIn(0, content.length)
        var start = pos
        while (start > 0 && isIdentPart(content[start - 1])) start--
        var end = pos
        while (end < content.length && isIdentPart(content[end])) end++
        if (start >= end) return null
        val candidate = content.substring(start, end)
        if (!isValidIdentifier(candidate) || candidate in cppKeywords) return null
        return candidate
    }

    fun getSelectedOrIdentifierAtCursor(
        content: String,
        selectionStart: Int,
        selectionEnd: Int
    ): String? {
        val s = selectionStart.coerceIn(0, content.length)
        val e = selectionEnd.coerceIn(0, content.length)
        if (e > s) {
            val sel = content.substring(s, e).trim()
            if (isValidIdentifier(sel) && sel !in cppKeywords) return sel
        }
        return getIdentifierAtCursor(content, s)
    }

    fun findSymbolOccurrences(content: String, name: String): List<SymbolMatch> {
        if (name.isEmpty() || !isValidIdentifier(name) || name in cppKeywords) return emptyList()
        val matches = ArrayList<SymbolMatch>()
        val n = content.length
        var i = 0
        var currentLine = 1
        var lineStart = 0

        while (i < n) {
            val ch = content[i]

            if (ch == '/' && i + 1 < n && content[i + 1] == '/') {
                val endLine = content.indexOf('\n', i).let { if (it == -1) n else it }
                i = endLine
                continue
            }

            if (ch == '/' && i + 1 < n && content[i + 1] == '*') {
                val endBlock = content.indexOf("*/", i + 2).let { if (it == -1) n else it + 2 }
                for (k in i until endBlock) {
                    if (content[k] == '\n') {
                        currentLine++
                        lineStart = k + 1
                    }
                }
                i = endBlock
                continue
            }

            if (ch == '"' || ch == '\'') {
                val quote = ch
                i++
                while (i < n) {
                    val c = content[i]
                    if (c == '\n') {
                        currentLine++
                        lineStart = i + 1
                        i++
                        break
                    }
                    if (c == '\\' && i + 1 < n) {
                        i += 2
                        continue
                    }
                    i++
                    if (c == quote) break
                }
                continue
            }

            if (ch == '\n') {
                i++
                currentLine++
                lineStart = i
                continue
            }

            if (isIdentStart(ch)) {
                var end = i + 1
                while (end < n && isIdentPart(content[end])) end++
                val token = content.substring(i, end)
                if (token == name && token !in cppKeywords) {
                    matches.add(SymbolMatch(currentLine, i - lineStart, i, end))
                }
                i = end
                continue
            }

            i++
        }
        return matches
    }

    fun countSymbolOccurrences(content: String, name: String): Int =
        findSymbolOccurrences(content, name).size

    fun listFunctionsAndIncludes(content: String): List<NavItem> {
        val lines = content.split('\n')
        val items = ArrayList<NavItem>()
        val includeRegex = Regex("""^\s*#\s*include\s*([<"][^>"]+[>"])""")
        val functionRegex = Regex("""(\w+)\s*\([^)]*\)\s*(?:const\s*)?(?:override\s*)?(?:noexcept\s*)?\{""")
        val controlFlow = setOf("if", "for", "while", "switch", "catch", "do", "return", "sizeof")

        for ((index, line) in lines.withIndex()) {
            val lineNum = index + 1
            val trimmed = line.trimStart()
            if (trimmed.startsWith("//") || trimmed.startsWith("*")) continue

            val includeMatch = includeRegex.find(line)
            if (includeMatch != null) {
                items.add(NavItem("include", includeMatch.groupValues[1], lineNum))
                continue
            }

            val funcMatch = functionRegex.find(line)
            if (funcMatch != null) {
                val name = funcMatch.groupValues[1]
                if (name !in controlFlow && name !in cppKeywords) {
                    items.add(NavItem("función", name, lineNum))
                }
            }
        }
        return items
    }

    fun renameSymbol(content: String, oldName: String, newName: String): RenameResult {
        val oldTrim = oldName.trim()
        val newTrim = newName.trim()
        if (!isValidIdentifier(oldTrim) || !isValidIdentifier(newTrim)) {
            return RenameResult(content, -1)
        }
        if (oldTrim in cppKeywords || newTrim in cppKeywords) {
            return RenameResult(content, -1)
        }
        if (oldTrim == newTrim) {
            return RenameResult(content, 0)
        }

        val n = content.length
        val out = StringBuilder(n)
        var i = 0
        var replacements = 0

        while (i < n) {
            val ch = content[i]

            if (ch == '/' && i + 1 < n && content[i + 1] == '/') {
                val endLine = content.indexOf('\n', i).let { if (it == -1) n else it }
                out.append(content, i, endLine)
                i = endLine
                continue
            }

            if (ch == '/' && i + 1 < n && content[i + 1] == '*') {
                val endBlock = content.indexOf("*/", i + 2).let { if (it == -1) n else it + 2 }
                out.append(content, i, endBlock)
                i = endBlock
                continue
            }

            if (ch == '"' || ch == '\'') {
                val quote = ch
                out.append(quote)
                i++
                while (i < n) {
                    val c = content[i]
                    out.append(c)
                    if (c == '\\' && i + 1 < n) {
                        out.append(content[i + 1])
                        i += 2
                        continue
                    }
                    i++
                    if (c == quote) break
                }
                continue
            }

            if (isIdentStart(ch)) {
                var end = i + 1
                while (end < n && isIdentPart(content[end])) end++
                val token = content.substring(i, end)
                if (token == oldTrim && token !in cppKeywords) {
                    out.append(newTrim)
                    replacements++
                } else {
                    out.append(token)
                }
                i = end
                continue
            }

            out.append(ch)
            i++
        }

        return if (replacements > 0) {
            RenameResult(out.toString(), replacements)
        } else {
            RenameResult(content, 0)
        }
    }
}
