package com.example.cppeditor

import java.io.File
import java.util.concurrent.Executors

object WorkspaceSymbolIndex {

    private val executor = Executors.newSingleThreadExecutor()
    private val symbolRegex = Regex(
        """\b(?:class|struct|enum\s+class|enum)\s+([A-Za-z_][A-Za-z0-9_]*)|\b[A-Za-z_][A-Za-z0-9_:*<>&\s]+\s+([A-Za-z_][A-Za-z0-9_]*)\s*\("""
    )

    @Volatile
    private var cachedSymbols: List<String> = emptyList()

    fun symbols(): List<String> = cachedSymbols

    fun rebuildAsync(
        workspaceDir: File,
        currentFile: File? = null,
        onDone: ((Int) -> Unit)? = null
    ) {
        executor.execute {
            if (!workspaceDir.exists()) {
                cachedSymbols = emptyList()
                onDone?.invoke(0)
                return@execute
            }

            val found = LinkedHashSet<String>()
            val extensions = setOf("h", "hpp", "hxx", "cpp", "cc", "cxx")
            val ignoredCalls = setOf("if", "for", "while", "switch", "return", "sizeof")

            workspaceDir.walkTopDown()
                .maxDepth(4)
                .filter { it.isFile && it.extension.lowercase() in extensions }
                .filter { currentFile == null || it.absolutePath != currentFile.absolutePath }
                .take(120)
                .forEach { file ->
                    val text = runCatching { file.readText() }.getOrDefault("")
                    symbolRegex.findAll(text).forEach { match ->
                        val typeName = match.groupValues[1]
                        val funcName = match.groupValues[2]
                        if (typeName.length >= 2) {
                            found.add(typeName)
                        }
                        if (funcName.length >= 2 && funcName !in ignoredCalls) {
                            found.add(funcName)
                        }
                    }
                }

            val list = found.toList()
            cachedSymbols = list
            onDone?.invoke(list.size)
        }
    }
}
