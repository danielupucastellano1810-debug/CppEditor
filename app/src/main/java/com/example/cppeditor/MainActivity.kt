package com.example.cppeditor

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.Settings
import android.text.Editable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.util.Base64
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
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
import androidx.appcompat.widget.AppCompatButton
import androidx.core.content.ContextCompat
import androidx.core.view.GravityCompat
import androidx.core.widget.ImageViewCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.cppeditor.QuickBarAdapter.QuickAction
import com.example.cppeditor.editor.BufferSearchEngine
import com.example.cppeditor.editor.SearchMatch
import com.example.cppeditor.language.DiagnosticSpan
import com.example.cppeditor.language.LanguageRegistry
import com.example.cppeditor.language.LanguageSupport
import java.io.File
import java.security.MessageDigest
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private companion object {
        private const val TERMUX_RUN_COMMAND_PERMISSION = "com.termux.permission.RUN_COMMAND"
        private const val SHARED_TERMUX_DIR = "/storage/emulated/0/BraceCode"
        private const val TERMUX_EXEC_BIN = "\$HOME/.cache/brace_app_out"
        private const val TERMUX_OBJ_CACHE_DIR = "\$HOME/.cache/brace_obj"

        private const val STATE_TABS_JSON = "state_tabs_json"
        private const val STATE_ACTIVE_TAB_INDEX = "state_active_tab_index"
        private const val STATE_TREE_URI = "state_tree_uri"
        private const val STATE_ROOT_DIR = "state_root_dir"
        private const val STATE_CONSOLE_TEXT = "state_console_text"
    }

    private enum class BuildProfile(val label: String, val flags: String) {
        FAST("Rápido", "-O0 -Wall"),
        STRICT("Estricto", "-O0 -Wall -Wextra")
    }

    private data class OpenTab(
        val key: String,
        val title: String,
        val uri: Uri?,
        var localFile: File?,
        var content: String,
        var modified: Boolean = false,
        var cursorPos: Int = 0,
        val language: LanguageSupport = LanguageRegistry.forFileName(title)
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
    private lateinit var explorerRecycler: RecyclerView
    private lateinit var treeExplorer: TreeExplorerController
    private lateinit var termuxBridge: TermuxBridge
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
    private val expandedDirs = HashSet<String>()

    private var currentBuildProfile: BuildProfile = BuildProfile.FAST
    private var currentLine = 1
    private var currentCol = 1
    private var lastDiagnosticsErrors = 0
    private var lastDiagnosticsWarnings = 0
    private var lastConsoleCommand: String? = null
    private var isCompiling = false
    private var suppressTabSync = false
    private var pendingTermuxAction: (() -> Unit)? = null

    private var searchBarView: View? = null
    private var searchCaseSensitive = false
    private var searchWholeWord = false
    private var searchMatches: List<SearchMatch> = emptyList()
    private var searchMatchIndex = -1

    private val mainHandler = Handler(Looper.getMainLooper())
    private var termuxPollRunnable: Runnable? = null
    private var statusClearRunnable: Runnable? = null
    private var isDestroyedActivity = false

    private val requestTermuxPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val action = pendingTermuxAction
            pendingTermuxAction = null
            if (granted) {
                action?.invoke()
            } else {
                appendConsole("error: Permiso $TERMUX_RUN_COMMAND_PERMISSION no concedido.\n")
                showTermuxPermissionSettingsDialog()
            }
        }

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
                currentRootDir = null
                activeFilePath = null
                saveTreeUriPref(uri)
                saveRootDirPref(null)

                emptyFolderState.visibility = View.GONE
                explorerScroll.visibility = View.GONE
                explorerRecycler.visibility = View.VISIBLE
                btnNewFile.alpha = 1f
                btnNewFolder.alpha = 1f
                treeExplorer.setRootTree(uri, openTabs.getOrNull(activeTabIndex)?.uri)
                updateConsoleProfileTitle(resolveSharedDirFromTreeUri(uri)?.absolutePath)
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

        explorerRecycler = RecyclerView(this).apply {
            layoutParams = explorerScroll.layoutParams
            visibility = View.GONE
        }
        (explorerScroll.parent as? ViewGroup)?.let { parent ->
            val idx = parent.indexOfChild(explorerScroll)
            if (idx >= 0) parent.addView(explorerRecycler, idx + 1)
        }

        treeExplorer = TreeExplorerController(
            context = this,
            recyclerView = explorerRecycler,
            onFolderSelected = { _, _ -> Unit },
            onFileClicked = { uri, displayName, _ ->
                openTreeFileByUri(uri, displayName)
                drawerLayout.closeDrawer(GravityCompat.START)
            },
            onEntryLongClick = { entry, isRoot, parentDocId ->
                showEntryContextMenu(entry, isRoot, parentDocId)
            }
        )

        termuxBridge = TermuxBridge(
            context = this,
            onLog = { line -> appendConsole(line) },
            onBusyChanged = { busy ->
                isCompiling = busy
                btnCompile.alpha = if (busy) 0.55f else 1f
            }
        )

        currentBuildProfile = loadBuildProfilePref()
        tvFontSize.text = String.format(Locale.US, "%.1fsp", editorView.getFontSizeSp())

        setupQuickBar()
        setupEditorCallbacks()
        setupButtons()
        setupBackHandler()

        currentTreeUri = savedInstanceState?.getString(STATE_TREE_URI)?.let(Uri::parse)
            ?: getSavedTreeUriPref()
        val savedRoot = savedInstanceState?.getString(STATE_ROOT_DIR)?.let(::File)
            ?: getSavedRootDirPref()
        if (currentTreeUri == null && savedRoot != null && savedRoot.exists() && savedRoot.isDirectory) {
            currentRootDir = savedRoot
            expandedDirs.add(savedRoot.absolutePath)
        }
        refreshExplorer()
        updateConsoleProfileTitle()

        val restored = restoreTabsFromInstanceState(savedInstanceState)
        if (!restored) {
            val initialCode = "#include <iostream>\n\nint main() {\n    std::cout << \"Hello Brace Code Black\" << std::endl;\n    return 0;\n}\n"
            openVirtualTab("main.cpp", initialCode)
        }

        val savedConsole = savedInstanceState?.getString(STATE_CONSOLE_TEXT)
        if (!savedConsole.isNullOrEmpty()) {
            tvConsoleOutput.text = ""
            appendConsole(savedConsole)
        }

        refreshEditorHighlightingAndDiagnostics()

        refreshTermuxStatus()
        startTermuxPolling()
        updateStatusBar()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        syncActiveTabState()
        super.onSaveInstanceState(outState)
        outState.putString(STATE_TABS_JSON, serializeTabsToJson())
        outState.putInt(STATE_ACTIVE_TAB_INDEX, activeTabIndex)
        outState.putString(STATE_TREE_URI, currentTreeUri?.toString())
        outState.putString(STATE_ROOT_DIR, currentRootDir?.absolutePath)
        outState.putString(STATE_CONSOLE_TEXT, tvConsoleOutput.text?.toString().orEmpty())
    }

    private fun syncActiveTabState() {
        if (activeTabIndex in openTabs.indices) {
            val tab = openTabs[activeTabIndex]
            tab.content = editorView.text?.toString() ?: tab.content
            tab.cursorPos = editorView.selectionStart.coerceAtLeast(0)
        }
    }

    private fun serializeTabsToJson(): String {
        val arr = org.json.JSONArray()
        for (tab in openTabs) {
            val obj = org.json.JSONObject().apply {
                put("key", tab.key)
                put("title", tab.title)
                put("uri", tab.uri?.toString() ?: "")
                put("localFile", tab.localFile?.absolutePath ?: "")
                put("content", tab.content)
                put("modified", tab.modified)
                put("cursorPos", tab.cursorPos)
            }
            arr.put(obj)
        }
        return arr.toString()
    }

    private fun restoreTabsFromInstanceState(savedInstanceState: Bundle?): Boolean {
        val rawJson = savedInstanceState?.getString(STATE_TABS_JSON) ?: return false
        val arr = runCatching { org.json.JSONArray(rawJson) }.getOrNull() ?: return false
        if (arr.length() == 0) return false

        openTabs.clear()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val title = obj.optString("title", "main.cpp")
            val key = obj.optString("key", "virtual:$title")
            val uriStr = obj.optString("uri", "")
            val fileStr = obj.optString("localFile", "")
            val content = obj.optString("content", "")
            val modified = obj.optBoolean("modified", false)
            val cursorPos = obj.optInt("cursorPos", 0)

            openTabs.add(
                OpenTab(
                    key = key,
                    title = title,
                    uri = uriStr.takeIf { it.isNotBlank() }?.let(Uri::parse),
                    localFile = fileStr.takeIf { it.isNotBlank() }?.let(::File),
                    content = content,
                    modified = modified,
                    cursorPos = cursorPos
                )
            )
        }
        if (openTabs.isEmpty()) return false

        val targetIndex = savedInstanceState.getInt(STATE_ACTIVE_TAB_INDEX, 0)
            .coerceIn(0, openTabs.lastIndex)
        activeTabIndex = -1
        switchToTab(targetIndex)
        return true
    }

    private fun refreshEditorHighlightingAndDiagnostics() {
        runLocalDiagnostics()
        editorView.post {
            val currentText = editorView.text
            if (currentText != null && currentText.isNotEmpty()) {
                val lang = openTabs.getOrNull(activeTabIndex)?.language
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

    private fun resolveRenameIconRes(): Int {
        val pencilId = resources.getIdentifier("ic_rename_pencil", "drawable", packageName)
        return if (pencilId != 0) pencilId else R.drawable.ic_rename_var
    }

    private fun applyPressFeedback(view: View) {
        view.isClickable = true
        if (view.foreground == null) {
            val attrs = intArrayOf(android.R.attr.selectableItemBackgroundBorderless)
            val typedArray = obtainStyledAttributes(attrs)
            val ripple = typedArray.getDrawable(0)
            typedArray.recycle()
            if (ripple != null) {
                view.foreground = ripple
            }
        }
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().scaleX(0.94f).scaleY(0.94f).setDuration(70).start()
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                }
                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(110).start()
                }
            }
            false
        }
    }

    private fun showStyledDialog(
        title: String,
        iconRes: Int? = null,
        message: String? = null,
        contentView: View? = null,
        positiveText: String = "Aceptar",
        positiveIsPrimary: Boolean = true,
        negativeText: String? = "Cancelar",
        onPositive: (() -> Unit)? = null
    ) {
        val d = resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_dialog_surface)
            setPadding(dp(20f), dp(18f), dp(20f), dp(16f))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val tvTitle = TextView(this).apply {
            text = title
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
        }
        header.addView(tvTitle)

        if (iconRes != null) {
            val ivIcon = ImageView(this).apply {
                setImageResource(iconRes)
                ImageViewCompat.setImageTintList(
                    this,
                    ColorStateList.valueOf(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
                )
                layoutParams = LinearLayout.LayoutParams(dp(18f), dp(18f)).apply {
                    marginStart = dp(8f)
                }
            }
            header.addView(ivIcon)
        }
        root.addView(header)

        if (!message.isNullOrBlank()) {
            val tvMsg = TextView(this).apply {
                text = message
                textSize = 13.5f
                setLineSpacing(0f, 1.25f)
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10f) }
            }
            root.addView(tvMsg)
        }

        if (contentView != null) {
            val container = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(12f) }
            }
            container.addView(contentView)
            root.addView(container)
        }

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(18f) }
        }

        val dialog = AlertDialog.Builder(this).setView(root).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        if (negativeText != null) {
            val btnNeg = AppCompatButton(this).apply {
                text = negativeText
                textSize = 13f
                isAllCaps = false
                background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_btn_settings)
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
                setPadding(dp(16f), 0, dp(16f), 0)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40f)).apply {
                    marginEnd = dp(10f)
                }
                applyPressFeedback(this)
                setOnClickListener { dialog.dismiss() }
            }
            actions.addView(btnNeg)
        }

        val btnPos = AppCompatButton(this).apply {
            text = positiveText
            textSize = 13f
            isAllCaps = false
            setTypeface(typeface, Typeface.BOLD)
            background = ContextCompat.getDrawable(
                this@MainActivity,
                if (positiveIsPrimary) R.drawable.bg_btn_primary else R.drawable.bg_btn_settings
            )
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
            setPadding(dp(18f), 0, dp(18f), 0)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40f))
            applyPressFeedback(this)
            setOnClickListener {
                onPositive?.invoke()
                dialog.dismiss()
            }
        }
        actions.addView(btnPos)

        root.addView(actions)
        dialog.show()
    }

    private fun makeDialogInput(
        text: String = "",
        hint: String = "",
        enabled: Boolean = true
    ): EditText {
        val d = resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()
        return EditText(this).apply {
            setText(text)
            this.hint = hint
            isEnabled = enabled
            isFocusable = enabled
            isFocusableInTouchMode = enabled
            setSingleLine(true)
            textSize = 14f
            background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_dialog_input)
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            setTextColor(
                ContextCompat.getColor(
                    this@MainActivity,
                    if (enabled) R.color.text_primary else R.color.text_secondary
                )
            )
            setHintTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_muted))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
    }

    private fun md5Hex(input: String): String {
        val digest = MessageDigest.getInstance("MD5")
            .digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun loadBuildProfilePref(): BuildProfile {
        val saved = getSharedPreferences("cpp_editor_prefs", Context.MODE_PRIVATE)
            .getString("build_profile", BuildProfile.FAST.name)
        return runCatching { BuildProfile.valueOf(saved ?: BuildProfile.FAST.name) }
            .getOrDefault(BuildProfile.FAST)
    }

    private fun saveBuildProfilePref(profile: BuildProfile) {
        getSharedPreferences("cpp_editor_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("build_profile", profile.name)
            .apply()
    }

    private fun toggleBuildProfile() {
        currentBuildProfile = if (currentBuildProfile == BuildProfile.FAST) {
            BuildProfile.STRICT
        } else {
            BuildProfile.FAST
        }
        saveBuildProfilePref(currentBuildProfile)
        updateConsoleProfileTitle()
        Toast.makeText(
            this,
            "Perfil: ${currentBuildProfile.label} (${currentBuildProfile.flags})",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun updateConsoleProfileTitle(workDir: String? = null) {
        val dir = workDir
            ?: resolveSharedDirFromTreeUri(currentTreeUri)?.absolutePath
            ?: currentRootDir?.absolutePath
            ?: SHARED_TERMUX_DIR
        tvConsoleTabTitle.text = "termux [${currentBuildProfile.label}]: $dir $"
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
            QuickAction("RIGHT", "→"),
            QuickAction("UNDO", "↶"),
            QuickAction("REDO", "↷"),
            QuickAction("DUP", "⧉"),
            QuickAction("UP", "↑"),
            QuickAction("DOWN", "↓"),
            QuickAction("BRACE", "{}"),
            QuickAction("PAREN", "()"),
            QuickAction("BRACKET", "[]"),
            QuickAction("QUOTE", "\"\""),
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
                "BRACE" -> insertPairOrSnippet(snippetId = "brace", open = "{", close = "}")
                "PAREN" -> insertPairOrSnippet(snippetId = "paren", open = "(", close = ")")
                "BRACKET" -> insertPairOrSnippet(snippetId = "bracket", open = "[", close = "]")
                "QUOTE" -> insertPairOrSnippet(snippetId = "quote", open = "\"", close = "\"")
                "RENAME" -> {
                    val initial = editorView.getSelectedOrIdentifierAtCursor().orEmpty()
                    showRenameSymbolDialog(initial)
                }
            }
            refreshEditorHighlightingAndDiagnostics()
        }
    }

    private fun insertPairOrSnippet(snippetId: String, open: String, close: String) {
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
        val btnLeftDrawer = findViewById<ImageButton>(R.id.btnLeftDrawer)
        val btnRightDrawer = findViewById<ImageButton>(R.id.btnRightDrawer)
        val btnSearchTop = findViewById<ImageButton>(R.id.btnSearchTop)
        val btnSave = findViewById<Button>(R.id.btnSave)
        val btnOpen = findViewById<Button>(R.id.btnOpen)
        val btnInstallTermux = findViewById<Button>(R.id.btnInstallTermux)
        val btnClearConsole = findViewById<Button>(R.id.btnClearConsole)
        val btnCopyConsole = findViewById<Button>(R.id.btnCopyConsole)
        val btnFontMinus = findViewById<Button>(R.id.btnFontMinus)
        val btnFontPlus = findViewById<Button>(R.id.btnFontPlus)

        listOf<View>(
            btnLeftDrawer,
            btnRightDrawer,
            btnSearchTop,
            btnSave,
            btnCompile,
            btnNewTabFile,
            btnOpen,
            btnNewFile,
            btnNewFolder,
            btnExplorerSettings,
            btnCloseFolder,
            btnInstallTermux,
            btnClearConsole,
            btnCopyConsole,
            btnFontMinus,
            btnFontPlus
        ).forEach(::applyPressFeedback)

        btnLeftDrawer.setOnClickListener { drawerLayout.openDrawer(GravityCompat.START) }
        btnRightDrawer.setOnClickListener {
            refreshTermuxStatus()
            drawerLayout.openDrawer(GravityCompat.END)
        }
        tvConsoleTabTitle.setOnLongClickListener {
            toggleBuildProfile()
            true
        }
        btnSearchTop.setOnClickListener { toggleSearchBar() }
        btnSave.setOnClickListener { saveActiveTab() }
        btnCompile.setOnClickListener { compileActiveProject() }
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

        btnCloseFolder.setOnClickListener {
            currentTreeUri = null
            currentRootDir = null
            expandedDirs.clear()
            saveTreeUriPref(null)
            saveRootDirPref(null)
            treeExplorer.setRootTree(null)
            refreshExplorer()
            updateConsoleProfileTitle(SHARED_TERMUX_DIR)
        }

        btnInstallTermux.setOnClickListener { openTermuxInstallPage() }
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
                    searchBarView?.visibility == View.VISIBLE -> {
                        searchBarView?.visibility = View.GONE
                        editorView.dismissAutocomplete()
                        editorView.clearSearchHighlights()
                    }
                    else -> finish()
                }
            }
        })
    }

    private fun toggleSearchBar() {
        val existing = searchBarView
        if (existing != null) {
            val show = existing.visibility != View.VISIBLE
            existing.visibility = if (show) View.VISIBLE else View.GONE
            if (!show) {
                editorView.dismissAutocomplete()
                editorView.clearSearchHighlights()
            } else {
                editorView.setSearchHighlights(searchMatches, searchMatchIndex)
            }
            return
        }

        val parent = editorView.parent as? ViewGroup ?: return
        val editorIndex = parent.indexOfChild(editorView)
        if (editorIndex < 0) return

        val d = resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()
        val secondaryTint = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.text_secondary))

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF181C22.toInt())
            setPadding(dp(8f), dp(6f), dp(8f), dp(6f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val rowFind = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(36f))
        }

        val findBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.bg_search_input)
            setPadding(dp(10f), 0, dp(8f), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        }

        val ivFindIcon = ImageView(this).apply {
            setImageResource(R.drawable.ic_search)
            ImageViewCompat.setImageTintList(this, secondaryTint)
            alpha = 0.85f
            layoutParams = LinearLayout.LayoutParams(dp(16f), dp(16f)).apply { marginEnd = dp(8f) }
        }

        val etFind = EditText(this).apply {
            hint = "Buscar..."
            textSize = 13f
            background = null
            setPadding(0, 0, 0, 0)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
            setHintTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_muted))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setSingleLine(true)
        }

        val tvCount = TextView(this).apply {
            text = "0/0"
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
            setPadding(dp(6f), 0, 0, 0)
        }

        findBox.addView(ivFindIcon)
        findBox.addView(etFind)
        findBox.addView(tvCount)

        fun makeActionButton(contentDesc: String): ImageButton = ImageButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(34f), dp(34f)).apply { marginStart = dp(6f) }
            background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_btn_icon)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            ImageViewCompat.setImageTintList(this, secondaryTint)
            this.contentDescription = contentDesc
            applyPressFeedback(this)
        }

        val btnCase = AppCompatButton(this).apply {
            text = "Aa"
            textSize = 11.5f
            isAllCaps = false
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(9f), 0, dp(9f), 0)
            background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_btn_settings)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
            alpha = 0.6f
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34f)).apply {
                marginStart = dp(6f)
            }
            applyPressFeedback(this)
        }

        val btnPrev = makeActionButton("Coincidencia anterior").apply {
            setImageResource(R.drawable.ic_chevron_down)
            rotation = 180f
        }
        val btnNext = makeActionButton("Siguiente coincidencia").apply {
            setImageResource(R.drawable.ic_chevron_down)
        }
        val btnClose = TextView(this).apply {
            text = "×"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
            background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_btn_icon)
            layoutParams = LinearLayout.LayoutParams(dp(34f), dp(34f)).apply { marginStart = dp(6f) }
            applyPressFeedback(this)
        }

        rowFind.addView(findBox)
        rowFind.addView(btnCase)
        rowFind.addView(btnPrev)
        rowFind.addView(btnNext)
        rowFind.addView(btnClose)

        val rowReplace = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(36f)).apply {
                topMargin = dp(6f)
            }
        }

        val etReplace = EditText(this).apply {
            hint = "Reemplazar con..."
            textSize = 13f
            setBackgroundResource(R.drawable.bg_search_input)
            setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
            setHintTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_muted))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            setSingleLine(true)
        }

        fun makeReplaceButton(label: String): AppCompatButton = AppCompatButton(this).apply {
            text = label
            textSize = 11.5f
            isAllCaps = false
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(11f), 0, dp(11f), 0)
            background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_btn_settings)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34f)).apply {
                marginStart = dp(6f)
            }
            applyPressFeedback(this)
        }

        val btnReplaceOne = makeReplaceButton("Reemplazar")
        val btnReplaceAll = makeReplaceButton("Todo")

        rowReplace.addView(etReplace)
        rowReplace.addView(btnReplaceOne)
        rowReplace.addView(btnReplaceAll)

        bar.addView(rowFind)
        bar.addView(rowReplace)

        fun refreshMatches(scrollToCurrent: Boolean) {
            val query = etFind.text?.toString().orEmpty()
            val text = editorView.text?.toString().orEmpty()
            searchMatches = BufferSearchEngine.findMatches(
                text = text,
                query = query,
                caseSensitive = searchCaseSensitive,
                wholeWord = searchWholeWord
            )
            searchMatchIndex = if (searchMatches.isEmpty()) {
                -1
            } else {
                BufferSearchEngine.indexClosestToCursor(
                    searchMatches,
                    editorView.selectionStart.coerceAtLeast(0)
                )
            }
            tvCount.text = if (searchMatches.isEmpty()) "0/0" else "${searchMatchIndex + 1}/${searchMatches.size}"
            editorView.setSearchHighlights(searchMatches, searchMatchIndex)

            if (scrollToCurrent && searchMatchIndex in searchMatches.indices) {
                val m = searchMatches[searchMatchIndex]
                editorView.dismissAutocomplete()
                editorView.scrollToOffsetPreview(m.start)
            }
        }

        etFind.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = refreshMatches(scrollToCurrent = false)
        })

        btnCase.setOnClickListener {
            searchCaseSensitive = !searchCaseSensitive
            btnCase.alpha = if (searchCaseSensitive) 1f else 0.6f
            refreshMatches(scrollToCurrent = false)
        }

        btnPrev.setOnClickListener {
            if (searchMatches.isEmpty()) refreshMatches(scrollToCurrent = false)
            if (searchMatches.isNotEmpty()) {
                searchMatchIndex = BufferSearchEngine.previousIndex(searchMatchIndex, searchMatches.size)
                tvCount.text = "${searchMatchIndex + 1}/${searchMatches.size}"
                val m = searchMatches[searchMatchIndex]
                editorView.setSearchHighlights(searchMatches, searchMatchIndex)
                editorView.dismissAutocomplete()
                editorView.scrollToOffsetPreview(m.start)
            }
        }

        btnNext.setOnClickListener {
            if (searchMatches.isEmpty()) refreshMatches(scrollToCurrent = false)
            if (searchMatches.isNotEmpty()) {
                searchMatchIndex = BufferSearchEngine.nextIndex(searchMatchIndex, searchMatches.size)
                tvCount.text = "${searchMatchIndex + 1}/${searchMatches.size}"
                val m = searchMatches[searchMatchIndex]
                editorView.setSearchHighlights(searchMatches, searchMatchIndex)
                editorView.dismissAutocomplete()
                editorView.scrollToOffsetPreview(m.start)
            }
        }

        btnReplaceOne.setOnClickListener {
            val query = etFind.text?.toString().orEmpty()
            if (query.isEmpty()) return@setOnClickListener
            if (searchMatches.isEmpty()) refreshMatches(scrollToCurrent = false)
            val currentMatch = searchMatches.getOrNull(searchMatchIndex) ?: return@setOnClickListener
            val replacement = etReplace.text?.toString().orEmpty()
            editorView.replaceRangeAtomic(currentMatch.start, currentMatch.end, replacement)
            refreshMatches(scrollToCurrent = false)
        }

        btnReplaceAll.setOnClickListener {
            val query = etFind.text?.toString().orEmpty()
            if (query.isEmpty()) return@setOnClickListener
            val replacement = etReplace.text?.toString().orEmpty()
            val count = editorView.replaceAllMatches(
                query = query,
                replacement = replacement,
                caseSensitive = searchCaseSensitive,
                wholeWord = searchWholeWord
            )
            Toast.makeText(this, "Reemplazos: $count", Toast.LENGTH_SHORT).show()
            refreshMatches(scrollToCurrent = false)
        }

        btnClose.setOnClickListener {
            bar.visibility = View.GONE
            editorView.dismissAutocomplete()
            editorView.clearSearchHighlights()
        }

        parent.addView(bar, editorIndex)
        searchBarView = bar
        etFind.requestFocus()
    }

    private fun ensureTermuxPermission(onGranted: () -> Unit) {
        val granted = ContextCompat.checkSelfPermission(
            this,
            TERMUX_RUN_COMMAND_PERMISSION
        ) == PackageManager.PERMISSION_GRANTED

        if (granted) {
            onGranted()
            return
        }

        pendingTermuxAction = onGranted
        requestTermuxPermissionLauncher.launch(TERMUX_RUN_COMMAND_PERMISSION)
    }

    private fun showTermuxPermissionSettingsDialog() {
        showStyledDialog(
            title = "Permiso de Termux requerido",
            iconRes = R.drawable.ic_terminal,
            message = "Activa el permiso de Termux en Ajustes de la app y asegúrate de tener " +
                "allow-external-apps = true en ~/.termux/termux.properties.",
            positiveText = "Abrir ajustes",
            negativeText = "Cancelar",
            onPositive = {
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.fromParts("package", packageName, null)
                }
                startActivity(intent)
            }
        )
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

    private fun openTreeFileByUri(uri: Uri, displayName: String) {
        val key = "tree:$uri"
        val existingIdx = openTabs.indexOfFirst { it.key == key }
        if (existingIdx != -1) {
            switchToTab(existingIdx)
            return
        }
        val content = runCatching {
            contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
        }.getOrDefault("")

        val tab = OpenTab(
            key = key,
            title = displayName,
            uri = uri,
            localFile = null,
            content = content,
            modified = false,
            cursorPos = 0
        )
        openTabs.add(tab)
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

        editorView.clearSearchHighlights()
        searchMatches = emptyList()
        searchMatchIndex = -1

        suppressTabSync = true
        try {
            editorView.setLanguageSupport(tab.language)
            editorView.setTextSilently(tab.content)
            editorView.resetUndoHistory()
            editorView.setSelection(tab.cursorPos.coerceIn(0, tab.content.length))
        } finally {
            suppressTabSync = false
        }

        activeFilePath = tab.localFile?.absolutePath
        tvActiveFile.text = tab.title
        ivActiveFileIcon.setImageResource(resolveLanguageIconRes(tab.title, tab.language))
        tvModifiedIndicator.visibility = if (tab.modified) View.VISIBLE else View.INVISIBLE

        refreshTabs()
        if (currentTreeUri != null) {
            treeExplorer.setActiveFileUri(tab.uri)
        } else if (currentRootDir != null) {
            refreshExplorer()
        }
        refreshEditorHighlightingAndDiagnostics()
        updateStatusBar()
    }

    private fun closeTab(index: Int) {
        if (index !in openTabs.indices) return
        val tab = openTabs[index]
        if (tab.modified) {
            showStyledDialog(
                title = "Cambios sin guardar",
                message = "¿Cerrar ${tab.title} sin guardar?",
                positiveText = "Cerrar",
                positiveIsPrimary = false,
                negativeText = "Cancelar",
                onPositive = { performCloseTab(index) }
            )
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

    private fun closeTabsMatchingUriPrefix(uriStr: String) {
        val indicesToRemove = openTabs.mapIndexedNotNull { idx, tab ->
            val tUri = tab.uri?.toString() ?: return@mapIndexedNotNull null
            if (tUri == uriStr || tUri.startsWith("$uriStr/")) idx else null
        }.sortedDescending()

        if (indicesToRemove.isEmpty()) return

        for (idx in indicesToRemove) {
            openTabs.removeAt(idx)
        }

        if (openTabs.isEmpty()) {
            activeTabIndex = -1
            openVirtualTab("main.cpp", "")
            return
        }
        val nextIndex = activeTabIndex.coerceIn(0, openTabs.lastIndex)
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
                    if (!isActive) bottomMargin = (1 * density).toInt()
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
                setImageResource(resolveLanguageIconRes(tab.title, tab.language))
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
            if (currentRootDir != null) refreshExplorer()
            Toast.makeText(this, "Guardado: ${target.name}", Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(this, "Error al guardar", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showEntryContextMenu(
        entry: TreeExplorerController.Entry,
        isRoot: Boolean,
        parentDocId: String?
    ) {
        val options = when {
            entry.isDirectory && isRoot -> arrayOf("Nuevo archivo", "Nueva carpeta")
            entry.isDirectory -> arrayOf("Nuevo archivo", "Nueva carpeta", "Renombrar", "Borrar")
            else -> arrayOf("Renombrar", "Borrar")
        }

        val d = resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_dialog_surface)
            setPadding(dp(12f), dp(14f), dp(12f), dp(12f))
        }

        val tvTitle = TextView(this).apply {
            text = entry.name
            textSize = 16f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
            setPadding(dp(8f), 0, dp(8f), dp(10f))
        }
        root.addView(tvTitle)

        val dialog = AlertDialog.Builder(this).setView(root).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        for (option in options) {
            val row = AppCompatButton(this).apply {
                text = option
                textSize = 13.5f
                isAllCaps = false
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_btn_settings)
                setTextColor(
                    ContextCompat.getColor(
                        this@MainActivity,
                        if (option == "Borrar") R.color.text_primary else R.color.text_primary
                    )
                )
                setPadding(dp(14f), 0, dp(14f), 0)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(42f)
                ).apply { topMargin = dp(6f) }
                applyPressFeedback(this)
                setOnClickListener {
                    dialog.dismiss()
                    when (option) {
                        "Nuevo archivo" -> showCreateFileDialog(targetDocId = entry.docId)
                        "Nueva carpeta" -> showCreateFolderDialog(targetDocId = entry.docId)
                        "Renombrar" -> showRenameEntryDialog(entry, parentDocId)
                        "Borrar" -> confirmDeleteEntry(entry, isRoot, parentDocId)
                    }
                }
            }
            root.addView(row)
        }
        dialog.show()
    }

    private fun initialTemplateForName(fileName: String): String {
        val lower = fileName.lowercase(Locale.ROOT)
        return when {
            lower.endsWith(".h") || lower.endsWith(".hpp") -> "#pragma once\n\n"
            lower.endsWith(".cpp") || lower.endsWith(".cc") || lower.endsWith(".cxx") -> "#include <iostream>\n\n"
            lower.endsWith(".py") -> "#!/usr/bin/env python3\n\n"
            else -> ""
        }
    }

    private fun showCreateFileDialog(targetDocId: String?) {
        val input = makeDialogInput(hint = "Ej: main.cpp, script.py o nota")
        showStyledDialog(
            title = "Nuevo archivo",
            iconRes = R.drawable.ic_new_file,
            contentView = input,
            positiveText = "Crear",
            negativeText = "Cancelar",
            onPositive = {
                val fileName = input.text?.toString()?.trim().orEmpty()
                if (fileName.isEmpty()) return@showStyledDialog
                val initial = initialTemplateForName(fileName)

                val treeUri = currentTreeUri
                if (treeUri != null) {
                    val parentDocId = targetDocId
                        ?: treeExplorer.rootDocumentId()
                        ?: runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
                        ?: return@showStyledDialog
                    val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
                    val createdUri = runCatching {
                        DocumentsContract.createDocument(
                            contentResolver,
                            parentUri,
                            "application/octet-stream",
                            fileName
                        )
                    }.getOrNull()

                    if (createdUri != null) {
                        if (initial.isNotEmpty()) {
                            runCatching {
                                contentResolver.openOutputStream(createdUri, "wt")?.bufferedWriter()?.use {
                                    it.write(initial)
                                }
                            }
                        }
                        treeExplorer.expandAndInvalidate(parentDocId)
                        openTreeFileByUri(createdUri, fileName)
                    } else {
                        Toast.makeText(this, "No se pudo crear el archivo", Toast.LENGTH_SHORT).show()
                    }
                    return@showStyledDialog
                }

                val dir = (currentRootDir ?: File(filesDir, "workspace")).apply { mkdirs() }
                val file = File(dir, fileName)
                if (!file.exists()) file.writeText(initial)
                openLocalFileTab(file)
                refreshExplorer()
            }
        )
        input.requestFocus()
    }

    private fun showCreateFolderDialog(targetDocId: String?) {
        val input = makeDialogInput(hint = "src")
        showStyledDialog(
            title = "Nueva carpeta",
            iconRes = R.drawable.ic_new_folder,
            contentView = input,
            positiveText = "Crear",
            negativeText = "Cancelar",
            onPositive = {
                val name = input.text?.toString()?.trim().orEmpty()
                if (name.isEmpty()) return@showStyledDialog

                val treeUri = currentTreeUri
                if (treeUri != null) {
                    val parentDocId = targetDocId
                        ?: treeExplorer.rootDocumentId()
                        ?: runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
                        ?: return@showStyledDialog
                    val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
                    val createdDirUri = runCatching {
                        DocumentsContract.createDocument(
                            contentResolver,
                            parentUri,
                            DocumentsContract.Document.MIME_TYPE_DIR,
                            name
                        )
                    }.getOrNull()

                    if (createdDirUri != null) {
                        treeExplorer.expandAndInvalidate(parentDocId)
                    } else {
                        Toast.makeText(this, "No se pudo crear la carpeta", Toast.LENGTH_SHORT).show()
                    }
                    return@showStyledDialog
                }

                val root = (currentRootDir ?: File(filesDir, "workspace")).apply { mkdirs() }
                val newDir = File(root, name).apply { mkdirs() }
                expandedDirs.add(root.absolutePath)
                expandedDirs.add(newDir.absolutePath)
                refreshExplorer()
            }
        )
        input.requestFocus()
    }

    private fun showRenameEntryDialog(
        entry: TreeExplorerController.Entry,
        parentDocId: String?
    ) {
        val input = makeDialogInput(text = entry.name, hint = "Nuevo nombre...")
        input.setSelection(entry.name.length)
        showStyledDialog(
            title = "Renombrar",
            iconRes = resolveRenameIconRes(),
            contentView = input,
            positiveText = "Renombrar",
            negativeText = "Cancelar",
            onPositive = {
                val newName = input.text?.toString()?.trim().orEmpty()
                if (newName.isEmpty() || newName == entry.name) return@showStyledDialog

                val renamedUri = runCatching {
                    DocumentsContract.renameDocument(contentResolver, entry.uri, newName)
                }.getOrNull()

                if (renamedUri != null) {
                    val oldKey = "tree:${entry.uri}"
                    val tabIdx = openTabs.indexOfFirst { it.key == oldKey }
                    if (tabIdx != -1) {
                        val tab = openTabs[tabIdx]
                        openTabs[tabIdx] = tab.copy(
                            key = "tree:$renamedUri",
                            title = newName,
                            uri = renamedUri,
                            language = LanguageRegistry.forFileName(newName)
                        )
                        if (tabIdx == activeTabIndex) {
                            tvActiveFile.text = newName
                            editorView.setLanguageSupport(openTabs[tabIdx].language)
                            ivActiveFileIcon.setImageResource(
                                resolveLanguageIconRes(newName, openTabs[tabIdx].language)
                            )
                        }
                        refreshTabs()
                    }
                    treeExplorer.invalidate(parentDocId ?: treeExplorer.rootDocumentId(), reloadIfExpanded = true)
                    Toast.makeText(this, "Renombrado a $newName", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "No se pudo renombrar", Toast.LENGTH_SHORT).show()
                }
            }
        )
        input.requestFocus()
    }

    private fun confirmDeleteEntry(
        entry: TreeExplorerController.Entry,
        isRoot: Boolean,
        parentDocId: String?
    ) {
        if (isRoot) return
        val kind = if (entry.isDirectory) "la carpeta" else "el archivo"
        showStyledDialog(
            title = "Borrar",
            message = "¿Borrar $kind \"${entry.name}\"?",
            positiveText = "Borrar",
            positiveIsPrimary = false,
            negativeText = "Cancelar",
            onPositive = {
                val deleted = runCatching {
                    DocumentsContract.deleteDocument(contentResolver, entry.uri)
                }.getOrDefault(false)

                if (deleted) {
                    closeTabsMatchingUriPrefix(entry.uri.toString())
                    treeExplorer.evictAfterDelete(entry.docId, parentDocId)
                    Toast.makeText(this, "Borrado: ${entry.name}", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "No se pudo borrar", Toast.LENGTH_SHORT).show()
                }
            }
        )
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
            treeExplorer.setRootTree(treeUri, openTabs.getOrNull(activeTabIndex)?.uri)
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
        val rowHeightPx = (34 * density).toInt()

        val rowFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, rowHeightPx)
            setBackgroundResource(if (isSelected) R.drawable.bg_explorer_item_selected else 0)
        }

        val guideColor = ContextCompat.getColor(this, R.color.tree_guide)
        val guideWidthPx = (1 * density).toInt().coerceAtLeast(1)
        for (i in 0 until depth) {
            val guideX = ((baseStartDp + i * stepDp + chevronSizeDp / 2) * density).toInt()
            val guideLine = View(this).apply {
                setBackgroundColor(guideColor)
                layoutParams = FrameLayout.LayoutParams(guideWidthPx, ViewGroup.LayoutParams.MATCH_PARENT).apply {
                    marginStart = guideX
                }
            }
            rowFrame.addView(guideLine)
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
            val sizeDp = if (isDir) 17 else 15
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams((sizeDp * density).toInt(), (sizeDp * density).toInt()).apply {
                marginStart = (3 * density).toInt()
            }
        }

        val label = TextView(this).apply {
            text = if (isRoot) file.name.uppercase(Locale.getDefault()) else file.name
            textSize = 12.5f
            maxLines = 1
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
            setTypeface(typeface, if (isRoot || isSelected) Typeface.BOLD else Typeface.NORMAL)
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
            children.forEach { child -> addExplorerNode(child, depth = depth + 1, isRoot = false) }
        }
    }

    private fun showRenameSymbolDialog(initialName: String) {
        val d = resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()

        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val lblCurrent = TextView(this).apply {
            text = "Nombre actual: ${initialName.ifEmpty { "-" }}"
            textSize = 12.5f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6f)
            }
        }
        val etCurrent = makeDialogInput(text = initialName, enabled = false).apply { alpha = 0.85f }

        val lblNew = TextView(this).apply {
            text = "Nuevo nombre:"
            textSize = 12.5f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(14f)
                bottomMargin = dp(6f)
            }
        }
        val etNew = makeDialogInput(hint = "Nuevo nombre...", enabled = true)

        box.addView(lblCurrent)
        box.addView(etCurrent)
        box.addView(lblNew)
        box.addView(etNew)

        showStyledDialog(
            title = "Renombrar símbolo",
            iconRes = resolveRenameIconRes(),
            contentView = box,
            positiveText = "Renombrar",
            negativeText = "Cancelar",
            onPositive = {
                val newName = etNew.text?.toString()?.trim().orEmpty()
                if (initialName.isNotEmpty() && newName.isNotEmpty() && initialName != newName) {
                    val count = editorView.renameSymbol(initialName, newName)
                    if (count >= 0) {
                        Toast.makeText(this, "Reemplazos: $count", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        )
        etNew.requestFocus()
    }

    private fun runLocalDiagnostics() {
        val tab = openTabs.getOrNull(activeTabIndex)
        val lang = tab?.language ?: LanguageRegistry.forFileName(tvActiveFile.text?.toString().orEmpty())
        val content = editorView.text?.toString().orEmpty()
        val spans = lang.diagnostics.analyze(content)

        val diagMap = HashMap<Int, Int>()
        var errors = 0
        var warnings = 0

        for (span in spans) {
            when (span.severity) {
                DiagnosticSpan.Severity.ERROR -> {
                    diagMap[span.line] = 0xEF4444
                    errors++
                }
                DiagnosticSpan.Severity.WARNING -> {
                    diagMap.putIfAbsent(span.line, 0xF59E0B)
                    warnings++
                }
            }
        }

        lastDiagnosticsErrors = errors
        lastDiagnosticsWarnings = warnings
        editorView.markDiagnostics(diagMap)
        updateStatusBar()
    }

    private fun resolveSharedDirFromTreeUri(treeUri: Uri?): File? {
        if (treeUri == null) return null
        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return null
        return resolveStoragePathFromDocId(docId)
    }

    private fun resolveSharedDirFromDocumentUri(docUri: Uri?): File? {
        if (docUri == null) return null
        val docId = runCatching { DocumentsContract.getDocumentId(docUri) }.getOrNull() ?: return null
        val resolved = resolveStoragePathFromDocId(docId) ?: return null
        return if (resolved.isDirectory) resolved else resolved.parentFile
    }

    private fun resolveStoragePathFromDocId(docId: String): File? {
        val parts = docId.split(":", limit = 2)
        if (parts.size != 2) return null
        val volume = parts[0]
        val relPath = parts[1].trim('/')

        val baseDir = when {
            volume.equals("primary", ignoreCase = true) -> File("/storage/emulated/0")
            volume.isNotBlank() -> File("/storage/$volume")
            else -> return null
        }
        return if (relPath.isEmpty()) baseDir else File(baseDir, relPath)
    }

    private fun isPrivateAppDirectory(path: String): Boolean {
        return path.startsWith("/data/user/0/$packageName") ||
            path.startsWith("/data/data/$packageName")
    }

    private fun countCppFiles(dir: File?): Int {
        if (dir == null || !dir.exists() || !dir.isDirectory) return 0
        var count = 0
        val stack = ArrayDeque<File>()
        stack.add(dir)
        while (stack.isNotEmpty()) {
            val current = stack.removeFirst()
            val children = current.listFiles() ?: continue
            for (child in children) {
                if (child.name.startsWith(".") || child.name == "\$HOME") continue
                if (child.isDirectory) {
                    stack.add(child)
                } else if (child.extension.equals("cpp", ignoreCase = true)) {
                    count++
                    if (count > 1) return count
                }
            }
        }
        return count
    }

    private fun compileActiveProject() {
        if (isCompiling || termuxBridge.isBusy()) return

        val activeTab = openTabs.getOrNull(activeTabIndex)
        if (activeTab?.modified == true) saveActiveTab()

        val privateBase = File(filesDir, "workspace")

        val candidateDir: File? = when {
            activeTab?.localFile != null -> activeTab.localFile?.parentFile
            activeTab?.uri != null -> resolveSharedDirFromDocumentUri(activeTab.uri)
                ?: resolveSharedDirFromTreeUri(currentTreeUri)
            currentTreeUri != null -> resolveSharedDirFromTreeUri(currentTreeUri)
            currentRootDir != null -> currentRootDir
            else -> null
        }

        val candidatePath = candidateDir?.absolutePath
        val useFallbackSharedDir = candidatePath == null || isPrivateAppDirectory(candidatePath)
        val termuxWorkDir: String = if (useFallbackSharedDir || candidatePath == null) SHARED_TERMUX_DIR else candidatePath

        val fileName = activeTab?.title ?: activeTab?.localFile?.name ?: "main.cpp"
        val safeFile = fileName.replace("'", "'\\''")
        val flags = currentBuildProfile.flags
        val lang = activeTab?.language ?: LanguageRegistry.forFileName(fileName)
        val pauseSuffix = "; rc=\$?; printf '\\n[Exit %d] Enter para cerrar...' \"\$rc\"; read -r _"

        val isCppMultiCandidate = lang.id == "cpp" && !useFallbackSharedDir && countCppFiles(candidateDir) > 1
        val runnerCmd = if (lang.id == "cpp" && !isCppMultiCandidate) {
            lang.buildRunner?.buildCommand(fileName, termuxWorkDir, flags)
        } else if (lang.id != "cpp") {
            lang.buildRunner?.buildCommand(fileName, termuxWorkDir, flags)
        } else {
            null
        }

        val projectHash = md5Hex(termuxWorkDir)
        val projectObjDir = "$TERMUX_OBJ_CACHE_DIR/$projectHash"
        val listFile = "$projectObjDir/srcs.list"

        val ansiSetup = "C_CC='\\033[1;36m'; C_LD='\\033[1;35m'; C_ERR='\\033[1;31m'; C_RST='\\033[0m'; "

        val singleFileFastCmd =
            ansiSetup +
                "mkdir -p '$projectObjDir' \"\$HOME/.cache\" && " +
                "COMPILER=\$(command -v clang++ >/dev/null 2>&1 && echo 'clang++' || echo 'g++'); " +
                "OBJ='$projectObjDir/${md5Hex(fileName)}.o'; " +
                "if [ ! -f \"\$OBJ\" ] || [ '$safeFile' -nt \"\$OBJ\" ]; then " +
                "  printf '\${C_CC}[CC] %s\${C_RST}\\n' '$safeFile'; " +
                "  if command -v ccache >/dev/null 2>&1; then " +
                "    CCACHE_TEMPDIR=\"\$HOME/.cache/ccache_tmp\" CCACHE_SLOPPINESS=time_macros,file_macro,include_file_mtime " +
                "    ccache \$COMPILER -std=c++17 $flags -I. -c '$safeFile' -o '\$OBJ' || exit 1; " +
                "  else " +
                "    \$COMPILER -std=c++17 $flags -I. -c '$safeFile' -o '\$OBJ' || exit 1; " +
                "  fi; " +
                "fi; " +
                "printf '\${C_LD}[LD] Vinculando ejecutable...\${C_RST}\\n'; " +
                "\$COMPILER '\$OBJ' -o $TERMUX_EXEC_BIN && chmod +x $TERMUX_EXEC_BIN && $TERMUX_EXEC_BIN"

        val compileAndRun = when {
            runnerCmd != null -> runnerCmd
            useFallbackSharedDir || !isCppMultiCandidate -> singleFileFastCmd
            else -> ansiSetup +
                "mkdir -p '$projectObjDir' \"\$HOME/.cache\" && " +
                "COMPILER=\$(command -v clang++ >/dev/null 2>&1 && echo 'clang++' || echo 'g++'); " +
                "HAS_CCACHE=\$(command -v ccache >/dev/null 2>&1 && echo 1 || echo 0); " +
                "INC='-I.'; [ -d include ] && INC=\"\$INC -Iinclude\"; " +
                "find . -type f -name '*.cpp' ! -path '*/.*' ! -path './\$HOME*' > '$listFile' && " +
                "OBJS=''; FAILED=0; FOUND=0; " +
                "while IFS= read -r SRC; do " +
                "  [ -z \"\$SRC\" ] && continue; " +
                "  FOUND=1; " +
                "  REL=\${SRC#./}; " +
                "  SAFE_NAME=\$(printf '%s' \"\$REL\" | tr '/ ' '__'); " +
                "  OBJ='$projectObjDir/'\"\$SAFE_NAME\".o; " +
                "  if [ ! -f \"\$OBJ\" ] || [ \"\$SRC\" -nt \"\$OBJ\" ]; then " +
                "    printf '\${C_CC}[CC] %s\${C_RST}\\n' \"\$REL\"; " +
                "    if [ \"\$HAS_CCACHE\" -eq 1 ]; then " +
                "      CCACHE_TEMPDIR=\"\$HOME/.cache/ccache_tmp\" CCACHE_SLOPPINESS=time_macros,file_macro,include_file_mtime " +
                "      ccache \$COMPILER -std=c++17 $flags \$INC -c \"\$SRC\" -o \"\$OBJ\" || { FAILED=1; break; }; " +
                "    else " +
                "      \$COMPILER -std=c++17 $flags \$INC -c \"\$SRC\" -o \"\$OBJ\" || { FAILED=1; break; }; " +
                "    fi; " +
                "  fi; " +
                "  OBJS=\"\$OBJS '\$OBJ'\"; " +
                "done < '$listFile'; " +
                "if [ \"\$FAILED\" -eq 0 ] && [ \"\$FOUND\" -eq 1 ]; then " +
                "  printf '\${C_LD}[LD] Vinculando ejecutable...\${C_RST}\\n'; " +
                "  eval \"\$COMPILER \$OBJS -o $TERMUX_EXEC_BIN\" && " +
                "  chmod +x $TERMUX_EXEC_BIN && $TERMUX_EXEC_BIN; " +
                "elif [ \"\$FAILED\" -eq 0 ]; then " +
                "  printf '\${C_ERR}[ERROR] No se encontraron archivos .cpp en %s\${C_RST}\\n' \"\$PWD\"; " +
                "fi"
        }

        val cmd = if (useFallbackSharedDir) {
            val targetFile = activeTab?.localFile ?: File(privateBase, fileName)
            val codeContent = activeTab?.content ?: runCatching { targetFile.readText() }.getOrDefault("")
            val b64Code = Base64.encodeToString(codeContent.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            "mkdir -p '$termuxWorkDir' && " +
                "mkdir -p \"\$(dirname '$safeFile')\" && " +
                "printf '%s' '$b64Code' | base64 -d > '$safeFile' && " +
                compileAndRun + pauseSuffix
        } else {
            compileAndRun + pauseSuffix
        }

        tvConsoleOutput.text = ""
        if (useFallbackSharedDir) {
            appendConsole("[INFO] Sin ruta compartida directa; usando respaldo $termuxWorkDir\n")
        } else if (isCppMultiCandidate) {
            appendConsole("[INFO] Compilación multi-archivo en: $termuxWorkDir\n")
        } else {
            appendConsole("[INFO] Ejecutando ${lang.displayName} en: $termuxWorkDir\n")
        }

        updateConsoleProfileTitle(termuxWorkDir)
        lastConsoleCommand = cmd
        appendConsole("$ cd '$termuxWorkDir' && clear && printf '\\033[3J' && $cmd\n")

        drawerLayout.openDrawer(GravityCompat.END)
        ensureTermuxPermission {
            termuxBridge.runCommand(
                command = cmd,
                workDir = termuxWorkDir,
                bringToFront = true,
                clearScreen = true
            )
        }
    }

    private fun isTermuxInstalled(): Boolean = termuxBridge.isInstalled()

    private fun refreshTermuxStatus() {
        val installed = isTermuxInstalled()
        tvTermuxStatus.text = if (installed) "Termux detectado y listo" else "Termux no instalado"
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
                line.startsWith("[CC]") -> 0xFF38BDF8.toInt()
                line.startsWith("[LD]") || line.contains("vinculando", ignoreCase = true) -> 0xFFC084FC.toInt()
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
        val langName = openTabs.getOrNull(activeTabIndex)?.language?.displayName
            ?: LanguageRegistry.forFileName(tvActiveFile.text?.toString().orEmpty()).displayName
        tvStatusBar.text = "Line $currentLine, Col $currentCol • UTF-8 • $langName • $lastDiagnosticsErrors errors, $lastDiagnosticsWarnings warnings"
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
        termuxBridge.release()
        treeExplorer.release()
        editorView.cleanup()
        super.onDestroy()
    }
}
