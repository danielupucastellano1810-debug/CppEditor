package com.example.cppeditor

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.GravityCompat
import androidx.core.widget.ImageViewCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.cppeditor.QuickBarAdapter.QuickAction
import com.example.cppeditor.language.DiagnosticSpan
import com.example.cppeditor.language.LanguageRegistry
import com.example.cppeditor.language.LanguageSupport
import com.example.cppeditor.language.PluginsDialog
import java.io.File
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private companion object {
        private const val TERMUX_RUN_COMMAND_PERMISSION = "com.termux.permission.RUN_COMMAND"
        private const val STATE_TABS_JSON = "state_tabs_json"
        private const val STATE_ACTIVE_TAB_INDEX = "state_active_tab_index"
        private const val STATE_TREE_URI = "state_tree_uri"
        private const val STATE_ROOT_DIR = "state_root_dir"
        private const val STATE_CONSOLE_TEXT = "state_console_text"
    }

    private lateinit var drawerLayout: DrawerLayout
    private lateinit var editorView: EditorView
    private lateinit var tvActiveFile: TextView
    private lateinit var ivActiveFileIcon: ImageView
    private lateinit var tvModifiedIndicator: ImageView
    private lateinit var tvStatusBar: TextView
    private lateinit var tvFontSize: TextView
    private lateinit var emptyFolderState: LinearLayout
    private lateinit var explorerScroll: ScrollView
    private lateinit var explorerContainer: LinearLayout
    private lateinit var explorerRecycler: RecyclerView
    private lateinit var treeExplorer: TreeExplorerController
    private lateinit var btnExplorerSettings: ImageButton
    private lateinit var btnCloseFolder: Button
    private lateinit var btnNewFile: ImageButton
    private lateinit var btnNewFolder: ImageButton
    private lateinit var quickBar: RecyclerView
    private lateinit var btnCompile: ImageButton
    private lateinit var btnNewTabFile: ImageButton

    private lateinit var dialogs: EditorDialogs
    private lateinit var searchController: SearchBarController
    private lateinit var tabManager: TabSessionManager
    private lateinit var buildRunner: BuildRunnerController

    private var currentTreeUri: Uri? = null
    private var currentRootDir: File? = null
    private var activeFilePath: String? = null
    private val expandedDirs = HashSet<String>()

    private var currentLine = 1
    private var currentCol = 1
    private var lastDiagnosticsErrors = 0
    private var lastDiagnosticsWarnings = 0
    private var pendingTermuxAction: (() -> Unit)? = null
    private var readOnlyEnabled = false

    private val requestTermuxPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val action = pendingTermuxAction
            pendingTermuxAction = null
            if (granted) {
                action?.invoke()
            } else {
                buildRunner.appendConsole("error: Permiso $TERMUX_RUN_COMMAND_PERMISSION no concedido.\n")
                showTermuxPermissionSettingsDialog()
            }
        }

    private val openFolderLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                try {
                    val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    contentResolver.takePersistableUriPermission(uri, flags)
                } catch (_: SecurityException) {
                }
                currentTreeUri = uri
                currentRootDir = null
                activeFilePath = null
                saveTreeUriPref(uri)
                saveRootDirPref(null)

                emptyFolderState.visibility = View.GONE
                explorerScroll.visibility = View.GONE
                explorerRecycler.visibility = View.VISIBLE
                btnNewFile.alpha = 1f
                btnNewFolder.alpha = 1f
                treeExplorer.setRootTree(uri, tabManager.activeTab?.uri)
                buildRunner.updateConsoleTitle(
                    workDir = buildRunner.resolveSharedDirFromTreeUri(uri)?.absolutePath
                )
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
        tvFontSize = findViewById(R.id.tvFontSize)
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

        val tvTermuxStatus = findViewById<TextView>(R.id.tvTermuxStatus)
        val viewTermuxDot = findViewById<View>(R.id.viewTermuxDot)
        val tvConsoleTabTitle = findViewById<TextView>(R.id.tvConsoleTabTitle)
        val tvConsoleOutput = findViewById<TextView>(R.id.tvConsoleOutput)
        val consoleScroll = findViewById<ScrollView>(R.id.consoleScroll)
        val tabContainer = findViewById<LinearLayout>(R.id.tabContainer)

        explorerRecycler = RecyclerView(this).apply {
            layoutParams = explorerScroll.layoutParams
            visibility = View.GONE
        }
        (explorerScroll.parent as? ViewGroup)?.let { parent ->
            val idx = parent.indexOfChild(explorerScroll)
            if (idx >= 0) parent.addView(explorerRecycler, idx + 1)
        }

        dialogs = EditorDialogs(this, ::applyPressFeedback)
        searchController = SearchBarController(this, editorView, ::applyPressFeedback)

        buildRunner = BuildRunnerController(
            context = this,
            packageName = packageName,
            filesDir = filesDir,
            tvConsoleTabTitle = tvConsoleTabTitle,
            tvConsoleOutput = tvConsoleOutput,
            consoleScroll = consoleScroll,
            tvTermuxStatus = tvTermuxStatus,
            viewTermuxDot = viewTermuxDot,
            btnCompile = btnCompile,
            ensureTermuxPermission = ::ensureTermuxPermission,
            onOpenConsoleDrawer = { drawerLayout.openDrawer(GravityCompat.END) }
        )

        tabManager = TabSessionManager(
            activity = this,
            editorView = editorView,
            tabContainer = tabContainer,
            tvActiveFile = tvActiveFile,
            ivActiveFileIcon = ivActiveFileIcon,
            tvModifiedIndicator = tvModifiedIndicator,
            resolveLanguageIcon = ::resolveLanguageIconRes,
            onActiveTabChanged = { tab, rootProvider, treeProvider ->
                activeFilePath = tab.localFile?.absolutePath
                if (treeProvider() != null) {
                    treeExplorer.setActiveFileUri(tab.uri)
                } else if (rootProvider() != null) {
                    refreshExplorer()
                }
            },
            onClearSearch = { searchController.clearMatchesOnTabSwitch() },
            onRefreshDiagnostics = ::refreshEditorHighlightingAndDiagnostics,
            onUpdateStatusBar = ::updateStatusBar,
            onConfirmCloseModified = { title, onConfirm ->
                dialogs.showStyledDialog(
                    title = "Cambios sin guardar",
                    message = "¿Cerrar $title sin guardar?",
                    positiveText = "Cerrar",
                    positiveIsPrimary = false,
                    negativeText = "Cancelar",
                    onPositive = onConfirm
                )
            },
            getCurrentRootDir = { currentRootDir },
            getCurrentTreeUri = { currentTreeUri },
            onFileSavedToLocalRoot = { if (currentRootDir != null) refreshExplorer() },
            onTabRenamed = { activeUri -> if (currentTreeUri != null) treeExplorer.setActiveFileUri(activeUri) }
        )

        treeExplorer = TreeExplorerController(
            context = this,
            recyclerView = explorerRecycler,
            onFolderSelected = { _, _ -> Unit },
            onFileClicked = { uri, displayName, _ ->
                tabManager.openTreeFileByUri(uri, displayName)
                drawerLayout.closeDrawer(GravityCompat.START)
            },
            onEntryLongClick = { entry, isRoot, parentDocId ->
                dialogs.showEntryContextMenu(
                    entry = entry,
                    isRoot = isRoot,
                    parentDocId = parentDocId,
                    onCreateFile = ::showCreateFileDialog,
                    onCreateFolder = ::showCreateFolderDialog,
                    onRename = ::showRenameEntryDialog,
                    onDelete = ::confirmDeleteEntry
                )
            }
        )

        tvFontSize.text = String.format(Locale.US, "%.1fsp", editorView.getFontSizeSp())

        setupQuickBar()
        setupEditorCallbacks()
        setupButtons(tvConsoleTabTitle, tvConsoleOutput)
        setupBackHandler()

        currentTreeUri = savedInstanceState?.getString(STATE_TREE_URI)?.let(Uri::parse) ?: getSavedTreeUriPref()
        val savedRoot = savedInstanceState?.getString(STATE_ROOT_DIR)?.let(::File) ?: getSavedRootDirPref()
        if (currentTreeUri == null && savedRoot != null && savedRoot.exists() && savedRoot.isDirectory) {
            currentRootDir = savedRoot
            expandedDirs.add(savedRoot.absolutePath)
        }
        refreshExplorer()
        buildRunner.updateConsoleTitle(currentTreeUri = currentTreeUri, currentRootDir = currentRootDir)

        val restored = tabManager.restoreFromInstanceState(
            savedInstanceState = savedInstanceState,
            tabsJsonKey = STATE_TABS_JSON,
            activeIndexKey = STATE_ACTIVE_TAB_INDEX
        )
        if (!restored) {
            val initialCode = "#include <iostream>\n\nint main() {\n    std::cout << \"Hello Brace Code Black\" << std::endl;\n    return 0;\n}\n"
            tabManager.openVirtualTab("main.cpp", initialCode)
        }

        val savedConsole = savedInstanceState?.getString(STATE_CONSOLE_TEXT)
        if (!savedConsole.isNullOrEmpty()) {
            tvConsoleOutput.text = ""
            buildRunner.appendConsole(savedConsole)
        }

        refreshEditorHighlightingAndDiagnostics()
        buildRunner.refreshTermuxStatus()
        buildRunner.startPolling()
        updateStatusBar()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        tabManager.syncActiveTabState()
        super.onSaveInstanceState(outState)
        outState.putString(STATE_TABS_JSON, tabManager.serializeToJson())
        outState.putInt(STATE_ACTIVE_TAB_INDEX, tabManager.activeIndex)
        outState.putString(STATE_TREE_URI, currentTreeUri?.toString())
        outState.putString(STATE_ROOT_DIR, currentRootDir?.absolutePath)
        outState.putString(STATE_CONSOLE_TEXT, findViewById<TextView>(R.id.tvConsoleOutput).text?.toString().orEmpty())
    }

    private fun reloadLanguagesAfterPluginChange() {
        val activeTitle = tvActiveFile.text?.toString().orEmpty()
        val resolvedActive = LanguageRegistry.forFileName(activeTitle)
        tabManager.activeTab?.language = resolvedActive
        ivActiveFileIcon.setImageResource(resolveLanguageIconRes(activeTitle, resolvedActive))
        editorView.setLanguageSupport(resolvedActive)

        refreshExplorer()
        refreshEditorHighlightingAndDiagnostics()
        updateStatusBar()
    }

    private fun refreshEditorHighlightingAndDiagnostics() {
        runLocalDiagnostics()
        editorView.post {
            val currentText = editorView.text
            if (currentText != null && currentText.isNotEmpty()) {
                val lang = tabManager.activeTab?.language
                    ?: LanguageRegistry.forFileName(tvActiveFile.text?.toString().orEmpty())
                editorView.setLanguageSupport(lang)
            }
            editorView.invalidate()
        }
    }

    private fun resolveLanguageIconRes(fileName: String, language: LanguageSupport): Int {
        val lower = fileName.lowercase(Locale.ROOT)
        val candidate = when {
            lower.endsWith(".py") || lower.endsWith(".pyw") -> "ic_lang_python"
            lower.endsWith(".c") -> "ic_lang_c"
            lower.endsWith(".cpp") || lower.endsWith(".cc") || lower.endsWith(".cxx") ||
                lower.endsWith(".hpp") || lower.endsWith(".hxx") || lower.endsWith(".hh") -> "ic_lang_cpp"
            else -> null
        }
        if (candidate != null) {
            val resId = resources.getIdentifier(candidate, "drawable", packageName)
            if (resId != 0) return resId
        }
        return language.iconRes
    }

    private fun applyPressFeedback(view: View) {
        view.isClickable = true
        if (view.foreground == null) {
            val attrs = intArrayOf(android.R.attr.selectableItemBackgroundBorderless)
            val typedArray = obtainStyledAttributes(attrs)
            val ripple = typedArray.getDrawable(0)
            typedArray.recycle()
            if (ripple != null) view.foreground = ripple
        }
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().scaleX(0.94f).scaleY(0.94f).setDuration(70).start()
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(110).start()
                }
            }
            false
        }
    }

    private fun saveTreeUriPref(uri: Uri?) {
        getSharedPreferences("cpp_editor_prefs", Context.MODE_PRIVATE)
            .edit().putString("tree_uri", uri?.toString()).apply()
    }

    private fun getSavedTreeUriPref(): Uri? =
        getSharedPreferences("cpp_editor_prefs", Context.MODE_PRIVATE)
            .getString("tree_uri", null)?.let(Uri::parse)

    private fun saveRootDirPref(path: String?) {
        getSharedPreferences("cpp_editor_prefs", Context.MODE_PRIVATE)
            .edit().putString("root_dir_path", path).apply()
    }

    private fun getSavedRootDirPref(): File? =
        getSharedPreferences("cpp_editor_prefs", Context.MODE_PRIVATE)
            .getString("root_dir_path", null)?.let(::File)

    private fun setupQuickBar() {
        val items = listOf(
            QuickAction("TAB", "Tab"), QuickAction("LEFT", "←"), QuickAction("RIGHT", "→"),
            QuickAction("UNDO", "↶"), QuickAction("REDO", "↷"), QuickAction("DUP", "⧉"),
            QuickAction("UP", "↑"), QuickAction("DOWN", "↓"), QuickAction("BRACE", "{}"),
            QuickAction("PAREN", "()"), QuickAction("BRACKET", "[]"), QuickAction("QUOTE", "\"\""),
            QuickAction("RENAME", iconRes = R.drawable.ic_rename_var)
        )
        quickBar.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        quickBar.adapter = QuickBarAdapter(items) { action ->
            editorView.requestFocus()
            when (action.id) {
                "TAB" -> editorView.insertIndentTab()
                "LEFT" -> editorView.moveCursorBy(-1)
                "RIGHT" -> editorView.moveCursorBy(1)
                "UNDO" -> editorView.undo()
                "REDO" -> editorView.redo()
                "DUP" -> editorView.duplicateCurrentLine()
                "UP" -> editorView.moveCurrentLine(-1)
                "DOWN" -> editorView.moveCurrentLine(1)
                "BRACE" -> insertPairOrSnippet("brace", "{", "}")
                "PAREN" -> insertPairOrSnippet("paren", "(", ")")
                "BRACKET" -> insertPairOrSnippet("bracket", "[", "]")
                "QUOTE" -> insertPairOrSnippet("quote", "\"", "\"")
                "RENAME" -> {
                    if (readOnlyEnabled) {
                        Toast.makeText(this, "Desactiva el modo lectura para renombrar", Toast.LENGTH_SHORT).show()
                    } else {
                        showRenameSymbolDialog(editorView.getSelectedOrIdentifierAtCursor().orEmpty())
                    }
                }
            }
            refreshEditorHighlightingAndDiagnostics()
        }
    }

    private fun insertPairOrSnippet(snippetId: String, open: String, close: String) {
        if (readOnlyEnabled) return
        val editable = editorView.text ?: return
        val start = editorView.selectionStart.coerceIn(0, editable.length)
        val end = editorView.selectionEnd.coerceIn(start, editable.length)
        if (end > start) {
            val selected = editable.substring(start, end)
            editable.replace(start, end, "$open$selected$close")
            editorView.setSelection((start + open.length + selected.length).coerceIn(0, editable.length))
            return
        }
        val beforeLen = editable.length
        editorView.insertSnippet(snippetId)
        val afterEditable = editorView.text ?: return
        if (afterEditable.length == beforeLen) {
            val pos = editorView.selectionStart.coerceIn(0, afterEditable.length)
            afterEditable.replace(pos, pos, "$open$close")
            editorView.setSelection((pos + open.length).coerceIn(0, afterEditable.length))
        }
    }

    private fun setupEditorCallbacks() {
        editorView.onCursorChanged = { line, col ->
            currentLine = line
            currentCol = col
            updateStatusBar()
        }
        editorView.onDocumentModified = {
            tabManager.markActiveModified()
            runLocalDiagnostics()
        }
        editorView.onRequestRenameSymbol = ::showRenameSymbolDialog
        editorView.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (!tabManager.suppressSync) {
                    tabManager.activeTab?.cursorPos = editorView.selectionStart.coerceAtLeast(0)
                }
            }
        })
    }

    private fun setupButtons(tvConsoleTabTitle: TextView, tvConsoleOutput: TextView) {
        val btnLeftDrawer = findViewById<ImageButton>(R.id.btnLeftDrawer)
        val btnRightDrawer = findViewById<ImageButton>(R.id.btnRightDrawer)
        val btnReadOnly = findViewById<ImageButton>(R.id.btnReadOnly)
        val btnSearchTop = findViewById<ImageButton>(R.id.btnSearchTop)
        val btnSave = findViewById<Button>(R.id.btnSave)
        val btnOpen = findViewById<Button>(R.id.btnOpen)
        val btnInstallTermux = findViewById<Button>(R.id.btnInstallTermux)
        val btnClearConsole = findViewById<Button>(R.id.btnClearConsole)
        val btnCopyConsole = findViewById<Button>(R.id.btnCopyConsole)
        val btnFontMinus = findViewById<Button>(R.id.btnFontMinus)
        val btnFontPlus = findViewById<Button>(R.id.btnFontPlus)

        listOf<View>(
            btnLeftDrawer, btnRightDrawer, btnReadOnly, btnSearchTop, btnSave, btnCompile, btnNewTabFile,
            btnOpen, btnNewFile, btnNewFolder, btnExplorerSettings, btnCloseFolder,
            btnInstallTermux, btnClearConsole, btnCopyConsole, btnFontMinus, btnFontPlus
        ).forEach(::applyPressFeedback)

        val quickBarDivider = (quickBar.parent as? ViewGroup)?.let { parent ->
            val idx = parent.indexOfChild(quickBar)
            if (idx > 0) parent.getChildAt(idx - 1) else null
        }

        fun syncReadOnlyUi() {
            editorView.setReadOnly(readOnlyEnabled)
            quickBar.visibility = if (readOnlyEnabled) View.GONE else View.VISIBLE
            quickBarDivider?.visibility = if (readOnlyEnabled) View.GONE else View.VISIBLE
            btnReadOnly.alpha = if (readOnlyEnabled) 1f else 0.7f
            btnReadOnly.setBackgroundResource(
                if (readOnlyEnabled) R.drawable.bg_btn_primary else R.drawable.bg_btn_icon
            )
            ImageViewCompat.setImageTintList(
                btnReadOnly,
                ColorStateList.valueOf(
                    ContextCompat.getColor(
                        this,
                        if (readOnlyEnabled) R.color.text_primary else R.color.text_secondary
                    )
                )
            )
        }
        syncReadOnlyUi()

        btnReadOnly.setOnClickListener {
            readOnlyEnabled = !readOnlyEnabled
            syncReadOnlyUi()
            Toast.makeText(
                this,
                if (readOnlyEnabled) "Modo lectura activado" else "Modo edición activado",
                Toast.LENGTH_SHORT
            ).show()
        }

        btnLeftDrawer.setOnClickListener { drawerLayout.openDrawer(GravityCompat.START) }
        btnRightDrawer.setOnClickListener {
            buildRunner.refreshTermuxStatus()
            drawerLayout.openDrawer(GravityCompat.END)
        }
        tvConsoleTabTitle.setOnLongClickListener {
            buildRunner.toggleProfile(currentTreeUri, currentRootDir)
            true
        }
        btnSearchTop.setOnClickListener { searchController.toggle() }
        btnSave.setOnClickListener { tabManager.saveActiveTab() }
        btnCompile.setOnClickListener {
            buildRunner.compileActiveProject(
                activeTab = tabManager.activeTab,
                currentTreeUri = currentTreeUri,
                currentRootDir = currentRootDir,
                onBeforeCompileSave = { tabManager.saveActiveTab() }
            )
        }
        btnNewTabFile.setOnClickListener { showCreateFileDialog(targetDocId = null) }
        btnOpen.setOnClickListener { openFolderLauncher.launch(currentTreeUri) }

        btnNewFile.setOnClickListener {
            if (currentTreeUri == null && currentRootDir == null) {
                Toast.makeText(this, "Abre una carpeta primero", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            showCreateFileDialog(targetDocId = null)
        }
        btnNewFolder.setOnClickListener {
            if (currentTreeUri == null && currentRootDir == null) {
                Toast.makeText(this, "Abre una carpeta primero", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            showCreateFolderDialog(targetDocId = null)
        }
        btnExplorerSettings.setOnClickListener {
            if (currentTreeUri != null) {
                treeExplorer.invalidate(docId = null, reloadIfExpanded = true)
                Toast.makeText(this, "Explorador actualizado", Toast.LENGTH_SHORT).show()
            }
        }
        btnExplorerSettings.setOnLongClickListener {
            PluginsDialog.show(this) {
                reloadLanguagesAfterPluginChange()
            }
            true
        }
        btnCloseFolder.setOnClickListener {
            currentTreeUri = null
            currentRootDir = null
            expandedDirs.clear()
            saveTreeUriPref(null)
            saveRootDirPref(null)
            treeExplorer.setRootTree(null)
            refreshExplorer()
            buildRunner.updateConsoleTitle(workDir = BuildRunnerController.SHARED_TERMUX_DIR)
        }
        btnInstallTermux.setOnClickListener {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/termux/termux-app/releases")))
        }
        btnClearConsole.setOnClickListener { tvConsoleOutput.text = "" }
        btnCopyConsole.setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("ConsoleOutput", tvConsoleOutput.text))
            Toast.makeText(this, "Salida copiada", Toast.LENGTH_SHORT).show()
        }
        btnFontMinus.setOnClickListener {
            editorView.adjustFontSize(-1f)
            tvFontSize.text = String.format(Locale.US, "%.1fsp", editorView.getFontSizeSp())
        }
        btnFontPlus.setOnClickListener {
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
                    searchController.isVisible -> searchController.hideAndClear()
                    else -> finish()
                }
            }
        })
    }

    private fun ensureTermuxPermission(onGranted: () -> Unit) {
        val granted = ContextCompat.checkSelfPermission(this, TERMUX_RUN_COMMAND_PERMISSION) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) {
            onGranted()
            return
        }
        pendingTermuxAction = onGranted
        requestTermuxPermissionLauncher.launch(TERMUX_RUN_COMMAND_PERMISSION)
    }

    private fun showTermuxPermissionSettingsDialog() {
        dialogs.showStyledDialog(
            title = "Permiso de Termux requerido",
            iconRes = R.drawable.ic_terminal,
            message = "Activa el permiso de Termux en Ajustes de la app y asegúrate de tener " +
                "allow-external-apps = true en ~/.termux/termux.properties.",
            positiveText = "Abrir ajustes",
            negativeText = "Cancelar",
            onPositive = {
                startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.fromParts("package", packageName, null)
                    }
                )
            }
        )
    }

    private fun showRenameSymbolDialog(initialName: String) {
        dialogs.showRenameSymbolDialog(initialName) { oldName, newName ->
            val count = editorView.renameSymbol(oldName, newName)
            if (count >= 0) Toast.makeText(this, "Reemplazos: $count", Toast.LENGTH_SHORT).show()
        }
    }

    private fun initialTemplateForName(fileName: String): String = when {
        fileName.endsWith(".h", true) || fileName.endsWith(".hpp", true) -> "#pragma once\n\n"
        fileName.endsWith(".cpp", true) || fileName.endsWith(".cc", true) || fileName.endsWith(".cxx", true) ->
            "#include <iostream>\n\n"
        fileName.endsWith(".py", true) -> "#!/usr/bin/env python3\n\n"
        else -> ""
    }

    private fun showCreateFileDialog(targetDocId: String?) {
        dialogs.showCreateFileDialog(targetDocId) { fileName, parentId ->
            val initial = initialTemplateForName(fileName)
            val treeUri = currentTreeUri
            if (treeUri != null) {
                val resolvedParent = parentId
                    ?: treeExplorer.rootDocumentId()
                    ?: runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
                    ?: return@showCreateFileDialog
                val createdUri = dialogs.helperCreateDocument(
                    treeUri, resolvedParent, "application/octet-stream", fileName
                )
                if (createdUri != null) {
                    if (initial.isNotEmpty()) {
                        runCatching {
                            contentResolver.openOutputStream(createdUri, "wt")?.bufferedWriter()?.use {
                                it.write(initial)
                            }
                        }
                    }
                    treeExplorer.expandAndInvalidate(resolvedParent)
                    tabManager.openTreeFileByUri(createdUri, fileName)
                } else {
                    Toast.makeText(this, "No se pudo crear el archivo", Toast.LENGTH_SHORT).show()
                }
                return@showCreateFileDialog
            }
            val dir = (currentRootDir ?: File(filesDir, "workspace")).apply { mkdirs() }
            val file = File(dir, fileName)
            if (!file.exists()) file.writeText(initial)
            tabManager.openLocalFileTab(file)
            refreshExplorer()
        }
    }

    private fun showCreateFolderDialog(targetDocId: String?) {
        dialogs.showCreateFolderDialog(targetDocId) { name, parentId ->
            val treeUri = currentTreeUri
            if (treeUri != null) {
                val resolvedParent = parentId
                    ?: treeExplorer.rootDocumentId()
                    ?: runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
                    ?: return@showCreateFolderDialog
                val createdDirUri = dialogs.helperCreateDocument(
                    treeUri, resolvedParent, DocumentsContract.Document.MIME_TYPE_DIR, name
                )
                if (createdDirUri != null) treeExplorer.expandAndInvalidate(resolvedParent)
                else Toast.makeText(this, "No se pudo crear la carpeta", Toast.LENGTH_SHORT).show()
                return@showCreateFolderDialog
            }
            val root = (currentRootDir ?: File(filesDir, "workspace")).apply { mkdirs() }
            val newDir = File(root, name).apply { mkdirs() }
            expandedDirs.add(root.absolutePath)
            expandedDirs.add(newDir.absolutePath)
            refreshExplorer()
        }
    }

    private fun showRenameEntryDialog(entry: TreeExplorerController.Entry, parentDocId: String?) {
        dialogs.showRenameEntryDialog(entry, parentDocId) { target, parentId, newName ->
            val renamedUri = runCatching {
                DocumentsContract.renameDocument(contentResolver, target.uri, newName)
            }.getOrNull()
            if (renamedUri != null) {
                tabManager.updateRenamedTreeTab(target.uri, renamedUri, newName)
                treeExplorer.invalidate(parentId ?: treeExplorer.rootDocumentId(), reloadIfExpanded = true)
                Toast.makeText(this, "Renombrado a $newName", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "No se pudo renombrar", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun confirmDeleteEntry(entry: TreeExplorerController.Entry, isRoot: Boolean, parentDocId: String?) {
        dialogs.confirmDeleteEntry(entry, isRoot, parentDocId) {
            val deleted = runCatching {
                DocumentsContract.deleteDocument(contentResolver, entry.uri)
            }.getOrDefault(false)
            if (deleted) {
                tabManager.closeMatchingUriPrefix(entry.uri.toString())
                treeExplorer.evictAfterDelete(entry.docId, parentDocId)
                Toast.makeText(this, "Borrado: ${entry.name}", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "No se pudo borrar", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun refreshExplorer() {
        explorerContainer.removeAllViews()
        val treeUri = currentTreeUri
        if (treeUri != null) {
            emptyFolderState.visibility = View.GONE
            explorerScroll.visibility = View.GONE
            explorerRecycler.visibility = View.VISIBLE
            btnNewFile.alpha = 1f
            btnNewFolder.alpha = 1f
            treeExplorer.setRootTree(treeUri, tabManager.activeTab?.uri)
            return
        }
        explorerRecycler.visibility = View.GONE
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

    private fun addExplorerNode(file: File, depth: Int, isRoot: Boolean) {
        val density = resources.displayMetrics.density
        val isDir = file.isDirectory
        val isExpanded = isDir && expandedDirs.contains(file.absolutePath)
        val isSelected = !isDir && file.absolutePath == activeFilePath
        val baseStartDp = 8
        val stepDp = 14
        val chevronSizeDp = 14

        val rowFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (34 * density).toInt())
            setBackgroundResource(if (isSelected) R.drawable.bg_explorer_item_selected else 0)
        }
        val guideColor = ContextCompat.getColor(this, R.color.tree_guide)
        val guideWidthPx = (1 * density).toInt().coerceAtLeast(1)
        for (i in 0 until depth) {
            val guideX = ((baseStartDp + i * stepDp + chevronSizeDp / 2) * density).toInt()
            rowFrame.addView(
                View(this).apply {
                    setBackgroundColor(guideColor)
                    layoutParams = FrameLayout.LayoutParams(guideWidthPx, ViewGroup.LayoutParams.MATCH_PARENT).apply {
                        marginStart = guideX
                    }
                }
            )
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(((baseStartDp + depth * stepDp) * density).toInt(), 0, (10 * density).toInt(), 0)
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val chevron = ImageView(this).apply {
            if (isDir) {
                setImageResource(if (isExpanded) R.drawable.ic_chevron_down else R.drawable.ic_chevron_right)
                visibility = View.VISIBLE
            } else {
                visibility = View.INVISIBLE
            }
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            layoutParams = LinearLayout.LayoutParams((chevronSizeDp * density).toInt(), (chevronSizeDp * density).toInt())
        }
        val icon = ImageView(this).apply {
            val lang = LanguageRegistry.forFileName(file.name)
            setImageResource(
                when {
                    !isDir -> resolveLanguageIconRes(file.name, lang)
                    isExpanded -> R.drawable.ic_folder_open
                    else -> R.drawable.ic_folder
                }
            )
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(((if (isDir) 17 else 15) * density).toInt(), ((if (isDir) 17 else 15) * density).toInt()).apply {
                marginStart = (3 * density).toInt()
            }
        }
        val label = TextView(this).apply {
            text = if (isRoot) file.name.uppercase(Locale.getDefault()) else file.name
            textSize = 12.5f
            maxLines = 1
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
            setTypeface(typeface, if (isRoot || isSelected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
            setTextColor(ContextCompat.getColor(this@MainActivity, if (isSelected || isRoot) R.color.text_primary else R.color.text_secondary))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = (8 * density).toInt()
            }
        }
        row.addView(chevron); row.addView(icon); row.addView(label)
        rowFrame.addView(row)
        rowFrame.setOnClickListener {
            if (isDir) {
                if (!expandedDirs.add(file.absolutePath)) expandedDirs.remove(file.absolutePath)
                refreshExplorer()
            } else {
                activeFilePath = file.absolutePath
                tabManager.openLocalFileTab(file)
                drawerLayout.closeDrawer(GravityCompat.START)
            }
        }
        explorerContainer.addView(rowFrame)
        if (isDir && isExpanded) {
            file.listFiles()?.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase(Locale.getDefault()) }))
                ?.forEach { child -> addExplorerNode(child, depth = depth + 1, isRoot = false) }
        }
    }

    private fun runLocalDiagnostics() {
        val lang = tabManager.activeTab?.language ?: LanguageRegistry.forFileName(tvActiveFile.text?.toString().orEmpty())
        val spans = lang.diagnostics.analyze(editorView.text?.toString().orEmpty())
        val diagMap = HashMap<Int, Int>()
        var errors = 0
        var warnings = 0
        for (span in spans) {
            when (span.severity) {
                DiagnosticSpan.Severity.ERROR -> { diagMap[span.line] = 0xEF4444; errors++ }
                DiagnosticSpan.Severity.WARNING -> { diagMap.putIfAbsent(span.line, 0xF59E0B); warnings++ }
            }
        }
        lastDiagnosticsErrors = errors
        lastDiagnosticsWarnings = warnings
        editorView.markDiagnostics(diagMap)
        updateStatusBar()
    }

    private fun updateStatusBar() {
        val langName = tabManager.activeTab?.language?.displayName
            ?: LanguageRegistry.forFileName(tvActiveFile.text?.toString().orEmpty()).displayName
        tvStatusBar.text = "Line $currentLine, Col $currentCol • UTF-8 • $langName • $lastDiagnosticsErrors errors, $lastDiagnosticsWarnings warnings"
    }

    override fun onPause() {
        super.onPause()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(editorView.windowToken, 0)
    }

    override fun onDestroy() {
        buildRunner.release()
        treeExplorer.release()
        editorView.cleanup()
        super.onDestroy()
    }
}
