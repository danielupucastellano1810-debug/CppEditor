package com.example.cppeditor

import android.content.ContentResolver
import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.provider.DocumentsContract
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.cppeditor.language.LanguageRegistry
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class TreeExplorerController(
    private val context: Context,
    private val recyclerView: RecyclerView,
    private val onFolderSelected: (uri: Uri, docId: String) -> Unit,
    private val onFileClicked: (uri: Uri, displayName: String, docId: String) -> Unit,
    private val onEntryLongClick: (entry: Entry, isRoot: Boolean, parentDocId: String?) -> Unit
) {

    data class Entry(
        val docId: String,
        val uri: Uri,
        val name: String,
        val isDirectory: Boolean
    )

    data class FlatRow(
        val entry: Entry,
        val depth: Int,
        val isRoot: Boolean,
        val isExpanded: Boolean,
        val isLoading: Boolean
    )

    private val contentResolver: ContentResolver = context.contentResolver
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val generation = AtomicInteger(0)

    private var treeUri: Uri? = null
    private var rootDocId: String? = null
    private var activeDocUriKey: String? = null

    private val expandedIds = LinkedHashSet<String>()
    private val loadingIds = HashSet<String>()
    private val childrenCache = ConcurrentHashMap<String, List<Entry>>()
    private val rootEntryCache = ConcurrentHashMap<String, Entry>()
    private val parentMap = ConcurrentHashMap<String, String>()

    private val rows = ArrayList<FlatRow>()
    private val adapter = FlatAdapter()

    init {
        recyclerView.layoutManager = LinearLayoutManager(context)
        recyclerView.setHasFixedSize(false)
        recyclerView.itemAnimator = null
        recyclerView.adapter = adapter
    }

    fun rootDocumentId(): String? = rootDocId

    fun setRootTree(uri: Uri?, activeUri: Uri? = null) {
        generation.incrementAndGet()
        treeUri = uri
        activeDocUriKey = activeUri?.toString()
        expandedIds.clear()
        loadingIds.clear()
        childrenCache.clear()
        rootEntryCache.clear()
        parentMap.clear()

        if (uri == null) {
            rootDocId = null
            rows.clear()
            adapter.notifyDataSetChanged()
            return
        }

        val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
        rootDocId = docId
        if (docId != null) {
            expandedIds.add(docId)
            rebuildRows()
            ensureRootLoaded(uri, docId)
            ensureChildrenLoaded(uri, docId, force = false)
        }
    }

    fun setActiveFileUri(uri: Uri?) {
        activeDocUriKey = uri?.toString()
        adapter.notifyDataSetChanged()
    }

    fun invalidate(docId: String? = null, reloadIfExpanded: Boolean = true) {
        val uri = treeUri ?: return
        if (docId == null) {
            childrenCache.clear()
            rootEntryCache.clear()
            parentMap.clear()
            val rootId = rootDocId ?: return
            rebuildRows()
            ensureRootLoaded(uri, rootId)
            expandedIds.toList().forEach { id ->
                ensureChildrenLoaded(uri, id, force = true)
            }
            return
        }

        childrenCache.remove(docId)
        if (reloadIfExpanded && expandedIds.contains(docId)) {
            ensureChildrenLoaded(uri, docId, force = true)
        } else {
            rebuildRows()
        }
    }

    fun expandAndInvalidate(parentDocId: String) {
        expandedIds.add(parentDocId)
        invalidate(parentDocId, reloadIfExpanded = true)
    }

    fun evictAfterDelete(docId: String, parentDocId: String?) {
        expandedIds.remove(docId)
        loadingIds.remove(docId)
        childrenCache.remove(docId)
        parentMap.remove(docId)
        val targetParent = parentDocId ?: rootDocId ?: return
        invalidate(targetParent, reloadIfExpanded = true)
    }

    fun release() {
        generation.incrementAndGet()
        ioExecutor.shutdownNow()
    }

    private fun resolveFileIconRes(fileName: String): Int {
        val lower = fileName.lowercase(Locale.ROOT)
        val candidate = when {
            lower.endsWith(".py") || lower.endsWith(".pyw") -> "ic_lang_python"
            lower.endsWith(".c") -> "ic_lang_c"
            lower.endsWith(".cpp") || lower.endsWith(".cc") || lower.endsWith(".cxx") ||
                lower.endsWith(".hpp") || lower.endsWith(".hxx") || lower.endsWith(".hh") -> "ic_lang_cpp"
            else -> null
        }
        if (candidate != null) {
            val resId = context.resources.getIdentifier(candidate, "drawable", context.packageName)
            if (resId != 0) return resId
        }
        val langIcon = LanguageRegistry.forFileName(fileName).iconRes
        return if (langIcon != 0) langIcon else R.drawable.ic_cpp
    }

    private fun ensureRootLoaded(uri: Uri, docId: String) {
        val gen = generation.get()
        ioExecutor.execute {
            if (gen != generation.get()) return@execute
            val docUri = DocumentsContract.buildDocumentUriUsingTree(uri, docId)
            val entry = querySingleEntry(docUri, docId) ?: return@execute
            rootEntryCache[docId] = entry
            recyclerView.post {
                if (gen == generation.get() && treeUri == uri) {
                    rebuildRows()
                }
            }
        }
    }

    private fun ensureChildrenLoaded(uri: Uri, docId: String, force: Boolean) {
        if (!force && childrenCache.containsKey(docId)) {
            rebuildRows()
            return
        }
        if (loadingIds.contains(docId)) return

        loadingIds.add(docId)
        rebuildRows()

        val gen = generation.get()
        ioExecutor.execute {
            if (gen != generation.get()) return@execute
            val loaded = runCatching { queryChildren(uri, docId) }.getOrDefault(emptyList())
            recyclerView.post {
                loadingIds.remove(docId)
                if (gen != generation.get() || treeUri != uri) return@post
                loaded.forEach { child -> parentMap[child.docId] = docId }
                childrenCache[docId] = loaded
                rebuildRows()
            }
        }
    }

    private fun querySingleEntry(docUri: Uri, fallbackId: String): Entry? {
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        contentResolver.query(docUri, projection, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val id = cursor.getString(0) ?: fallbackId
                val name = cursor.getString(1) ?: fallbackId
                val mime = cursor.getString(2).orEmpty()
                return Entry(
                    docId = id,
                    uri = docUri,
                    name = name,
                    isDirectory = mime == DocumentsContract.Document.MIME_TYPE_DIR
                )
            }
        }
        return null
    }

    private fun queryChildren(treeUri: Uri, parentDocId: String): List<Entry> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        val result = ArrayList<Entry>()

        contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)

            while (cursor.moveToNext()) {
                val docId = cursor.getString(idIdx) ?: continue
                val name = cursor.getString(nameIdx) ?: continue
                val mime = cursor.getString(mimeIdx).orEmpty()
                val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                result.add(Entry(docId, docUri, name, isDir))
            }
        }

        result.sortWith(
            compareBy<Entry>({ !it.isDirectory }, { it.name.lowercase(Locale.getDefault()) })
        )
        return result
    }

    private fun rebuildRows() {
        val rootId = rootDocId ?: return
        val uri = treeUri ?: return
        val rootEntry = rootEntryCache[rootId] ?: Entry(
            docId = rootId,
            uri = DocumentsContract.buildDocumentUriUsingTree(uri, rootId),
            name = uri.lastPathSegment?.substringAfterLast(':') ?: "workspace",
            isDirectory = true
        )

        val nextRows = ArrayList<FlatRow>(256)
        appendNode(nextRows, rootEntry, depth = 0, isRoot = true)
        rows.clear()
        rows.addAll(nextRows)
        adapter.notifyDataSetChanged()
    }

    private fun appendNode(out: MutableList<FlatRow>, entry: Entry, depth: Int, isRoot: Boolean) {
        val isExpanded = entry.isDirectory && expandedIds.contains(entry.docId)
        val isLoading = entry.isDirectory && loadingIds.contains(entry.docId)
        out.add(FlatRow(entry, depth, isRoot, isExpanded, isLoading))

        if (entry.isDirectory && isExpanded) {
            val children = childrenCache[entry.docId].orEmpty()
            for (child in children) {
                appendNode(out, child, depth = depth + 1, isRoot = false)
            }
        }
    }

    private inner class FlatAdapter : RecyclerView.Adapter<RowHolder>() {
        override fun getItemCount(): Int = rows.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RowHolder {
            val density = context.resources.displayMetrics.density
            val rowHeightPx = (34 * density).toInt()

            val rowFrame = FrameLayout(context).apply {
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    rowHeightPx
                )
            }

            val guidesContainer = FrameLayout(context).apply {
                id = View.generateViewId()
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }

            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }

            val chevron = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                layoutParams = LinearLayout.LayoutParams(
                    (14 * density).toInt(),
                    (14 * density).toInt()
                )
            }

            val icon = ImageView(context).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                layoutParams = LinearLayout.LayoutParams(
                    (17 * density).toInt(),
                    (17 * density).toInt()
                ).apply {
                    marginStart = (3 * density).toInt()
                }
            }

            val label = TextView(context).apply {
                textSize = 12.5f
                maxLines = 1
                setSingleLine(true)
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = (8 * density).toInt()
                }
            }

            row.addView(chevron)
            row.addView(icon)
            row.addView(label)

            rowFrame.addView(guidesContainer)
            rowFrame.addView(row)

            return RowHolder(rowFrame, guidesContainer, row, chevron, icon, label)
        }

        override fun onBindViewHolder(holder: RowHolder, position: Int) {
            val item = rows[position]
            val entry = item.entry
            val density = context.resources.displayMetrics.density
            val key = entry.uri.toString()
            val isSelected = !entry.isDirectory && key == activeDocUriKey

            holder.itemView.setBackgroundResource(
                if (isSelected) R.drawable.bg_explorer_item_selected else 0
            )

            val baseStartDp = 8
            val stepDp = 14
            val chevronSizeDp = 14
            val guideColor = ContextCompat.getColor(context, R.color.tree_guide)
            val guideWidthPx = (1 * density).toInt().coerceAtLeast(1)

            holder.guidesContainer.removeAllViews()
            for (i in 0 until item.depth) {
                val guideX = ((baseStartDp + i * stepDp + chevronSizeDp / 2) * density).toInt()
                val guideLine = View(context).apply {
                    setBackgroundColor(guideColor)
                    layoutParams = FrameLayout.LayoutParams(
                        guideWidthPx,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    ).apply {
                        marginStart = guideX
                    }
                }
                holder.guidesContainer.addView(guideLine)
            }

            holder.row.setPadding(
                ((baseStartDp + item.depth * stepDp) * density).toInt(),
                0,
                (10 * density).toInt(),
                0
            )

            if (entry.isDirectory) {
                holder.chevron.visibility = View.VISIBLE
                holder.chevron.setImageResource(
                    if (item.isExpanded) R.drawable.ic_chevron_down else R.drawable.ic_chevron_right
                )
                holder.icon.setImageResource(
                    if (item.isExpanded) R.drawable.ic_folder_open else R.drawable.ic_folder
                )
            } else {
                holder.chevron.visibility = View.INVISIBLE
                holder.icon.setImageResource(resolveFileIconRes(entry.name))
            }

            holder.label.text = when {
                item.isRoot -> entry.name.uppercase(Locale.getDefault())
                item.isLoading -> "${entry.name}…"
                else -> entry.name
            }
            holder.label.setTypeface(
                holder.label.typeface,
                if (item.isRoot || isSelected) Typeface.BOLD else Typeface.NORMAL
            )
            holder.label.setTextColor(
                ContextCompat.getColor(
                    context,
                    if (isSelected || item.isRoot) R.color.text_primary else R.color.text_secondary
                )
            )

            holder.itemView.setOnClickListener {
                val uri = treeUri ?: return@setOnClickListener
                if (entry.isDirectory) {
                    onFolderSelected(entry.uri, entry.docId)
                    if (expandedIds.contains(entry.docId)) {
                        expandedIds.remove(entry.docId)
                        rebuildRows()
                    } else {
                        expandedIds.add(entry.docId)
                        ensureChildrenLoaded(uri, entry.docId, force = false)
                    }
                } else {
                    activeDocUriKey = key
                    notifyDataSetChanged()
                    onFileClicked(entry.uri, entry.name, entry.docId)
                }
            }

            holder.itemView.setOnLongClickListener {
                val parentId = if (item.isRoot) null else parentMap[entry.docId] ?: rootDocId
                onEntryLongClick(entry, item.isRoot, parentId)
                true
            }
        }
    }

    private class RowHolder(
        itemView: View,
        val guidesContainer: FrameLayout,
        val row: LinearLayout,
        val chevron: ImageView,
        val icon: ImageView,
        val label: TextView
    ) : RecyclerView.ViewHolder(itemView)
}
