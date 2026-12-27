package com.example.cppeditor.languages.python

import com.example.cppeditor.language.AutocompleteProvider
import com.example.cppeditor.language.CompletionItem
import java.util.Locale

class PythonAutocompleteProvider : AutocompleteProvider {

    private data class ClassInfo(
        val name: String,
        val fields: Set<String>,
        val methods: Set<String>
    )

    private val stdModules = listOf(
        "os", "sys", "math", "random", "json", "re", "time", "datetime",
        "pathlib", "collections", "itertools", "functools", "typing", "dataclasses",
        "subprocess", "argparse", "io", "csv", "sqlite3", "unittest"
    )

    private val builtins = listOf(
        "print", "len", "range", "int", "float", "str", "bool", "list", "dict",
        "set", "tuple", "enumerate", "zip", "map", "filter", "sorted", "sum",
        "min", "max", "abs", "any", "all", "isinstance", "type", "open", "super",
        "Exception", "ValueError", "TypeError", "KeyError", "IndexError"
    )

    private val keywords = listOf(
        "False", "None", "True", "and", "as", "assert", "async", "await",
        "break", "class", "continue", "def", "del", "elif", "else", "except",
        "finally", "for", "from", "global", "if", "import", "in", "is",
        "lambda", "nonlocal", "not", "or", "pass", "raise", "return", "try",
        "while", "with", "yield"
    )

    private val commonMethods = listOf(
        CompletionItem("append()", "append()", "method"),
        CompletionItem("extend()", "extend()", "method"),
        CompletionItem("pop()", "pop()", "method"),
        CompletionItem("items()", "items()", "method"),
        CompletionItem("keys()", "keys()", "method"),
        CompletionItem("values()", "values()", "method"),
        CompletionItem("get()", "get()", "method"),
        CompletionItem("strip()", "strip()", "method"),
        CompletionItem("split()", "split()", "method"),
        CompletionItem("join()", "join()", "method"),
        CompletionItem("replace()", "replace()", "method"),
        CompletionItem("startswith()", "startswith()", "method"),
        CompletionItem("endswith()", "endswith()", "method")
    )

    override fun suggestions(text: String, cursor: Int): List<CompletionItem> {
        val safeCursor = cursor.coerceIn(0, text.length)
        val lineStart = text.lastIndexOf('\n', safeCursor - 1) + 1
        val linePrefix = text.substring(lineStart, safeCursor)

        // 1) Imports: `import ...` o `from ... import ...`
        val trimmedPrefix = linePrefix.trimStart()
        if (trimmedPrefix.startsWith("import ")) {
            val query = trimmedPrefix.removePrefix("import ").substringAfterLast(',').trim()
            return stdModules
                .filter { query.isEmpty() || it.startsWith(query, ignoreCase = true) }
                .map { CompletionItem(it, it, "module") }
        }
        if (trimmedPrefix.startsWith("from ") && !trimmedPrefix.contains(" import ")) {
            val query = trimmedPrefix.removePrefix("from ").trim()
            return stdModules
                .filter { query.isEmpty() || it.startsWith(query, ignoreCase = true) }
                .map { CompletionItem(it, it, "module") }
        }

        // 2) Acceso a miembros con `.` (incluyendo prefijo parcial `obj.me`)
        var memberStart = safeCursor
        while (memberStart > lineStart && (text[memberStart - 1] == '_' || text[memberStart - 1].isLetterOrDigit())) {
            memberStart--
        }
        val memberPrefix = text.substring(memberStart, safeCursor)

        if (memberStart > lineStart && text[memberStart - 1] == '.') {
            val receiver = extractReceiver(text, memberStart - 1)
            val classes = parseClasses(text)
            val items = ArrayList<CompletionItem>()

            if (receiver == "self") {
                val enclosingClass = findEnclosingClass(text, safeCursor)
                val info = enclosingClass?.let { classes[it] }
                if (info != null) {
                    info.fields.forEach { items.add(CompletionItem(it, it, "attr")) }
                    info.methods.forEach { items.add(CompletionItem("$it()", "$it()", "method")) }
                }
            } else if (receiver != null) {
                val typeName = resolveReceiverType(text, receiver, classes)
                val info = typeName?.let { classes[it] }
                if (info != null) {
                    info.fields.forEach { items.add(CompletionItem(it, it, "attr")) }
                    info.methods.forEach { items.add(CompletionItem("$it()", "$it()", "method")) }
                } else {
                    items.addAll(commonMethods)
                }
            } else {
                items.addAll(commonMethods)
            }

            if (items.isEmpty()) items.addAll(commonMethods)

            return items
                .distinctBy { it.label }
                .filter {
                    memberPrefix.isEmpty() ||
                        it.label.startsWith(memberPrefix, ignoreCase = true) ||
                        it.label.contains(memberPrefix, ignoreCase = true)
                }
        }

        // 3) Identificadores, clases, funciones, builtins y keywords
        var start = safeCursor
        while (start > 0 && (text[start - 1] == '_' || text[start - 1].isLetterOrDigit())) {
            start--
        }
        val prefix = text.substring(start, safeCursor)
        if (prefix.length < 2) return emptyList()

        val out = ArrayList<CompletionItem>()
        val classes = parseClasses(text)
        classes.keys.forEach { out.add(CompletionItem(it, it, "class")) }

        Regex("""(?m)^\s*def\s+([A-Za-z_][A-Za-z0-9_]*)\s*\(""").findAll(text).forEach { m ->
            val name = m.groupValues[1]
            out.add(CompletionItem("$name()", "$name()", "def"))
        }

        builtins.forEach { out.add(CompletionItem(it, it, "builtin")) }
        keywords.forEach { out.add(CompletionItem(it, it, "keyword")) }

        return out
            .distinctBy { it.label }
            .filter {
                it.label.startsWith(prefix, ignoreCase = true) ||
                    it.label.contains(prefix, ignoreCase = true)
            }
            .sortedBy { it.label.lowercase(Locale.ROOT) }
    }

    private fun extractReceiver(text: String, dotIndex: Int): String? {
        var i = dotIndex
        while (i > 0 && text[i - 1].isWhitespace()) i--
        val end = i
        while (i > 0 && (text[i - 1] == '_' || text[i - 1].isLetterOrDigit())) i--
        if (i == end) return null
        return text.substring(i, end)
    }

    private fun findEnclosingClass(text: String, cursor: Int): String? {
        val before = text.substring(0, cursor.coerceIn(0, text.length))
        val lines = before.split('\n')
        var activeClass: String? = null
        var activeIndent = -1

        for (raw in lines) {
            val trimmed = raw.trimStart()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            val indent = raw.length - trimmed.length
            val clsMatch = Regex("""^class\s+([A-Za-z_][A-Za-z0-9_]*)\b""").find(trimmed)
            if (clsMatch != null) {
                activeClass = clsMatch.groupValues[1]
                activeIndent = indent
            } else if (activeClass != null && indent <= activeIndent && !trimmed.startsWith("@")) {
                activeClass = null
                activeIndent = -1
            }
        }
        return activeClass
    }

    private fun parseClasses(text: String): Map<String, ClassInfo> {
        val result = HashMap<String, ClassInfo>()
        val lines = text.split('\n')
        var currentClass: String? = null
        var classIndent = -1
        val fields = HashSet<String>()
        val methods = HashSet<String>()

        fun flush() {
            val name = currentClass ?: return
            result[name] = ClassInfo(name, fields.toHashSet(), methods.toHashSet())
            currentClass = null
            classIndent = -1
            fields.clear()
            methods.clear()
        }

        for (raw in lines) {
            val code = raw.substringBefore('#')
            val trimmed = code.trim()
            if (trimmed.isEmpty()) continue
            val indent = code.length - code.trimStart().length

            val clsMatch = Regex("""^class\s+([A-Za-z_][A-Za-z0-9_]*)\b""").find(trimmed)
            if (clsMatch != null) {
                flush()
                currentClass = clsMatch.groupValues[1]
                classIndent = indent
                continue
            }

            if (currentClass != null) {
                if (indent <= classIndent && !trimmed.startsWith("@")) {
                    flush()
                    continue
                }
                val defMatch = Regex("""^def\s+([A-Za-z_][A-Za-z0-9_]*)\s*\(""").find(trimmed)
                if (defMatch != null) {
                    val mName = defMatch.groupValues[1]
                    if (mName != "__init__") methods.add(mName)
                }
                Regex("""\bself\.([A-Za-z_][A-Za-z0-9_]*)\s*=""").findAll(trimmed).forEach { fm ->
                    fields.add(fm.groupValues[1])
                }
            }
        }
        flush()
        return result
    }

    private fun resolveReceiverType(
        text: String,
        receiver: String,
        classes: Map<String, ClassInfo>
    ): String? {
        val escaped = Regex.escape(receiver)
        val regex = Regex("""\b$escaped\s*(?::\s*([A-Za-z_][A-Za-z0-9_]*))?\s*=\s*([A-Za-z_][A-Za-z0-9_]*)\s*\(""")
        val match = regex.findAll(text).lastOrNull() ?: return null
        val annType = match.groupValues[1]
        val ctorType = match.groupValues[2]
        return when {
            annType in classes -> annType
            ctorType in classes -> ctorType
            else -> null
        }
    }
}
