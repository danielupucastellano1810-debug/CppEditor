package com.example.cppeditor.languages.c

import com.example.cppeditor.language.AutocompleteProvider
import com.example.cppeditor.language.CompletionItem
import java.util.Locale

class CAutocompleteProvider : AutocompleteProvider {

    private val headers = listOf(
        "stdio.h", "stdlib.h", "string.h", "math.h", "stdbool.h", "stddef.h",
        "stdint.h", "ctype.h", "errno.h", "time.h", "assert.h", "limits.h",
        "float.h", "stdarg.h", "unistd.h", "fcntl.h"
    )

    private val stdFunctions = listOf(
        CompletionItem("printf()", "printf()", "stdio.h"),
        CompletionItem("scanf()", "scanf()", "stdio.h"),
        CompletionItem("snprintf()", "snprintf()", "stdio.h"),
        CompletionItem("fgets()", "fgets()", "stdio.h"),
        CompletionItem("fopen()", "fopen()", "stdio.h"),
        CompletionItem("fclose()", "fclose()", "stdio.h"),
        CompletionItem("malloc()", "malloc()", "stdlib.h"),
        CompletionItem("calloc()", "calloc()", "stdlib.h"),
        CompletionItem("realloc()", "realloc()", "stdlib.h"),
        CompletionItem("free()", "free()", "stdlib.h"),
        CompletionItem("atoi()", "atoi()", "stdlib.h"),
        CompletionItem("exit()", "exit()", "stdlib.h"),
        CompletionItem("strlen()", "strlen()", "string.h"),
        CompletionItem("strcpy()", "strcpy()", "string.h"),
        CompletionItem("strncpy()", "strncpy()", "string.h"),
        CompletionItem("strcmp()", "strcmp()", "string.h"),
        CompletionItem("memcpy()", "memcpy()", "string.h"),
        CompletionItem("memset()", "memset()", "string.h")
    )

    private val keywords = listOf(
        "auto", "break", "case", "char", "const", "continue", "default", "do",
        "double", "else", "enum", "extern", "float", "for", "goto", "if",
        "inline", "int", "long", "register", "restrict", "return", "short",
        "signed", "sizeof", "static", "struct", "switch", "typedef", "union",
        "unsigned", "void", "volatile", "while", "_Bool", "_Static_assert"
    )

    override fun suggestions(text: String, cursor: Int): List<CompletionItem> {
        val safeCursor = cursor.coerceIn(0, text.length)
        val lineStart = text.lastIndexOf('\n', safeCursor - 1) + 1
        val linePrefix = text.substring(lineStart, safeCursor)

        // 1) Cabeceras en #include <...>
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

        // 2) Acceso a campos con '.' o '->' (incluyendo prefijo parcial)
        var memberStart = safeCursor
        while (memberStart > lineStart && (text[memberStart - 1] == '_' || text[memberStart - 1].isLetterOrDigit())) {
            memberStart--
        }
        val memberPrefix = text.substring(memberStart, safeCursor)

        val isArrow = memberStart >= lineStart + 2 &&
            text[memberStart - 2] == '-' && text[memberStart - 1] == '>'
        val isDot = memberStart >= lineStart + 1 &&
            text[memberStart - 1] == '.'

        if (isArrow || isDot) {
            val opLen = if (isArrow) 2 else 1
            val receiver = extractReceiverName(text, memberStart - opLen)
            val structFields = receiver?.let { resolveStructFields(text, it) }.orEmpty()

            if (structFields.isNotEmpty()) {
                return structFields.filter {
                    memberPrefix.isEmpty() ||
                        it.label.startsWith(memberPrefix, ignoreCase = true) ||
                        it.label.contains(memberPrefix, ignoreCase = true)
                }
            }
            return emptyList()
        }

        // 3) Prefijo normal: funciones del archivo, stdlib de C y keywords
        var start = safeCursor
        while (start > 0 && (text[start - 1] == '_' || text[start - 1].isLetterOrDigit())) {
            start--
        }
        val prefix = text.substring(start, safeCursor)
        if (prefix.length < 2) return emptyList()

        val out = ArrayList<CompletionItem>()

        Regex("""(?m)^\s*(?:[\w*\s]+?)\s+([A-Za-z_][A-Za-z0-9_]*)\s*\([^;]*\)\s*\{""")
            .findAll(text)
            .forEach { m ->
                val name = m.groupValues[1]
                if (name != "if" && name != "for" && name != "while" && name != "switch") {
                    out.add(CompletionItem("$name()", "$name()", "func"))
                }
            }

        out.addAll(stdFunctions)
        keywords.forEach { out.add(CompletionItem(it, it, "keyword")) }

        return out
            .distinctBy { it.label }
            .filter {
                it.label.startsWith(prefix, ignoreCase = true) ||
                    it.label.contains(prefix, ignoreCase = true)
            }
            .sortedWith(
                compareBy<CompletionItem>(
                    { !it.label.startsWith(prefix, ignoreCase = false) },
                    { !it.label.startsWith(prefix, ignoreCase = true) },
                    { it.label.lowercase(Locale.ROOT) }
                )
            )
    }

    private fun extractReceiverName(text: String, beforeOpIndex: Int): String? {
        var i = beforeOpIndex.coerceAtMost(text.length)
        while (i > 0 && text[i - 1].isWhitespace()) i--
        val end = i
        while (i > 0 && (text[i - 1] == '_' || text[i - 1].isLetterOrDigit())) i--
        if (i == end) return null
        return text.substring(i, end)
    }

    private fun resolveStructFields(text: String, receiverName: String): List<CompletionItem> {
        val structs = parseStructs(text)
        if (structs.isEmpty()) return emptyList()

        val escapedVar = Regex.escape(receiverName)
        val declRegex = Regex("""(?:struct\s+)?([A-Za-z_][A-Za-z0-9_]*)\s*\*?\s+$escapedVar\b""")
        val structName = declRegex.findAll(text)
            .map { it.groupValues[1] }
            .firstOrNull { it in structs }
            ?: return emptyList()

        return structs[structName].orEmpty()
    }

    private fun parseStructs(text: String): Map<String, List<CompletionItem>> {
        val map = HashMap<String, List<CompletionItem>>()
        val regex = Regex("""(?:typedef\s+)?struct\s+([A-Za-z_][A-Za-z0-9_]*)\s*\{([\s\S]*?)\}\s*([A-Za-z_][A-Za-z0-9_]*)?\s*;""")

        for (match in regex.findAll(text)) {
            val tagName = match.groupValues[1]
            val body = match.groupValues[2]
            val aliasName = match.groupValues[3].takeIf { it.isNotBlank() }

            val fields = ArrayList<CompletionItem>()
            for (rawLine in body.split('\n')) {
                val clean = rawLine.substringBefore("//").removeSuffix(";").trim()
                if (clean.isEmpty()) continue
                val fieldMatch = Regex("""([A-Za-z_][A-Za-z0-9_]*)\s*(?:\[[^\]]*\])?$""").find(clean)
                val name = fieldMatch?.groupValues?.get(1)
                if (!name.isNullOrBlank()) {
                    fields.add(CompletionItem(name, name, "field"))
                }
            }

            val distinctFields = fields.distinctBy { it.label }
            map[tagName] = distinctFields
            if (aliasName != null) map[aliasName] = distinctFields
        }
        return map
    }
}
