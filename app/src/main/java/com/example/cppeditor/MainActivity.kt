package com.example.cppeditor

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.GravityCompat
import androidx.documentfile.provider.DocumentFile
import androidx.drawerlayout.widget.DrawerLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.cppeditor.QuickBarAdapter.QuickAction
import java.io.File
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private data class OpenTab(
        val key: String,
        val title: String,
        val uri: Uri?,
        var localFile: File?,
        var content: String,
        var modified: Boolean = false,
        var cursorPos: Int = 0
    )

    private lateinit var drawerLayout: DrawerLayout
    private lateinit var editorView: EditorView
    private lateinit var tvActiveFile: TextView
    private lateinit var ivActiveFileIcon: ImageView
    private lateinit var tvModifiedIndicator: ImageView
    private lateinit var tvStatusBar: TextView
    private lateinit var tvTermuxStatus: TextView
    private lateinit var viewTermuxDot: View
    private lateinit var tvConsoleTabTitle: TextView
    private lateinit var tvConsoleOutput: TextView
    private lateinit var consoleScroll: ScrollView
    private lateinit var tvFontSize: TextView
    private lateinit var tabContainer: LinearLayout
    private lateinit var emptyFolderState: LinearLayout
    private lateinit var explorerScroll: ScrollView
    private lateinit var explorerContainer: LinearLayout
    private lateinit var btnExplorerSettings: ImageButton
    private lateinit var btnCloseFolder: Button
    private lateinit var btnNewFile: ImageButton
    private lateinit var btnNewFolder: ImageButton
    private lateinit var quickBar: RecyclerView
    private lateinit var btnCompile: ImageButton
    private lateinit var btnNewTabFile: ImageButton

    private val openTabs = ArrayList<OpenTab>()
    private var activeTabIndex = -1
    private var currentTreeUri: Uri? = null
    private var currentRootDir: File? = null
    private var activeFilePath: String? = null
    private var activeTreeUriKey: String? = null
    private var selectedTreeFolderUri: Uri? = null
    private val expandedDirs = HashSet<String>()
    private val expandedTreeUris = HashSet<String>()

    private var currentLine = 1
    private var currentCol = 1
    private var lastDiagnosticsErrors = 0
    private var lastDiagnosticsWarnings = 0
    private var lastConsoleCommand: String? = null
    private var isCompiling = false
    private var suppressTabSync = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private var termuxPollRunnable: Runnable? = null
    private var statusClearRunnable: Runnable? = null
    private var isDestroyedActivity = false

    private val openFolderLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                try {
                    val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    contentResolver.takePersistableUriPermission(uri, flags)
                } catch (_: SecurityException) {
                }
                currentTreeUri = uri
                selectedTreeFolderUri = uri
                currentRootDir = null
                activeFilePath = null
                saveTreeUriPref(uri)
                saveRootDirPref(null)

                expandedTreeUris.clear()
                expandedTreeUris.add(uri.toString())
                refreshExplorer()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        drawerLayout = findViewById(R.id.drawerLayout)
        editorView = findViewById(R.id.editorView)
        tvActiveFile = findViewById(R.id.tvActiveFile)
        ivActiveFileIcon = findViewById(R.id.ivActiveFileIcon)
        tvModifiedIndicator = findViewById(R.id.tvModifiedIndicator)
        tvStatusBar = findViewById(R.id.tvStatusBar)
        tvTermuxStatus = findViewById(R.id.tvTermuxStatus)
        viewTermuxDot = findViewById(R.id.viewTermuxDot)
        tvConsoleTabTitle = findViewById(R.id.tvConsoleTabTitle)
        tvConsoleOutput = findViewById(R.id.tvConsoleOutput)
        consoleScroll = findViewById(R.id.consoleScroll)
        tvFontSize = findViewById(R.id.tvFontSize)
        tabContainer = findViewById(R.id.tabContainer)
        emptyFolderState = findViewById(R.id.emptyFolderState)
        explorerScroll = findViewById(R.id.explorerScroll)
        explorerContainer = findViewById(R.id.explorerContainer)
        btnExplorerSettings = findViewById(R.id.btnExplorerSettings)
        btnCloseFolder = findViewById(R.id.btnCloseFolder)
        btnNewFile = findViewById(R.id.btnNewFile)
        btnNewFolder = findViewById(R.id.btnNewFolder)
        quickBar = findViewById(R.id.quickBar)
        btnCompile = findViewById(R.id.btnCompile)
        btnNewTabFile = findViewById(R.id.btnNewTabFile)

        tvFontSize.text = String.format(Locale.US, "%.1fsp", editorView.getFontSizeSp())

        setupQuickBar()
        setupEditorCallbacks()
        setupButtons()
        setupBackHandler()

        currentTreeUri = getSavedTreeUriPref()
        val savedRoot = getSavedRootDirPref()
        if (currentTreeUri != null) {
            selectedTreeFolderUri = currentTreeUri
            expandedTreeUris.add(currentTreeUri.toString())
        } else if (savedRoot != null && savedRoot.exists() && savedRoot.isDirectory) {
            currentRootDir = savedRoot
            expandedDirs.add(savedRoot.absolutePath)
        }
        refreshExplorer()

        val initialCode = "#include <iostream>\n\nint main() {\n    std::cout << \"Hello Brace Code\" << std::endl;\n    return 0;\n}\n"
        openVirtualTab("main.cpp", initialCode)

        refreshTermuxStatus()
        startTermuxPolling()
        updateStatusBar()
    }

    private fun saveTreeUriPref(uri: Uri?) {
        getSharedPreferences("cpp_editor_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("tree_uri", uri?.toString())
            .apply()
    }

    private fun getSavedTreeUriPref(): Uri? {
        val raw = getSharedPreferences("cpp_editor_prefs", Context.MODE_PRIVATE)
            .getString("tree_uri", null)
        return raw?.let { Uri.parse(it) }
    }

    private fun saveRootDirPref(path: String?) {
        getSharedPreferences("cpp_editor_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("root_dir_path", path)
            .apply()
    }

    private fun getSavedRootDirPref(): File? {
        val path = getSharedPreferences("cpp_editor_prefs", Context.MODE_PRIVATE)
            .getString("root_dir_path", null)
        return path?.let { File(it) }
    }

    private fun setupQuickBar() {
        val items = listOf(
            QuickAction("TAB", "Tab"),
            QuickAction("LEFT", "←"),
            QuickAction("UNDO", "↶"),
            QuickAction("REDO", "↷"),
            QuickAction("DUP", "⧉"),
            QuickAction("UP", "↑"),
            QuickAction("DOWN", "↓"),
            QuickAction("BRACE", "{}")
        )
        quickBar.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        quickBar.adapter = QuickBarAdapter(items) { action ->
            editorView.requestFocus()
            when (action.id) {
                "TAB" -> editorView.insertIndentTab()
                "LEFT" -> editorView.moveCursorBy(-1)
                "UNDO" -> editorView.undo()
                "REDO" -> editorView.redo()
                "DUP" -> editorView.duplicateCurrentLine()
                "UP" -> editorView.moveCurrentLine(-1)
                "DOWN" -> editorView.moveCurrentLine(1)
                "BRACE" -> editorView.insertSnippet("brace")
            }
        }
    }

    private fun setupEditorCallbacks() {
        editorView.onCursorChanged = { line, col ->
            currentLine = line
            currentCol = col
            updateStatusBar()
        }

        editorView.onDocumentModified = {
            if (!suppressTabSync && activeTabIndex in openTabs.indices) {
                val tab = openTabs[activeTabIndex]
                tab.content = editorView.text?.toString() ?: ""
                tab.modified = true
                tvModifiedIndicator.visibility = View.VISIBLE
                refreshTabs()
            }
            runLocalDiagnostics()
        }

        editorView.onRequestRenameSymbol = { initialName ->
            showRenameSymbolDialog(initialName)
        }

        editorView.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (!suppressTabSync && activeTabIndex in openTabs.indices) {
                    openTabs[activeTabIndex].cursorPos = editorView.selectionStart.coerceAtLeast(0)
                }
            }
        })
    }

    private fun setupButtons() {
        findViewById<ImageButton>(R.id.btnLeftDrawer).setOnClickListener {
            drawerLayout.openDrawer(GravityCompat.START)
        }

        findViewById<ImageButton>(R.id.btnRightDrawer).setOnClickListener {
            refreshTermuxStatus()
            drawerLayout.openDrawer(GravityCompat.END)
        }

        findViewById<ImageButton>(R.id.btnSearchTop).setOnClickListener {
            showSearchDialog()
        }

        findViewById<Button>(R.id.btnSave).setOnClickListener {
            saveActiveTab()
        }

        btnCompile.setOnClickListener {
            compileActiveProject()
        }

        btnNewTabFile.setOnClickListener {
            showCreateFileDialog()
        }

        findViewById<Button>(R.id.btnOpen).setOnClickListener {
            openFolderLauncher.launch(currentTreeUri)
        }

        btnNewFile.setOnClickListener {
            if (currentTreeUri == null && currentRootDir == null) {
                Toast.makeText(this, "Abre una carpeta primero", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            showCreateFileDialog()
        }

        btnNewFolder.setOnClickListener {
            if (currentTreeUri == null && currentRootDir == null) {
                Toast.makeText(this, "Abre una carpeta primero", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            showCreateFolderDialog()
        }

        btnExplorerSettings.setOnClickListener {
            // Sin acción por ahora
        }

        btnCloseFolder.setOnClickListener {
            currentTreeUri = null
            selectedTreeFolderUri = null
            activeTreeUriKey = null
            currentRootDir = null
            expandedDirs.clear()
            expandedTreeUris.clear()
            saveTreeUriPref(null)
            saveRootDirPref(null)
            refreshExplorer()
        }

        findViewById<Button>(R.id.btnInstallTermux).setOnClickListener {
            openTermuxInstallPage()
        }

        findViewById<Button>(R.id.btnClearConsole).setOnClickListener {
            tvConsoleOutput.text = ""
        }

        findViewById<Button>(R.id.btnCopyConsole).setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("ConsoleOutput", tvConsoleOutput.text))
            Toast.makeText(this, "Salida copiada", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.btnFontMinus).setOnClickListener {
            editorView.adjustFontSize(-1f)
            tvFontSize.text = String.format(Locale.US, "%.1fsp", editorView.getFontSizeSp())
        }

        findViewById<Button>(R.id.btnFontPlus).setOnClickListener {
            editorView.adjustFontSize(1f)
            tvFontSize.text = String.format(Locale.US, "%.1fsp", editorView.getFontSizeSp())
        }
    }

    private fun setupBackHandler() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    drawerLayout.isDrawerOpen(GravityCompat.END) -> drawerLayout.closeDrawer(GravityCompat.END)
                    drawerLayout.isDrawerOpen(GravityCompat.START) -> drawerLayout.closeDrawer(GravityCompat.START)
                    else -> finish()
                }
            }
        })
    }

    private fun openVirtualTab(title: String, content: String) {
        val existingIdx = openTabs.indexOfFirst { it.title == title && it.uri == null && it.localFile == null }
        if (existingIdx != -1) {
            switchToTab(existingIdx)
            return
        }
        val tab = OpenTab(
            key = "virtual:$title",
            title = title,
            uri = null,
            localFile = null,
            content = content,
            modified = false,
            cursorPos = 0
        )
        openTabs.add(tab)
        switchToTab(openTabs.lastIndex)
    }

    private fun openLocalFileTab(file: File) {
        val existingIdx = openTabs.indexOfFirst { it.localFile?.absolutePath == file.absolutePath }
        if (existingIdx != -1) {
            switchToTab(existingIdx)
            return
        }
        val content = runCatching { file.readText() }.getOrDefault("")
        val tab = OpenTab(
            key = "file:${file.absolutePath}",
            title = file.name,
            uri = null,
            localFile = file,
            content = content,
            modified = false,
            cursorPos = 0
        )
        openTabs.add(tab)
        switchToTab(openTabs.lastIndex)
    }

    private fun openTreeFileTab(doc: DocumentFile) {
        val key = "tree:${doc.uri}"
        val existingIdx = openTabs.indexOfFirst { it.key == key }
        if (existingIdx != -1) {
            activeTreeUriKey = doc.uri.toString()
            switchToTab(existingIdx)
            return
        }
        val content = runCatching {
            contentResolver.openInputStream(doc.uri)?.bufferedReader()?.use { it.readText() } ?: ""
        }.getOrDefault("")

        val tab = OpenTab(
            key = key,
            title = doc.name ?: "archivo.cpp",
            uri = doc.uri,
            localFile = null,
            content = content,
            modified = false,
            cursorPos = 0
        )
        openTabs.add(tab)
        activeTreeUriKey = doc.uri.toString()
        switchToTab(openTabs.lastIndex)
    }

    private fun switchToTab(index: Int) {
        if (index !in openTabs.indices) return
        if (activeTabIndex in openTabs.indices) {
            openTabs[activeTabIndex].content = editorView.text?.toString() ?: ""
            openTabs[activeTabIndex].cursorPos = editorView.selectionStart.coerceAtLeast(0)
        }
        activeTabIndex = index
        val tab = openTabs[index]

        suppressTabSync = true
        try {
            editorView.setTextSilently(tab.content)
            editorView.resetUndoHistory()
            editorView.setSelection(tab.cursorPos.coerceIn(0, tab.content.length))
        } finally {
            suppressTabSync = false
        }

        activeFilePath = tab.localFile?.absolutePath
        activeTreeUriKey = tab.uri?.toString()
        tvActiveFile.text = tab.title
        ivActiveFileIcon.setImageResource(R.drawable.ic_cpp)
        tvModifiedIndicator.visibility = if (tab.modified) View.VISIBLE else View.INVISIBLE

        refreshTabs()
        if (currentTreeUri != null || currentRootDir != null) {
            refreshExplorer()
        }
        runLocalDiagnostics()
        updateStatusBar()
    }

    private fun closeTab(index: Int) {
        if (index !in openTabs.indices) return
        val tab = openTabs[index]
        if (tab.modified) {
            AlertDialog.Builder(this)
                .setTitle("Cambios sin guardar")
                .setMessage("¿Cerrar ${tab.title} sin guardar?")
                .setPositiveButton("Cerrar") { _, _ -> performCloseTab(index) }
                .setNegativeButton("Cancelar", null)
                .show()
        } else {
            performCloseTab(index)
        }
    }

    private fun performCloseTab(index: Int) {
        if (index !in openTabs.indices) return
        openTabs.removeAt(index)
        if (openTabs.isEmpty()) {
            activeTabIndex = -1
            openVirtualTab("main.cpp", "")
            return
        }
        val nextIndex = index.coerceIn(0, openTabs.lastIndex)
        activeTabIndex = -1
        switchToTab(nextIndex)
    }

    private fun refreshTabs() {
        tabContainer.removeAllViews()
        val density = resources.displayMetrics.density

        openTabs.forEachIndexed { index, tab ->
            val isActive = index == activeTabIndex

            val wrapper = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    if (isActive) (37 * density).toInt() else (34 * density).toInt()
                ).apply {
                    rightMargin = (4 * density).toInt()
                    if (!isActive) {
                        bottomMargin = (1 * density).toInt()
                    }
                }
            }

            val item = LinearLayout(this).apply {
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
                setOnClickListener { switchToTab(index) }
            }

            val icon = ImageView(this).apply {
                setImageResource(R.drawable.ic_cpp)
                layoutParams = LinearLayout.LayoutParams((16 * density).toInt(), (16 * density).toInt())
            }

            val title = TextView(this).apply {
                text = if (tab.modified) "${tab.title} •" else tab.title
                textSize = 12f
                setTextColor(
                    ContextCompat.getColor(
                        this@MainActivity,
                        if (isActive) R.color.text_primary else R.color.text_muted
                    )
                )
                setPadding((6 * density).toInt(), 0, (8 * density).toInt(), 0)
            }

            val closeBtn = TextView(this).apply {
                text = "×"
                textSize = 14f
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
                setPadding((4 * density).toInt(), 0, (2 * density).toInt(), 0)
                setOnClickListener { closeTab(index) }
            }

            item.addView(icon)
            item.addView(title)
            item.addView(closeBtn)
            wrapper.addView(item)

            if (isActive) {
                val indicator = View(this).apply {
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

    private fun saveActiveTab() {
        if (activeTabIndex !in openTabs.indices) return
        val tab = openTabs[activeTabIndex]
        val content = editorView.text?.toString() ?: ""
        tab.content = content

        // 1. Si es un archivo abierto desde SAF (DocumentFile)
        val tabUri = tab.uri
        if (tabUri != null) {
            runCatching {
                contentResolver.openOutputStream(tabUri, "wt")?.bufferedWriter()?.use {
                    it.write(content)
                } ?: error("No se pudo abrir flujo de escritura")
                tab.modified = false
                tvModifiedIndicator.visibility = View.INVISIBLE
                refreshTabs()
                Toast.makeText(this, "Guardado: ${tab.title}", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(this, "Error al guardar en carpeta", Toast.LENGTH_SHORT).show()
            }
            return
        }

        // 2. Si es un archivo local (File) o virtual
        val target = tab.localFile ?: run {
            val dir = (currentRootDir ?: File(filesDir, "workspace")).apply { mkdirs() }
            File(dir, tab.title)
        }

        runCatching {
            target.parentFile?.mkdirs()
            target.writeText(content)
            tab.localFile = target
            tab.modified = false
            activeFilePath = target.absolutePath
            tvModifiedIndicator.visibility = View.INVISIBLE
            refreshTabs()
            if (currentRootDir != null) {
                refreshExplorer()
            }
            Toast.makeText(this, "Guardado: ${target.name}", Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(this, "Error al guardar", Toast.LENGTH_SHORT).show()
        }
    }

    private fun resolveActiveTreeFolder(): DocumentFile? {
        val treeUri = currentTreeUri ?: return null
        val targetUri = selectedTreeFolderUri ?: treeUri
        return DocumentFile.fromTreeUri(this, targetUri)?.takeIf { it.exists() && it.isDirectory }
            ?: DocumentFile.fromTreeUri(this, treeUri)?.takeIf { it.exists() && it.isDirectory }
    }

    private fun showCreateFileDialog() {
        val input = EditText(this).apply {
            hint = "nuevo.cpp"
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
            setHintTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_muted))
        }
        AlertDialog.Builder(this)
            .setTitle("Nuevo archivo")
            .setView(input)
            .setPositiveButton("Crear") { _, _ ->
                val rawName = input.text?.toString()?.trim().orEmpty()
                if (rawName.isEmpty()) return@setPositiveButton
                val fileName = if (rawName.contains('.')) rawName else "$rawName.cpp"

                val treeFolder = resolveActiveTreeFolder()
                if (treeFolder != null) {
                    val created = treeFolder.findFile(fileName)
                        ?: treeFolder.createFile("text/plain", fileName)
                    if (created != null) {
                        val initial = "#include <iostream>\n\n"
                        runCatching {
                            contentResolver.openOutputStream(created.uri, "wt")?.bufferedWriter()?.use {
                                it.write(initial)
                            }
                        }
                        expandedTreeUris.add(treeFolder.uri.toString())
                        openTreeFileTab(created)
                        refreshExplorer()
                    } else {
                        Toast.makeText(this, "No se pudo crear el archivo", Toast.LENGTH_SHORT).show()
                    }
                    return@setPositiveButton
                }

                val dir = (currentRootDir ?: File(filesDir, "workspace")).apply { mkdirs() }
                val file = File(dir, fileName)
                if (!file.exists()) {
                    file.writeText("#include <iostream>\n\n")
                }
                openLocalFileTab(file)
                refreshExplorer()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun showCreateFolderDialog() {
        val input = EditText(this).apply {
            hint = "src"
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
            setHintTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_muted))
        }
        AlertDialog.Builder(this)
            .setTitle("Nueva carpeta")
            .setView(input)
            .setPositiveButton("Crear") { _, _ ->
                val name = input.text?.toString()?.trim().orEmpty()
                if (name.isEmpty()) return@setPositiveButton

                val treeFolder = resolveActiveTreeFolder()
                if (treeFolder != null) {
                    val newDocDir = treeFolder.findFile(name) ?: treeFolder.createDirectory(name)
                    if (newDocDir != null) {
                        expandedTreeUris.add(treeFolder.uri.toString())
                        expandedTreeUris.add(newDocDir.uri.toString())
                        selectedTreeFolderUri = newDocDir.uri
                        refreshExplorer()
                    } else {
                        Toast.makeText(this, "No se pudo crear la carpeta", Toast.LENGTH_SHORT).show()
                    }
                    return@setPositiveButton
                }

                val root = (currentRootDir ?: File(filesDir, "workspace")).apply { mkdirs() }
                val newDir = File(root, name).apply { mkdirs() }
                expandedDirs.add(root.absolutePath)
                expandedDirs.add(newDir.absolutePath)
                refreshExplorer()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun refreshExplorer() {
        explorerContainer.removeAllViews()

        val treeUri = currentTreeUri
        if (treeUri != null) {
            val rootDoc = DocumentFile.fromTreeUri(this, treeUri)
            if (rootDoc != null && rootDoc.exists() && rootDoc.isDirectory) {
                emptyFolderState.visibility = View.GONE
                explorerScroll.visibility = View.VISIBLE
                btnNewFile.alpha = 1f
                btnNewFolder.alpha = 1f
                addExplorerDocNode(rootDoc, depth = 0, isRoot = true)
                return
            }
        }

        val root = currentRootDir
        if (root == null || !root.exists() || !root.isDirectory) {
            emptyFolderState.visibility = View.VISIBLE
            explorerScroll.visibility = View.GONE
            btnNewFile.alpha = 0.45f
            btnNewFolder.alpha = 0.45f
            return
        }

        emptyFolderState.visibility = View.GONE
        explorerScroll.visibility = View.VISIBLE
        btnNewFile.alpha = 1f
        btnNewFolder.alpha = 1f
        saveRootDirPref(root.absolutePath)

        addExplorerNode(root, depth = 0, isRoot = true)
    }

    private fun addExplorerDocNode(doc: DocumentFile, depth: Int, isRoot: Boolean) {
        val density = resources.displayMetrics.density
        val isDir = doc.isDirectory
        val key = doc.uri.toString()
        val isExpanded = isDir && expandedTreeUris.contains(key)
        val isSelected = !isDir && key == activeTreeUriKey
        val displayName = doc.name ?: "workspace"

        val baseStartDp = 8
        val stepDp = 14
        val chevronSizeDp = 14
        val rowHeightPx = (34 * density).toInt()

        val rowFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                rowHeightPx
            )
            if (isSelected) {
                setBackgroundResource(R.drawable.bg_explorer_item_selected)
            } else {
                setBackgroundResource(0)
            }
        }

        val guideColor = ContextCompat.getColor(this, R.color.tree_guide)
        val guideWidthPx = (1 * density).toInt().coerceAtLeast(1)
        for (i in 0 until depth) {
            val guideX = ((baseStartDp + i * stepDp + chevronSizeDp / 2) * density).toInt()
            val guideLine = View(this).apply {
                setBackgroundColor(guideColor)
                layoutParams = FrameLayout.LayoutParams(
                    guideWidthPx,
                    ViewGroup.LayoutParams.MATCH_PARENT
                ).apply {
                    marginStart = guideX
                }
            }
            rowFrame.addView(guideLine)
        }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(
                ((baseStartDp + depth * stepDp) * density).toInt(),
                0,
                (10 * density).toInt(),
                0
            )
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val chevron = ImageView(this).apply {
            if (isDir) {
                setImageResource(
                    if (isExpanded) R.drawable.ic_chevron_down else R.drawable.ic_chevron_right
                )
                visibility = View.VISIBLE
            } else {
                visibility = View.INVISIBLE
            }
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            layoutParams = LinearLayout.LayoutParams(
                (chevronSizeDp * density).toInt(),
                (chevronSizeDp * density).toInt()
            )
        }

        val icon = ImageView(this).apply {
            setImageResource(
                when {
                    !isDir -> R.drawable.ic_cpp
                    isExpanded -> R.drawable.ic_folder_open
                    else -> R.drawable.ic_folder
                }
            )
            val sizeDp = if (isDir) 17 else 15
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(
                (sizeDp * density).toInt(),
                (sizeDp * density).toInt()
            ).apply {
                marginStart = (3 * density).toInt()
            }
        }

        val label = TextView(this).apply {
            text = if (isRoot) "${displayName.uppercase(Locale.getDefault())} [C++]" else displayName
            textSize = 12.5f
            maxLines = 1
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
            setTypeface(
                typeface,
                if (isRoot || isSelected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL
            )
            setTextColor(
                ContextCompat.getColor(
                    this@MainActivity,
                    if (isSelected || isRoot) R.color.text_primary else R.color.text_secondary
                )
            )
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = (8 * density).toInt()
            }
        }

        row.addView(chevron)
        row.addView(icon)
        row.addView(label)
        rowFrame.addView(row)

        rowFrame.setOnClickListener {
            if (isDir) {
                selectedTreeFolderUri = doc.uri
                if (expandedTreeUris.contains(key)) {
                    expandedTreeUris.remove(key)
                } else {
                    expandedTreeUris.add(key)
                }
                refreshExplorer()
            } else {
                activeTreeUriKey = key
                openTreeFileTab(doc)
                drawerLayout.closeDrawer(GravityCompat.START)
            }
        }

        explorerContainer.addView(rowFrame)

        if (isDir && isExpanded) {
            val children = doc.listFiles()
                .filter { it.name != null }
                .sortedWith(
                    compareBy<DocumentFile> { !it.isDirectory }
                        .thenBy { it.name!!.lowercase(Locale.getDefault()) }
                )
            children.forEach { child ->
                addExplorerDocNode(child, depth = depth + 1, isRoot = false)
            }
        }
    }

    private fun addExplorerNode(file: File, depth: Int, isRoot: Boolean) {
        val density = resources.displayMetrics.density
        val isDir = file.isDirectory
        val isExpanded = isDir && expandedDirs.contains(file.absolutePath)
        val isSelected = !isDir && file.absolutePath == activeFilePath

        val baseStartDp = 8
        val stepDp = 14
        val chevronSizeDp = 14
        val rowHeightPx = (34 * density).toInt()

        val rowFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                rowHeightPx
            )
            if (isSelected) {
                setBackgroundResource(R.drawable.bg_explorer_item_selected)
            } else {
                setBackgroundResource(0)
            }
        }

        val guideColor = ContextCompat.getColor(this, R.color.tree_guide)
        val guideWidthPx = (1 * density).toInt().coerceAtLeast(1)
        for (i in 0 until depth) {
            val guideX = ((baseStartDp + i * stepDp + chevronSizeDp / 2) * density).toInt()
            val guideLine = View(this).apply {
                setBackgroundColor(guideColor)
                layoutParams = FrameLayout.LayoutParams(
                    guideWidthPx,
                    ViewGroup.LayoutParams.MATCH_PARENT
                ).apply {
                    marginStart = guideX
                }
            }
            rowFrame.addView(guideLine)
        }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(
                ((baseStartDp + depth * stepDp) * density).toInt(),
                0,
                (10 * density).toInt(),
                0
            )
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val chevron = ImageView(this).apply {
            if (isDir) {
                setImageResource(
                    if (isExpanded) R.drawable.ic_chevron_down else R.drawable.ic_chevron_right
                )
                visibility = View.VISIBLE
            } else {
                visibility = View.INVISIBLE
            }
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            layoutParams = LinearLayout.LayoutParams(
                (chevronSizeDp * density).toInt(),
                (chevronSizeDp * density).toInt()
            )
        }

        val icon = ImageView(this).apply {
            setImageResource(
                when {
                    !isDir -> R.drawable.ic_cpp
                    isExpanded -> R.drawable.ic_folder_open
                    else -> R.drawable.ic_folder
                }
            )
            val sizeDp = if (isDir) 17 else 15
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(
                (sizeDp * density).toInt(),
                (sizeDp * density).toInt()
            ).apply {
                marginStart = (3 * density).toInt()
            }
        }

        val label = TextView(this).apply {
            text = if (isRoot) "${file.name.uppercase(Locale.getDefault())} [C++]" else file.name
            textSize = 12.5f
            maxLines = 1
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
            setTypeface(
                typeface,
                if (isRoot || isSelected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL
            )
            setTextColor(
                ContextCompat.getColor(
                    this@MainActivity,
                    if (isSelected || isRoot) R.color.text_primary else R.color.text_secondary
                )
            )
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = (8 * density).toInt()
            }
        }

        row.addView(chevron)
        row.addView(icon)
        row.addView(label)
        rowFrame.addView(row)

        rowFrame.setOnClickListener {
            if (isDir) {
                if (expandedDirs.contains(file.absolutePath)) {
                    expandedDirs.remove(file.absolutePath)
                } else {
                    expandedDirs.add(file.absolutePath)
                }
                refreshExplorer()
            } else {
                activeFilePath = file.absolutePath
                openLocalFileTab(file)
                drawerLayout.closeDrawer(GravityCompat.START)
            }
        }

        explorerContainer.addView(rowFrame)

        if (isDir && isExpanded) {
            val children = file.listFiles()
                ?.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase(Locale.getDefault()) }))
                ?: emptyList()
            children.forEach { child ->
                addExplorerNode(child, depth = depth + 1, isRoot = false)
            }
        }
    }

    private fun showSearchDialog() {
        val input = EditText(this).apply {
            hint = "Buscar en archivo..."
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
            setHintTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_muted))
        }
        AlertDialog.Builder(this)
            .setTitle("Buscar")
            .setView(input)
            .setPositiveButton("Siguiente") { _, _ ->
                val query = input.text?.toString().orEmpty()
                if (query.isNotEmpty() && editorView.findNext(query) == -1) {
                    Toast.makeText(this, "Sin coincidencias", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    private fun showRenameSymbolDialog(initialName: String) {
        val input = EditText(this).apply {
            setText(initialName)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
        }
        AlertDialog.Builder(this)
            .setTitle("Renombrar símbolo")
            .setView(input)
            .setPositiveButton("Renombrar") { _, _ ->
                val newName = input.text?.toString()?.trim().orEmpty()
                if (initialName.isNotEmpty() && newName.isNotEmpty() && initialName != newName) {
                    val count = editorView.renameSymbol(initialName, newName)
                    if (count >= 0) {
                        Toast.makeText(this, "Reemplazos: $count", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun runLocalDiagnostics() {
        val content = editorView.text?.toString().orEmpty()
        val lines = content.split('\n')
        var braceBalance = 0
        val diagMap = HashMap<Int, Int>()
        var errors = 0
        var warnings = 0

        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            braceBalance += line.count { it == '{' } - line.count { it == '}' }
            if (trimmed.startsWith("#include") && !trimmed.contains('<') && !trimmed.contains('"')) {
                diagMap[idx + 1] = 0xEF4444
                errors++
            } else if (trimmed.contains("TODO") || trimmed.contains("FIXME")) {
                diagMap[idx + 1] = 0xF59E0B
                warnings++
            }
        }
        if (braceBalance != 0 && lines.isNotEmpty()) {
            diagMap[lines.size] = 0xEF4444
            errors++
        }

        lastDiagnosticsErrors = errors
        lastDiagnosticsWarnings = warnings
        editorView.markDiagnostics(diagMap)
        updateStatusBar()
    }

    private fun compileActiveProject() {
        if (isCompiling) return
        saveActiveTab()

        val activeTab = openTabs.getOrNull(activeTabIndex)
        val baseDir = currentRootDir ?: File(filesDir, "workspace")
        val targetFile = activeTab?.localFile ?: File(baseDir, activeTab?.title ?: "main.cpp")
        val parentDir = targetFile.parentFile
        val parentPath = parentDir?.absolutePath ?: baseDir.absolutePath
        val folderName = parentDir?.name ?: "workspace"
        val cmd = "cd \"$parentPath\" && g++ -std=c++17 -Wall -Wextra \"${targetFile.name}\" -o app_out && ./app_out"

        tvConsoleTabTitle.text = "termux: ~/$folderName $"
        lastConsoleCommand = cmd
        isCompiling = true
        appendConsole("$ $cmd\n")
        runTermuxCommand(cmd)
        drawerLayout.openDrawer(GravityCompat.END)
    }

    private fun runTermuxCommand(command: String) {
        if (!isTermuxInstalled()) {
            appendConsole("Termux no está instalado.\n")
            isCompiling = false
            return
        }
        val intent = Intent().apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            action = "com.termux.RUN_COMMAND"
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/sh")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-c", command))
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
        }
        runCatching {
            startService(intent)
            appendConsole("[INFO] Enviado a Termux...\n")
        }.onFailure {
            appendConsole("error: No se pudo iniciar RunCommandService: ${it.message}\n")
        }
        mainHandler.postDelayed({ isCompiling = false }, 1200L)
    }

    private fun isTermuxInstalled(): Boolean {
        return listOf("com.termux", "com.termux.x11").any { pkg ->
            runCatching {
                packageManager.getPackageInfo(pkg, 0)
                true
            }.getOrDefault(false)
        }
    }

    private fun refreshTermuxStatus() {
        val installed = isTermuxInstalled()
        tvTermuxStatus.text = if (installed) {
            "Termux detectado y listo"
        } else {
            "Termux no instalado"
        }
        val dotColor = if (installed) 0xFF22C55E.toInt() else 0xFFEF4444.toInt()
        (viewTermuxDot.background?.mutate() as? GradientDrawable)?.setColor(dotColor)
    }

    private fun startTermuxPolling() {
        termuxPollRunnable?.let { mainHandler.removeCallbacks(it) }
        val r = object : Runnable {
            override fun run() {
                if (isDestroyedActivity) return
                refreshTermuxStatus()
                mainHandler.postDelayed(this, 5000L)
            }
        }
        termuxPollRunnable = r
        mainHandler.postDelayed(r, 5000L)
    }

    private fun openTermuxInstallPage() {
        val uri = Uri.parse("https://github.com/termux/termux-app/releases")
        startActivity(Intent(Intent.ACTION_VIEW, uri))
    }

    private fun appendConsole(text: String) {
        val current = tvConsoleOutput.text?.toString().orEmpty()
        val combined = current + text
        val spannable = SpannableString(combined)

        var lineStart = 0
        while (lineStart <= combined.length) {
            val nextBreak = combined.indexOf('\n', lineStart)
            val lineEnd = if (nextBreak == -1) combined.length else nextBreak
            val line = combined.substring(lineStart, lineEnd)

            val color = when {
                line.startsWith("$ ") -> 0xFF60A5FA.toInt()
                line.startsWith("[INFO]") -> 0xFF93C5FD.toInt()
                line.startsWith("[SUCCESS]") -> 0xFF22C55E.toInt()
                line.startsWith("[TERMUX]") -> 0xFFF59E0B.toInt()
                line.contains("error:", ignoreCase = true) -> 0xFFEF4444.toInt()
                else -> null
            }
            if (color != null && lineEnd > lineStart) {
                spannable.setSpan(
                    ForegroundColorSpan(color),
                    lineStart,
                    lineEnd,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }

            if (nextBreak == -1) break
            lineStart = nextBreak + 1
        }

        tvConsoleOutput.text = spannable
        consoleScroll.post { consoleScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun updateStatusBar() {
        tvStatusBar.text = "Line $currentLine, Col $currentCol • UTF-8 • C++ • $lastDiagnosticsErrors errors, $lastDiagnosticsWarnings warnings"
    }

    override fun onPause() {
        super.onPause()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(editorView.windowToken, 0)
    }

    override fun onDestroy() {
        isDestroyedActivity = true
        termuxPollRunnable?.let { mainHandler.removeCallbacks(it) }
        statusClearRunnable?.let { mainHandler.removeCallbacks(it) }
        mainHandler.removeCallbacksAndMessages(null)
        editorView.cleanup()
        super.onDestroy()
    }
}
