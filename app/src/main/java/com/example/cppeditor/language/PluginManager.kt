package com.example.cppeditor.language

import android.content.Context
import android.content.SharedPreferences

enum class PluginState {
    NOT_INSTALLED,
    ENABLED
}

data class LanguagePluginEntry(
    val id: String,
    val displayName: String,
    val description: String,
    val support: LanguageSupport
)

object PluginManager {
    private const val PREFS_NAME = "bracecode_plugins"
    private const val KEY_ENABLED_IDS = "enabled_language_ids"

    private val catalog = LinkedHashMap<String, LanguagePluginEntry>()
    private lateinit var prefs: SharedPreferences

    fun init(context: Context, availablePlugins: List<LanguagePluginEntry>) {
        prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        catalog.clear()
        availablePlugins.forEach { catalog[it.id] = it }

        // Sincroniza solo lo que el usuario tenga activado (por defecto: ninguno)
        val enabledIds = getEnabledIds()
        enabledIds.forEach { id ->
            catalog[id]?.let { LanguageRegistry.register(it.support) }
        }
    }

    fun catalog(): List<LanguagePluginEntry> = catalog.values.toList()

    fun stateOf(id: String): PluginState {
        return if (getEnabledIds().contains(id)) PluginState.ENABLED else PluginState.NOT_INSTALLED
    }

    fun isEnabled(id: String): Boolean = getEnabledIds().contains(id)

    fun setEnabled(id: String, enabled: Boolean) {
        val entry = catalog[id] ?: return
        val current = getEnabledIds().toMutableSet()
        if (enabled) {
            current.add(id)
            LanguageRegistry.register(entry.support)
        } else {
            current.remove(id)
            LanguageRegistry.unregister(id)
        }
        prefs.edit().putStringSet(KEY_ENABLED_IDS, current).apply()
    }

    private fun getEnabledIds(): Set<String> {
        if (!::prefs.isInitialized) return emptySet()
        return prefs.getStringSet(KEY_ENABLED_IDS, emptySet()) ?: emptySet()
    }
}
