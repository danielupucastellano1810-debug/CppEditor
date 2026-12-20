package com.example.cppeditor

/**
 * Resaltador de sintaxis C++ ligero sin dependencias externas.
 * Recorre el texto en una sola pasada para generar rangos de color.
 */
object CppSyntaxHighlighter {

    data class SyntaxSpan(val start: Int, val end: Int, val color: Int)

    // Paleta calibrada para fondo #111419
    private const val COLOR_COMMENT = 0xFF6A9955.toInt()
    private const val COLOR_KEYWORD_CONTROL = 0xFFC586C0.toInt()
    private const val COLOR_KEYWORD_TYPE = 0xFF569CD6.toInt()
    private const val COLOR_DIRECTIVE = 0xFFC586C0.toInt()
    private const val COLOR_HEADER = 0xFFCE9178.toInt()
    private const val COLOR_STRING = 0xFFCE9178.toInt()
    private const val COLOR_NUMBER = 0xFFB5CEA8.toInt()
    private const val COLOR_TYPE_IDENT = 0xFF4EC9B0.toInt()
    private const val COLOR_FUNCTION = 0xFFDCDCAA.toInt()
    private const val COLOR_OPERATOR = 0xFF8FA3B8.toInt()
    private const val COLOR_MACRO = 0xFF9CDCFE.toInt()

    private val controlKeywords = setOf(
        "alignas", "alignof", "asm", "break", "case", "catch", "class",
        "concept", "consteval", "constexpr", "constinit", "continue",
        "co_await", "co_return", "co_yield", "default", "delete", "do",
        "else", "enum", "explicit", "export", "extern", "for", "friend",
        "goto", "if", "inline", "mutable", "namespace", "new", "noexcept",
        "operator", "private", "protected", "public", "requires", "return",
        "sizeof", "static_assert", "struct", "switch", "template", "this",
        "thread_local", "throw", "try", "typedef", "typeid", "typename",
        "union", "using", "virtual", "while"
    )

    private val typeKeywords = setOf(
        "auto", "bool", "char", "char8_t", "char16_t", "char32_t", "const",
        "const_cast", "decltype", "double", "dynamic_cast", "false", "float",
        "int", "long", "nullptr", "register", "reinterpret_cast", "short",
        "signed", "static", "static_cast", "true", "unsigned", "void",
        "volatile", "wchar_t"
    )

    private val knownTypes = setOf(
        "std", "string", "wstring", "string_view", "vector", "array", "map",
        "unordered_map", "set", "unordered_set", "pair", "tuple", "optional",
        "variant", "span", "size_t", "ptrdiff_t", "int8_t", "int16_t",
        "int32_t", "int64_t", "uint8_t", "uint16_t", "uint32_t", "uint64_t",
        "shared_ptr", "unique_ptr", "weak_ptr", "cout", "cin", "cerr",
        "clog", "endl", "ostream", "istream", "fstream", "ifstream", "ofstream"
    )

    fun computeSpans(text: String): List<SyntaxSpan> {
        val spans = ArrayList<SyntaxSpan>(64)
        val n = text.length
        var i = 0

        while (i < n) {
            val c = text[i]

            // Comentario de línea //
            if (c == '/' && i + 1 < n && text[i + 1] == '/') {
                val start = i
                i += 2
                while (i < n && text[i] != '\n') i++
                spans.add(SyntaxSpan(start, i, COLOR_COMMENT))
                continue
            }

            // Comentario de bloque /* ... */
            if (c == '/' && i + 1 < n && text[i + 1] == '*') {
                val start = i
                i += 2
                while (i + 1 < n && !(text[i] == '*' && text[i + 1] == '/')) i++
                i = if (i + 1 < n) i + 2 else n
                spans.add(SyntaxSpan(start, i, COLOR_COMMENT))
                continue
            }

            // Directiva de preprocesador (#include, #define, ...)
            if (c == '#' && isLineDirectiveStart(text, i)) {
                val hashPos = i
                i++
                while (i < n && (text[i] == ' ' || text[i] == '\t')) i++
                val kwStart = i
                while (i < n && (text[i].isLetterOrDigit() || text[i] == '_')) i++
                val directive = if (i > kwStart) text.substring(kwStart, i) else ""
                if (i > kwStart) {
                    spans.add(SyntaxSpan(hashPos, i, COLOR_DIRECTIVE))
                }

                // Resaltar <cabecera> en #include
                if (directive == "include") {
                    while (i < n && (text[i] == ' ' || text[i] == '\t')) i++
                    if (i < n && text[i] == '<') {
                        val hStart = i
                        i++
                        while (i < n && text[i] != '>' && text[i] != '\n') i++
                        if (i < n && text[i] == '>') i++
                        spans.add(SyntaxSpan(hStart, i, COLOR_HEADER))
                    }
                } else if (directive == "define") {
                    while (i < n && (text[i] == ' ' || text[i] == '\t')) i++
                    val mStart = i
                    while (i < n && (text[i].isLetterOrDigit() || text[i] == '_')) i++
                    if (i > mStart) {
                        spans.add(SyntaxSpan(mStart, i, COLOR_MACRO))
                    }
                }
                continue
            }

            // Literal de cadena "..."
            if (c == '"') {
                val start = i
                i++
                while (i < n) {
                    if (text[i] == '\\' && i + 1 < n) {
                        i += 2
                        continue
                    }
                    if (text[i] == '"' || text[i] == '\n') {
                        if (text[i] == '"') i++
                        break
                    }
                    i++
                }
                spans.add(SyntaxSpan(start, i, COLOR_STRING))
                continue
            }

            // Literal de carácter '...'
            if (c == '\'') {
                val start = i
                i++
                while (i < n) {
                    if (text[i] == '\\' && i + 1 < n) {
                        i += 2
                        continue
                    }
                    if (text[i] == '\'' || text[i] == '\n') {
                        if (text[i] == '\'') i++
                        break
                    }
                    i++
                }
                spans.add(SyntaxSpan(start, i, COLOR_STRING))
                continue
            }

            // Números (incluye hex/bin/flotantes básicos)
            if (c.isDigit()) {
                val start = i
                i++
                while (i < n && (text[i].isLetterOrDigit() || text[i] == '.' || text[i] == '_')) {
                    i++
                }
                spans.add(SyntaxSpan(start, i, COLOR_NUMBER))
                continue
            }

            // Identificadores / palabras clave / funciones
            if (c.isLetter() || c == '_') {
                val start = i
                i++
                while (i < n && (text[i].isLetterOrDigit() || text[i] == '_')) {
                    i++
                }
                val word = text.substring(start, i)

                var nextIdx = i
                while (nextIdx < n && (text[nextIdx] == ' ' || text[nextIdx] == '\t')) {
                    nextIdx++
                }
                val isCall = nextIdx < n && text[nextIdx] == '('

                val color = when {
                    controlKeywords.contains(word) -> COLOR_KEYWORD_CONTROL
                    typeKeywords.contains(word) -> COLOR_KEYWORD_TYPE
                    knownTypes.contains(word) -> COLOR_TYPE_IDENT
                    isCall -> COLOR_FUNCTION
                    word.all { it.isUpperCase() || it == '_' || it.isDigit() } && word.length >= 2 -> COLOR_MACRO
                    else -> 0
                }
                if (color != 0) {
                    spans.add(SyntaxSpan(start, i, color))
                }
                continue
            }

            // Operadores clave (::, <<, >>, ->, ++, --)
            if (c == ':' && i + 1 < n && text[i + 1] == ':') {
                spans.add(SyntaxSpan(i, i + 2, COLOR_OPERATOR))
                i += 2
                continue
            }
            if ((c == '<' && i + 1 < n && text[i + 1] == '<') ||
                (c == '>' && i + 1 < n && text[i + 1] == '>') ||
                (c == '-' && i + 1 < n && text[i + 1] == '>') ||
                (c == '+' && i + 1 < n && text[i + 1] == '+') ||
                (c == '-' && i + 1 < n && text[i + 1] == '-')
            ) {
                spans.add(SyntaxSpan(i, i + 2, COLOR_OPERATOR))
                i += 2
                continue
            }

            i++
        }
        return spans
    }

    private fun isLineDirectiveStart(text: String, pos: Int): Boolean {
        var j = pos - 1
        while (j >= 0 && text[j] != '\n') {
            if (text[j] != ' ' && text[j] != '\t' && text[j] != '\r') {
                return false
            }
            j--
        }
        return true
    }
}
