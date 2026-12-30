package com.example.cppeditor

import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.example.cppeditor.language.LanguageRegistry
import com.example.cppeditor.language.LanguageSupport
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class TabSessionManager(
    private val activity: MainActivity,
    private val editorView: EditorView,
    private val tabContainer: LinearLayout,
    private val tvActiveFile: TextView,
    private val ivActiveFileIcon: ImageView,
    private val tvModifiedIndicator: ImageView,
    private val resolveLanguageIcon: (String, LanguageSupport) -> Int,
    private val onActiveTabChanged: (OpenTab, rootDirProvider: () -> File?, treeUriProvider: () -> Uri?) -> Unit,
    private val onClearSearch: () -> Unit,
    private val onRefreshDiagnostics: () -> Unit,
    private val onUpdateStatusBar: () -> Unit,
    private val onConfirmCloseModified: (title: String, onConfirm: () -> Unit) -> Unit,
    private val getCurrentRootDir: () -> File?,
    private val getCurrentTreeUri: () -> Uri?,
    private val onFileSavedToLocalRoot: (File) -> Unit,
    private val onTabRenamed: (Uri?) -> Unit
) {
    data class OpenTab(
        val key: String,
        val title: String,
        val uri: Uri?,
        var localFile: File?,
        var content: String,
        var modified: Boolean = false,
        var cursorPos: Int = 0,
        var language: LanguageSupport = LanguageRegistry.forFileName(title)
    )

    val tabs = ArrayList<OpenTab>()
    var activeIndex = -1
        private set
    var suppressSync = false

    val activeTab: OpenTab?
        get() = tabs.getOrNull(activeIndex)

    fun syncActiveTabState() {
        if (activeIndex in tabs.indices) {
            val tab = tabs[activeIndex]
            tab.content = editorView.text?.toString() ?: tab.content
            tab.cursorPos = editorView.selectionStart.coerceAtLeast(0)
        }
    }

    fun serializeToJson(): String {
        val arr = JSONArray()
        for (tab in tabs) {
            arr.put(
                JSONObject().apply {
                    put("key", tab.key)
                    put("title", tab.title)
                    put("uri", tab.uri?.toString() ?: "")
                    put("localFile", tab.localFile?.absolutePath ?: "")
                    put("content", tab.content)
                    put("modified", tab.modified)
                    put("cursorPos", tab.cursorPos)
                }
            )
        }
        return arr.toString()
    }

    fun restoreFromInstanceState(
        savedInstanceState: Bundle?,
        tabsJsonKey: String,
        activeIndexKey: String
    ): Boolean {
        val rawJson = savedInstanceState?.getString(tabsJsonKey) ?: return false
        val arr = runCatching { JSONArray(rawJson) }.getOrNull() ?: return false
        if (arr.length() == 0) return false

        tabs.clear()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val title = obj.optString("title", "untitled.txt")
            tabs.add(
                OpenTab(
                    key = obj.optString("key", "virtual:$title"),
                    title = title,
                    uri = obj.optString("uri", "").takeIf { it.isNotBlank() }?.let(Uri::parse),
                    localFile = obj.optString("localFile", "").takeIf { it.isNotBlank() }?.let(::File),
                    content = obj.optString("content", ""),
                    modified = obj.optBoolean("modified", false),
                    cursorPos = obj.optInt("cursorPos", 0),
                    language = LanguageRegistry.forFileName(title)
                )
            )
        }
        if (tabs.isEmpty()) return false

        val targetIndex = savedInstanceState.getInt(activeIndexKey, 0).coerceIn(0, tabs.lastIndex)
        activeIndex = -1
        switchTo(targetIndex)
        return true
    }

    fun refreshLanguagesFromRegistry() {
        var activeChanged = false
        for (i in tabs.indices) {
            val tab = tabs[i]
            val resolved = LanguageRegistry.forFileName(tab.title)
            if (tab.language.id != resolved.id) {
                tab.language = resolved
                if (i == activeIndex) activeChanged = true
            }
        }

        val currentActive = activeTab
        if (currentActive != null) {
            if (activeChanged) {
                editorView.setLanguageSupport(currentActive.language)
            }
            ivActiveFileIcon.setImageResource(resolveLanguageIcon(currentActive.title, currentActive.language))
        }

        refreshTabsUi()
        onRefreshDiagnostics()
        onUpdateStatusBar()
    }

    fun openVirtualTab(title: String, content: String) {
        val existingIdx = tabs.indexOfFirst { it.title == title && it.uri == null && it.localFile == null }
        if (existingIdx != -1) {
            switchTo(existingIdx)
            return
        }
        tabs.add(OpenTab("virtual:$title", title, null, null, content))
        switchTo(tabs.lastIndex)
    }

    fun openLocalFileTab(file: File) {
        val existingIdx = tabs.indexOfFirst { it.localFile?.absolutePath == file.absolutePath }
        if (existingIdx != -1) {
            switchTo(existingIdx)
            return
        }
        val content = runCatching { file.readText() }.getOrDefault("")
        tabs.add(OpenTab("file:${file.absolutePath}", file.name, null, file, content))
        switchTo(tabs.lastIndex)
    }

    fun openTreeFileByUri(uri: Uri, displayName: String) {
        val key = "tree:$uri"
        val existingIdx = tabs.indexOfFirst { it.key == key }
        if (existingIdx != -1) {
            switchTo(existingIdx)
            return
        }
        val content = runCatching {
            activity.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
        }.getOrDefault("")
        tabs.add(OpenTab(key, displayName, uri, null, content))
        switchTo(tabs.lastIndex)
    }

    fun switchTo(index: Int) {
        if (index !in tabs.indices) return
        syncActiveTabState()
        activeIndex = index
        val tab = tabs[index]
        tab.language = LanguageRegistry.forFileName(tab.title)

        onClearSearch()

        suppressSync = true
        try {
            editorView.setLanguageSupport(tab.language)
            editorView.setTextSilently(tab.content)
            editorView.resetUndoHistory()
            editorView.setSelection(tab.cursorPos.coerceIn(0, tab.content.length))
        } finally {
            suppressSync = false
        }

        tvActiveFile.text = tab.title
        ivActiveFileIcon.setImageResource(resolveLanguageIcon(tab.title, tab.language))
        tvModifiedIndicator.visibility = if (tab.modified) View.VISIBLE else View.INVISIBLE

        refreshTabsUi()
        onActiveTabChanged(tab, getCurrentRootDir, getCurrentTreeUri)
        onRefreshDiagnostics()
        onUpdateStatusBar()
    }

    fun requestClose(index: Int) {
        val tab = tabs.getOrNull(index) ?: return
        if (tab.modified) {
            onConfirmCloseModified(tab.title) { performClose(index) }
        } else {
            performClose(index)
        }
    }

    private fun performClose(index: Int) {
        if (index !in tabs.indices) return
        tabs.removeAt(index)
        if (tabs.isEmpty()) {
            activeIndex = -1
            openVirtualTab("untitled.txt", "")
            return
        }
        val nextIndex = index.coerceIn(0, tabs.lastIndex)
        activeIndex = -1
        switchTo(nextIndex)
    }

    fun closeMatchingUriPrefix(uriStr: String) {
        val indices = tabs.mapIndexedNotNull { idx, tab ->
            val tUri = tab.uri?.toString() ?: return@mapIndexedNotNull null
            if (tUri == uriStr || tUri.startsWith("$uriStr/")) idx else null
        }.sortedDescending()
        if (indices.isEmpty()) return

        for (idx in indices) tabs.removeAt(idx)
        if (tabs.isEmpty()) {
            activeIndex = -1
            openVirtualTab("untitled.txt", "")
            return
        }
        val nextIndex = activeIndex.coerceIn(0, tabs.lastIndex)
        activeIndex = -1
        switchTo(nextIndex)
    }

    fun updateRenamedTreeTab(oldUri: Uri, renamedUri: Uri, newName: String) {
        val oldKey = "tree:$oldUri"
        val tabIdx = tabs.indexOfFirst { it.key == oldKey }
        if (tabIdx == -1) return
        val newLang = LanguageRegistry.forFileName(newName)
        tabs[tabIdx] = tabs[tabIdx].copy(
            key = "tree:$renamedUri",
            title = newName,
            uri = renamedUri,
            language = newLang
        )
        if (tabIdx == activeIndex) {
            tvActiveFile.text = newName
            editorView.setLanguageSupport(newLang)
            ivActiveFileIcon.setImageResource(resolveLanguageIcon(newName, newLang))
        }
        refreshTabsUi()
        onTabRenamed(tabs.getOrNull(activeIndex)?.uri)
    }

    fun markActiveModified() {
        if (suppressSync || activeIndex !in tabs.indices) return
        val tab = tabs[activeIndex]
        tab.content = editorView.text?.toString() ?: ""
        tab.modified = true
        tvModifiedIndicator.visibility = View.VISIBLE
        refreshTabsUi()
    }

    fun saveActiveTab() {
        val tab = activeTab ?: return
        val content = editorView.text?.toString() ?: ""
        tab.content = content

        val tabUri = tab.uri
        if (tabUri != null) {
            runCatching {
                activity.contentResolver.openOutputStream(tabUri, "wt")?.bufferedWriter()?.use {
                    it.write(content)
                } ?: error("No se pudo abrir flujo de escritura")
                tab.modified = false
                tvModifiedIndicator.visibility = View.INVISIBLE
                refreshTabsUi()
                Toast.makeText(activity, "Guardado: ${tab.title}", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(activity, "Error al guardar en carpeta", Toast.LENGTH_SHORT).show()
            }
            return
        }

        val target = tab.localFile ?: run {
            val dir = (getCurrentRootDir() ?: File(activity.filesDir, "workspace")).apply { mkdirs() }
            File(dir, tab.title)
        }

        runCatching {
            target.parentFile?.mkdirs()
            target.writeText(content)
            tab.localFile = target
            tab.modified = false
            tvModifiedIndicator.visibility = View.INVISIBLE
            refreshTabsUi()
            if (getCurrentRootDir() != null) onFileSavedToLocalRoot(target)
            Toast.makeText(activity, "Guardado: ${target.name}", Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(activity, "Error al guardar", Toast.LENGTH_SHORT).show()
        }
    }

    fun refreshTabsUi() {
        tabContainer.removeAllViews()
        val density = activity.resources.displayMetrics.density

        tabs.forEachIndexed { index, tab ->
            val isActive = index == activeIndex

            val wrapper = FrameLayout(activity).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    if (isActive) (37 * density).toInt() else (34 * density).toInt()
                ).apply {
                    rightMargin = (4 * density).toInt()
                    if (!isActive) bottomMargin = (1 * density).toInt()
                }
            }

            val item = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(
                    (12 * density).toInt(),
                    if (isActive) (9 * density).toInt() else (8 * density).toInt(),
                    (10 * density).toInt(),
                    (7 * density).toInt()
                )
                setBackgroundResource(if (isActive) R.drawable.bg_tab_active_top else R.drawable.bg_tab_inactive)
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                setOnClickListener { switchTo(index) }
            }

            val icon = ImageView(activity).apply {
                setImageResource(resolveLanguageIcon(tab.title, tab.language))
                layoutParams = LinearLayout.LayoutParams((16 * density).toInt(), (16 * density).toInt())
            }

            val title = TextView(activity).apply {
                text = if (tab.modified) "${tab.title} •" else tab.title
                textSize = 12f
                setTextColor(
                    ContextCompat.getColor(
                        activity,
                        if (isActive) R.color.text_primary else R.color.text_muted
                    )
                )
                setPadding((6 * density).toInt(), 0, (8 * density).toInt(), 0)
            }

            val closeBtn = TextView(activity).apply {
                text = "×"
                textSize = 14f
                setTextColor(ContextCompat.getColor(activity, R.color.text_secondary))
                setPadding((4 * density).toInt(), 0, (2 * density).toInt(), 0)
                setOnClickListener { requestClose(index) }
            }

            item.addView(icon)
            item.addView(title)
            item.addView(closeBtn)
            wrapper.addView(item)

            if (isActive) {
                val indicator = View(activity).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        setColor(0xFF2E9BFF.toInt())
                        cornerRadius = 2 * density
                    }
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        (2 * density).toInt().coerceAtLeast(2)
                    ).apply {
                        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                        topMargin = (1 * density).toInt()
                        leftMargin = (6 * density).toInt()
                        rightMargin = (6 * density).toInt()
                    }
                }
                wrapper.addView(indicator)
            }

            tabContainer.addView(wrapper)
        }
    }
}
