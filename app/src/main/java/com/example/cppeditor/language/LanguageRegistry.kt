package com.example.cppeditor.language

import java.util.Locale

object LanguageRegistry {
    private val byId = LinkedHashMap<String, LanguageSupport>()
    private val byExtension = HashMap<String, LanguageSupport>()
    private var fallback: LanguageSupport = PlainTextLanguage

    @Synchronized
    fun register(support: LanguageSupport, isFallback: Boolean = false) {
        byId[support.id] = support
        if (isFallback) fallback = support
        support.extensions.forEach { ext ->
            val clean = ext.lowercase(Locale.ROOT).removePrefix(".")
            if (clean.isNotEmpty()) {
                byExtension[clean] = support
            }
        }
    }

    @Synchronized
    fun unregister(id: String) {
        val removed = byId.remove(id) ?: return
        if (removed == fallback) return
        removed.extensions.forEach { ext ->
            val clean = ext.lowercase(Locale.ROOT).removePrefix(".")
            if (byExtension[clean]?.id == id) {
                byExtension.remove(clean)
            }
        }
    }

    @Synchronized
    fun forFileName(fileName: String): LanguageSupport {
        val dot = fileName.lastIndexOf('.')
        if (dot != -1 && dot < fileName.length - 1) {
            val ext = fileName.substring(dot + 1).lowercase(Locale.ROOT)
            byExtension[ext]?.let { return it }
        }
        return fallback
    }

    @Synchronized
    fun byId(id: String): LanguageSupport? = byId[id]

    @Synchronized
    fun all(): List<LanguageSupport> = byId.values.toList()
}
