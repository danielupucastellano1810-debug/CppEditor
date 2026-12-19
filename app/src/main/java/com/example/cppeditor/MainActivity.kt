package com.example.cppeditor

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.TextWatcher
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.GravityCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.documentfile.provider.DocumentFile
import androidx.drawerlayout.widget.DrawerLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private data class SessionTab(
        var key: String,
        var name: String,
        var file: DocumentFile?,
        var content: String,
        var modified: Boolean = false
    )

    private data class Diagnostic(
        val file: String,
        val line: Int,
        val column: Int,
        val severity: String,
        val message: String
    )

    private lateinit var drawerLayout: DrawerLayout
    private lateinit var editorView: EditorView
    private lateinit var fileExplorer: FileExplorerDialog
    private var currentFile: DocumentFile? = null
    private var activeTabKey: String = "default:main.cpp"

    private val sessionTabs = ArrayList<SessionTab>()
    private lateinit var tabContainer: LinearLayout
    private lateinit var explorerContainer: LinearLayout

    private lateinit var tvActiveFile: TextView
    private lateinit var tvModifiedIndicator: TextView

    private lateinit var tvConsoleOutput: TextView
    private lateinit var consoleScroll: ScrollView

    private lateinit var tvTermuxStatus: TextView
    private lateinit var btnInstallTermux: Button
    private lateinit var tvFontSize: TextView

    private var lastConsoleAction: (() -> Unit)? = null
    private var entranceAnimationRunnable: Runnable? = null

    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    private val diagnosticRegex = Regex(
        """^(.+?):(\d+)(?::(\d+))?:\s*(error|warning|fatal error|note)\s*:\s*(.+)$"""
    )

    private val diagnosticLines = HashMap<Int, Int>()
    private val diagnosticRank = HashMap<Int, Int>()

    private val openDirectoryLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            result.data?.data?.let { uri ->
                fileExplorer.onDirectorySelected(uri)
            }
        }
    }

    private val createDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) handleSaveAs(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, true)
        setContentView(R.layout.activity_main)

        drawerLayout = findViewById(R.id.drawerLayout)
        editorView = findViewById(R.id.editorView)
        val quickBar = findViewById<RecyclerView>(R.id.quickBar)
        val btnOpen = findViewById<Button>(R.id.btnOpen)
        val btnSave = findViewById<Button>(R.id.btnSave)
        val btnCompile = findViewById<Button>(R.id.btnCompile)
        val btnLeftDrawer = findViewById<Button>(R.id.btnLeftDrawer)
        val btnRightDrawer = findViewById<Button>(R.id.btnRightDrawer)

        tvActiveFile = findViewById(R.id.tvActiveFile)
        tvModifiedIndicator = findViewById(R.id.tvModifiedIndicator)
        tvModifiedIndicator.text = "●"
        tvModifiedIndicator.setTextColor(Color.parseColor("#4FC1FF"))

        tvConsoleOutput = findViewById(R.id.tvConsoleOutput)
        consoleScroll = findViewById(R.id.consoleScroll)
        tvConsoleOutput.movementMethod = LinkMovementMethod.getInstance()
        tvConsoleOutput.highlightColor = Color.TRANSPARENT
        val btnClearConsole = findViewById<Button>(R.id.btnClearConsole)
        val btnCopyConsole = findViewById<Button>(R.id.btnCopyConsole)
        val btnRetryLast = findViewById<Button>(R.id.btnRetryLast)

        tvTermuxStatus = findViewById(R.id.tvTermuxStatus)
        btnInstallTermux = findViewById(R.id.btnInstallTermux)
        tvFontSize = findViewById(R.id.tvFontSize)
        val btnFontMinus = findViewById<Button>(R.id.btnFontMinus)
        val btnFontPlus = findViewById<Button>(R.id.btnFontPlus)

        tabContainer = findViewById(R.id.tabContainer)
        explorerContainer = findViewById(R.id.explorerContainer)

        fileExplorer = FileExplorerDialog(this) { file, content ->
            currentFile = file
            val key = file.uri.toString()
            val name = file.name ?: "main.cpp"
            openOrSwitchTab(key, name, file, content)
            appendConsole("[INFO] Archivo abierto: $name")
            Toast.makeText(this, "Abierto: $name", Toast.LENGTH_SHORT).show()
            drawerLayout.closeDrawer(GravityCompat.START)
        }
        fileExplorer.attachTo(explorerContainer)

        val initialText = if (editorView.text.isNullOrEmpty()) {
            "#include <iostream>\n\nint main() {\n    std::cout << \"Hello CppEditor\" << std::endl;\n    return 0;\n}\n"
        } else editorView.text.toString()

        val initialTab = SessionTab(
            key = activeTabKey,
            name = "main.cpp",
            file = null,
            content = initialText,
            modified = false
        )
        sessionTabs.add(initialTab)
        editorView.setTextSilently(initialText)
        editorView.resetUndoHistory()
        editorView.syncToNative()
        updateActiveTabName("main.cpp")
        setModifiedIndicator(false)
        renderSessionTabs()
        tvFontSize.text = "${editorView.getFontSizeSp().toInt()}sp"

        editorView.onDocumentModified = {
            setModifiedIndicator(true)
            currentTab()?.let { tab ->
                tab.content = editorView.text?.toString() ?: ""
                if (!tab.modified) {
                    tab.modified = true
                    renderSessionTabs()
                }
            }
        }

        editorView.onRequestRenameSymbol = { oldName ->
            showRenameSymbolDialog(oldName)
        }

        val actions = listOf(
            QuickBarAdapter.QuickAction("TAB", "Tab"),
            QuickBarAdapter.QuickAction("SHIFT_TAB", "⇤"),
            QuickBarAdapter.QuickAction("UNDO", "↶"),
            QuickBarAdapter.QuickAction("REDO", "↷"),
            QuickBarAdapter.QuickAction("DUP_LINE", "⧉L"),
            QuickBarAdapter.QuickAction("MOVE_UP", "↑L"),
            QuickBarAdapter.QuickAction("MOVE_DOWN", "↓L"),
            QuickBarAdapter.QuickAction("SNIPPETS", "{ }"),
            QuickBarAdapter.QuickAction("COMMENT", "//"),
            QuickBarAdapter.QuickAction("FIND", "⌕"),
            QuickBarAdapter.QuickAction("GOTO_LINE", "⇥L"),
            QuickBarAdapter.QuickAction("QUICK_NAV", "⌘"),
            QuickBarAdapter.QuickAction("RENAME", "✎Var"),
            QuickBarAdapter.QuickAction("{", "{"),
            QuickBarAdapter.QuickAction("}", "}"),
            QuickBarAdapter.QuickAction("(", "("),
            QuickBarAdapter.QuickAction(")", ")"),
            QuickBarAdapter.QuickAction(";", ";"),
            QuickBarAdapter.QuickAction("LEFT", "←"),
            QuickBarAdapter.QuickAction("RIGHT", "→")
        )
        quickBar.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        quickBar.adapter = QuickBarAdapter(actions) { action -> handleQuickAction(action) }

        btnOpen.setOnClickListener {
            editorView.dismissAutocomplete()
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            openDirectoryLauncher.launch(intent)
        }

        btnSave.setOnClickListener {
            editorView.dismissAutocomplete()
            saveCurrentFile()
        }

        val compileAction: () -> Unit = {
            editorView.dismissAutocomplete()
            val hasTermux = isPackageInstalled("com.termux")
            val hasTermuxX11 = isPackageInstalled("com.termux.x11")
            val msg = if (hasTermux) {
                "Termux instalado. Compilación disponible (Termux X11: ${if (hasTermuxX11) "sí" else "no"})."
            } else "Termux no instalado"
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            appendConsole("[BUILD] $msg")
            refreshTermuxStatus()
            drawerLayout.openDrawer(GravityCompat.END)
        }
        btnCompile.setOnClickListener {
            lastConsoleAction = compileAction
            compileAction()
        }

        btnClearConsole.setOnClickListener {
            tvConsoleOutput.text = ""
            diagnosticLines.clear()
            diagnosticRank.clear()
            editorView.clearDiagnostics()
        }

        btnCopyConsole.setOnClickListener {
            val clip = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clip.setPrimaryClip(ClipData.newPlainText("CppEditor Console", tvConsoleOutput.text))
            Toast.makeText(this, "Salida copiada", Toast.LENGTH_SHORT).show()
        }

        btnRetryLast.setOnClickListener {
            val action = lastConsoleAction
            if (action != null) action()
            else Toast.makeText(this, "Sin comando previo", Toast.LENGTH_SHORT).show()
        }

        btnLeftDrawer.setOnClickListener {
            editorView.dismissAutocomplete()
            if (drawerLayout.isDrawerOpen(GravityCompat.START)) drawerLayout.closeDrawer(GravityCompat.START)
            else drawerLayout.openDrawer(GravityCompat.START)
        }

        btnRightDrawer.setOnClickListener {
            editorView.dismissAutocomplete()
            if (drawerLayout.isDrawerOpen(GravityCompat.END)) drawerLayout.closeDrawer(GravityCompat.END)
            else {
                refreshTermuxStatus()
                drawerLayout.openDrawer(GravityCompat.END)
            }
        }

        btnInstallTermux.setOnClickListener {
            try {
                startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse("https://f-droid.org/packages/com.termux/"))
                )
            } catch (_: Exception) {
                Toast.makeText(this, "No se pudo abrir el enlace", Toast.LENGTH_SHORT).show()
            }
        }

        btnFontMinus.setOnClickListener {
            editorView.adjustFontSize(-1f)
            tvFontSize.text = "${editorView.getFontSizeSp().toInt()}sp"
        }

        btnFontPlus.setOnClickListener {
            editorView.adjustFontSize(1f)
            tvFontSize.text = "${editorView.getFontSizeSp().toInt()}sp"
        }

        refreshTermuxStatus()

        var lastImeBottom = -1
        ViewCompat.setOnApplyWindowInsetsListener(drawerLayout) { v, insets ->
            val imeBottom = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            if (imeBottom != lastImeBottom) {
                lastImeBottom = imeBottom
                editorView.post { editorView.ensureCursorVisibleNow() }
            }
            ViewCompat.onApplyWindowInsets(v, insets)
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    drawerLayout.isDrawerOpen(GravityCompat.START) ->
                        drawerLayout.closeDrawer(GravityCompat.START)
                    drawerLayout.isDrawerOpen(GravityCompat.END) ->
                        drawerLayout.closeDrawer(GravityCompat.END)
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })

        // Animación de entrada post-carga
        setupEntranceAnimation()
    }

    private fun setupEntranceAnimation() {
        val topBarView = findViewById<View>(R.id.topBar) ?: return
        val quickBarView = findViewById<View>(R.id.quickBar) ?: return
        val views = listOf(topBarView, editorView, quickBarView)
        val offsetY = dp(12).toFloat()
        for (v in views) {
            v.alpha = 0f
            v.translationY = offsetY
        }
        val animationRunnable = Runnable {
            entranceAnimationRunnable = null
            if (isFinishing || isDestroyed || !drawerLayout.isAttachedToWindow) return@Runnable
            val duration = 240L
            val interpolator = DecelerateInterpolator()
            for (v in views) {
                v.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(duration)
                    .setInterpolator(interpolator)
                    .start()
            }
        }
        entranceAnimationRunnable = animationRunnable
        drawerLayout.post(animationRunnable)
    }

    override fun onDestroy() {
        if (::drawerLayout.isInitialized) {
            entranceAnimationRunnable?.let { drawerLayout.removeCallbacks(it) }
        }
        entranceAnimationRunnable = null
        if (::editorView.isInitialized) editorView.cleanup()
        super.onDestroy()
    }

    private fun refreshTermuxStatus() {
        val hasTermux = isPackageInstalled("com.termux")
        val hasX11 = isPackageInstalled("com.termux.x11")
        tvTermuxStatus.text = if (hasTermux) {
            "Termux: instalado\nTermux:X11: ${if (hasX11) "instalado" else "no instalado"}"
        } else {
            "Termux: no instalado\nInstálalo para habilitar compilación."
        }
        btnInstallTermux.visibility = if (hasTermux) View.GONE else View.VISIBLE
    }

    private fun currentTab(): SessionTab? = sessionTabs.firstOrNull { it.key == activeTabKey }

    private fun openOrSwitchTab(key: String, name: String, file: DocumentFile?, content: String) {
        editorView.dismissAutocomplete()
        diagnosticLines.clear()
        diagnosticRank.clear()
        editorView.clearDiagnostics()

        currentTab()?.content = editorView.text?.toString() ?: ""

        var tab = sessionTabs.firstOrNull { it.key == key }
        if (tab == null) {
            tab = SessionTab(key, name, file, content, modified = false)
            sessionTabs.add(0, tab)
            if (sessionTabs.size > 8) sessionTabs.removeAt(sessionTabs.lastIndex)
        } else {
            tab.file = file ?: tab.file
            if (!tab.modified) tab.content = content
        }

        activeTabKey = tab.key
        currentFile = tab.file

        editorView.setTextSilently(tab.content)
        editorView.resetUndoHistory()
        editorView.syncToNative()
        updateActiveTabName(tab.name)
        setModifiedIndicator(tab.modified)
        renderSessionTabs()
    }

    private fun renderSessionTabs() {
        if (!::tabContainer.isInitialized) return
        tabContainer.removeAllViews()

        for (tab in sessionTabs) {
            val selected = tab.key == activeTabKey
            val label = if (tab.modified) "● ${tab.name}" else tab.name
            val btn = Button(this).apply {
                text = label
                textSize = 11f
                isAllCaps = false
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                setTextColor(if (selected) Color.parseColor("#E6E6E6") else Color.parseColor("#B5B5B5"))
                setBackgroundColor(if (selected) Color.parseColor("#2C313A") else Color.parseColor("#23272E"))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(34)
                ).apply { setMargins(0, 0, 0, dp(4)) }
                setPadding(dp(10), 0, dp(10), 0)
                setOnClickListener {
                    if (tab.key != activeTabKey) {
                        openOrSwitchTab(tab.key, tab.name, tab.file, tab.content)
                        drawerLayout.closeDrawer(GravityCompat.START)
                    }
                }
            }
            tabContainer.addView(btn)
        }
    }

    /**
     * Si el nombre no tiene extensión, añade ".cpp". Respeta extensiones explícitas
     * (.h, .hpp, .c, .cc, .cxx, .txt, etc.).
     */
    private fun ensureCppExtension(name: String): String {
        val trimmed = name.trim().ifEmpty { "main.cpp" }
        val lastDot = trimmed.lastIndexOf('.')
        val lastSep = trimmed.lastIndexOfAny(charArrayOf('/', '\\'))
        val hasExtension = lastDot > lastSep && lastDot < trimmed.length - 1
        return if (hasExtension) trimmed else "$trimmed.cpp"
    }

    private fun saveCurrentFile() {
        val file = currentFile
        if (file == null) {
            val suggestedName = ensureCppExtension(currentTab()?.name ?: "main.cpp")
            createDocumentLauncher.launch(suggestedName)
            return
        }
        editorView.syncToNative()
        val content = NativeBridge.getText()
        val success = FileExplorerDialog.writeFileContent(this, file, content)
        if (success) {
            currentTab()?.let {
                it.content = content
                it.modified = false
            }
            setModifiedIndicator(false)
            renderSessionTabs()
            appendConsole("[OK] Guardado: ${file.name}")
        } else {
            appendConsole("[ERROR] Error al guardar: ${file.name}")
        }
        Toast.makeText(this, if (success) "Guardado" else "Error al guardar", Toast.LENGTH_SHORT).show()
    }

    private fun handleSaveAs(uri: Uri) {
        try {
            val content = editorView.text?.toString() ?: ""
            contentResolver.openOutputStream(uri, "wt")?.use { output ->
                output.write(content.toByteArray(Charsets.UTF_8))
            }
            val docFile = DocumentFile.fromSingleUri(this, uri)
            if (docFile != null) {
                val tab = currentTab()
                if (tab != null) {
                    tab.key = uri.toString()
                    tab.name = docFile.name ?: "main.cpp"
                    tab.file = docFile
                    tab.content = content
                    tab.modified = false
                    activeTabKey = tab.key
                }
                currentFile = docFile
                setModifiedIndicator(false)
                updateActiveTabName(docFile.name ?: "main.cpp")
                renderSessionTabs()
                appendConsole("[SAVE] Guardado como: ${docFile.name}")
                Toast.makeText(this, "Guardado como: ${docFile.name}", Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            appendConsole("[ERROR] Error al guardar como: ${e.message}")
            Toast.makeText(this, "Error al guardar: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showSnippetsDialog() {
        val options = arrayOf(
            "main  — int main() { ... }",
            "cout  — std::cout << ... << std::endl;",
            "#include <>",
            "for   — for (int i = 0; i < n; ++i)"
        )
        val ids = arrayOf("main", "cout", "include", "for")
        AlertDialog.Builder(this)
            .setTitle("Snippets C++")
            .setItems(options) { _, which ->
                editorView.insertSnippet(ids[which])
                editorView.syncToNative()
            }
            .show()
    }

    private fun showGoToLineDialog() {
        val input = EditText(this).apply {
            hint = "Número de línea"
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        AlertDialog.Builder(this)
            .setTitle("Ir a línea")
            .setView(input)
            .setPositiveButton("Ir") { _, _ ->
                val line = input.text.toString().toIntOrNull()
                if (line != null && line > 0) editorView.goToLine(line, 0)
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun showQuickNavigateDialog() {
        val items = editorView.listFunctionsAndIncludes()
        if (items.isEmpty()) {
            Toast.makeText(this, "No se encontraron funciones ni #include", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = items.map { "${it.kind}: ${it.label}  (L${it.line})" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Navegación rápida")
            .setItems(labels) { _, which ->
                val item = items[which]
                editorView.goToLine(item.line, 0)
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    private fun showRenameSymbolDialog(prefillOld: String? = null) {
        val detected = prefillOld ?: editorView.getSelectedOrIdentifierAtCursor() ?: ""
        val inputOld = EditText(this).apply {
            hint = "Variable actual"
            setText(detected)
        }
        val inputNew = EditText(this).apply { hint = "Nuevo nombre" }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), 0)
            addView(inputOld)
            addView(inputNew)
        }

        AlertDialog.Builder(this)
            .setTitle("Renombrar variable en archivo")
            .setView(box)
            .setPositiveButton("Vista previa") { _, _ ->
                val oldName = inputOld.text.toString().trim()
                val newName = inputNew.text.toString().trim()
                when {
                    oldName.isEmpty() || newName.isEmpty() ->
                        Toast.makeText(this, "Los nombres no pueden estar vacíos", Toast.LENGTH_SHORT).show()
                    oldName == newName ->
                        Toast.makeText(this, "El nombre no cambió", Toast.LENGTH_SHORT).show()
                    else -> {
                        val matches = editorView.findSymbolOccurrences(oldName)
                        if (matches.isEmpty()) {
                            Toast.makeText(this, "No se encontraron ocurrencias de '$oldName'", Toast.LENGTH_SHORT).show()
                        } else {
                            val linesList = matches.map { it.line }.distinct().sorted()
                            val preview = buildString {
                                append("Se reemplazarán ${matches.size} ocurrencias de '$oldName' por '$newName'.\n\n")
                                append("Líneas: ")
                                append(linesList.take(15).joinToString(", "))
                                if (linesList.size > 15) append("… y ${linesList.size - 15} más")
                            }
                            AlertDialog.Builder(this)
                                .setTitle("Confirmar renombrado")
                                .setMessage(preview)
                                .setPositiveButton("Renombrar") { _, _ ->
                                    val count = editorView.renameSymbol(oldName, newName)
                                    if (count > 0) {
                                        editorView.syncToNative()
                                        appendConsole("[RENAME] '$oldName' -> '$newName' ($count reemplazos)")
                                        Toast.makeText(this, "Renombradas $count ocurrencias", Toast.LENGTH_SHORT).show()
                                    } else {
                                        Toast.makeText(this, "No se pudo renombrar", Toast.LENGTH_SHORT).show()
                                    }
                                }
                                .setNegativeButton("Cancelar", null)
                                .show()
                        }
                    }
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun showFindReplaceDialog() {
        editorView.dismissAutocomplete()

        val inputFind = EditText(this).apply {
            hint = "Buscar"
            setSingleLine(true)
            setTextColor(Color.parseColor("#E6E6E6"))
            setHintTextColor(Color.parseColor("#888888"))
        }
        val inputReplace = EditText(this).apply {
            hint = "Reemplazar"
            setSingleLine(true)
            setTextColor(Color.parseColor("#E6E6E6"))
            setHintTextColor(Color.parseColor("#888888"))
        }
        val counter = TextView(this).apply {
            text = "0/0"
            setTextColor(Color.parseColor("#B5B5B5"))
            textSize = 12f
            gravity = Gravity.CENTER
        }

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), 0)
        }
        box.addView(inputFind)
        box.addView(inputReplace)
        box.addView(counter)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        var matches: List<Int> = emptyList()
        var currentIndex = -1

        fun refreshMatches(selectFirst: Boolean) {
            val q = inputFind.text.toString()
            matches = editorView.findAllMatches(q)
            if (matches.isEmpty()) {
                currentIndex = -1
                counter.text = "0/0"
            } else {
                if (selectFirst || currentIndex !in matches.indices) currentIndex = 0
                counter.text = "${currentIndex + 1}/${matches.size}"
                if (selectFirst) {
                    val pos = matches[currentIndex]
                    editorView.selectRange(pos, pos + q.length)
                }
            }
        }

        fun goTo(index: Int) {
            if (matches.isEmpty()) return
            currentIndex = ((index % matches.size) + matches.size) % matches.size
            val q = inputFind.text.toString()
            val pos = matches[currentIndex]
            editorView.selectRange(pos, pos + q.length)
            counter.text = "${currentIndex + 1}/${matches.size}"
        }

        fun makeBtn(label: String, onClick: () -> Unit) =
            androidx.appcompat.widget.AppCompatButton(this).apply {
                text = label
                textSize = 11f
                isAllCaps = false
                setTextColor(Color.parseColor("#E6E6E6"))
                setBackgroundResource(R.drawable.bg_chip)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)
                ).apply { setMargins(dp(3), 0, 0, 0) }
                setPadding(dp(10), 0, dp(10), 0)
                setOnClickListener { onClick() }
            }

        btnRow.addView(makeBtn("Anterior") {
            if (matches.isNotEmpty()) goTo(currentIndex - 1)
        })
        btnRow.addView(makeBtn("Siguiente") {
            if (matches.isNotEmpty()) goTo(currentIndex + 1) else refreshMatches(true)
        })
        btnRow.addView(makeBtn("Reemplazar") {
            val q = inputFind.text.toString()
            val r = inputReplace.text.toString()
            if (q.isNotEmpty()) {
                editorView.replaceCurrentMatch(q, r)
                refreshMatches(false)
            }
        })
        btnRow.addView(makeBtn("Todo") {
            val q = inputFind.text.toString()
            val r = inputReplace.text.toString()
            val count = editorView.replaceAllMatches(q, r)
            appendConsole("[REPLACE] Reemplazadas $count ocurrencias de '$q'")
            Toast.makeText(this, "Reemplazadas: $count", Toast.LENGTH_SHORT).show()
            refreshMatches(false)
        })

        box.addView(btnRow)

        inputFind.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                refreshMatches(true)
            }
        })

        AlertDialog.Builder(this)
            .setTitle("Buscar y reemplazar")
            .setView(box)
            .setNegativeButton("Cerrar", null)
            .show()

        inputFind.post { refreshMatches(true) }
    }

    private fun handleQuickAction(action: QuickBarAdapter.QuickAction) {
        editorView.requestFocus()
        when (action.id) {
            "TAB" -> editorView.insertIndentTab()
            "SHIFT_TAB" -> editorView.outdentCurrentLine()
            "UNDO" -> if (editorView.canUndo()) {
                editorView.undo()
                editorView.syncToNative()
            }
            "REDO" -> if (editorView.canRedo()) {
                editorView.redo()
                editorView.syncToNative()
            }
            "DUP_LINE" -> {
                editorView.duplicateCurrentLine()
                editorView.syncToNative()
            }
            "MOVE_UP" -> {
                editorView.moveCurrentLine(-1)
                editorView.syncToNative()
            }
            "MOVE_DOWN" -> {
                editorView.moveCurrentLine(1)
                editorView.syncToNative()
            }
            "SNIPPETS" -> showSnippetsDialog()
            "COMMENT" -> {
                editorView.toggleCommentSelection()
                editorView.syncToNative()
            }
            "FIND" -> showFindReplaceDialog()
            "GOTO_LINE" -> showGoToLineDialog()
            "QUICK_NAV" -> showQuickNavigateDialog()
            "RENAME" -> showRenameSymbolDialog()
            "LEFT" -> editorView.moveCursorBy(-1)
            "RIGHT" -> editorView.moveCursorBy(1)
            else -> {
                val cursor = editorView.selectionStart.coerceAtLeast(0)
                editorView.text?.insert(cursor, action.id)
                editorView.syncToNative()
            }
        }
    }

    private fun updateActiveTabName(name: String) {
        tvActiveFile.text = name
    }

    private fun setModifiedIndicator(modified: Boolean) {
        tvModifiedIndicator.visibility = if (modified) View.VISIBLE else View.INVISIBLE
    }

    private fun parseDiagnostic(line: String): Diagnostic? {
        val match = diagnosticRegex.matchEntire(line.trim()) ?: return null
        return Diagnostic(
            file = match.groupValues[1],
            line = match.groupValues[2].toIntOrNull() ?: 0,
            column = match.groupValues[3].toIntOrNull() ?: 0,
            severity = match.groupValues[4],
            message = match.groupValues[5]
        )
    }

    private fun severityRank(severity: String): Int = when (severity) {
        "error", "fatal error" -> 3
        "warning" -> 2
        else -> 1
    }

    private fun colorForSeverity(severity: String): Int = when (severity) {
        "error", "fatal error" -> Color.parseColor("#F14C4C")
        "warning" -> Color.parseColor("#CCA700")
        else -> Color.parseColor("#4FC1FF")
    }

    private fun addDiagnosticLine(line: Int, severity: String, color: Int) {
        val rank = severityRank(severity)
        val existing = diagnosticRank[line] ?: 0
        if (rank >= existing) {
            diagnosticRank[line] = rank
            diagnosticLines[line] = color
        }
    }

    private fun appendConsole(message: String) {
        val timestamp = timeFormat.format(Date())
        val lines = message.split('\n')
        for (rawLine in lines) {
            val diag = parseDiagnostic(rawLine)
            if (diag != null) {
                val color = colorForSeverity(diag.severity)
                addDiagnosticLine(diag.line, diag.severity, color)

                val displayLine = "[$timestamp] $rawLine\n"
                val sb = SpannableStringBuilder(displayLine)
                val span = object : ClickableSpan() {
                    override fun onClick(widget: View) {
                        editorView.goToLine(diag.line, diag.column)
                        drawerLayout.closeDrawer(GravityCompat.END)
                    }

                    override fun updateDrawState(ds: TextPaint) {
                        ds.color = color
                        ds.isUnderlineText = true
                    }
                }
                sb.setSpan(span, 0, displayLine.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                tvConsoleOutput.append(sb)
            } else {
                tvConsoleOutput.append("[$timestamp] $rawLine\n")
            }
        }
        if (diagnosticLines.isNotEmpty()) {
            editorView.markDiagnostics(diagnosticLines)
        }
        consoleScroll.post { consoleScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun isPackageInstalled(packageName: String): Boolean {
        return try {
            packageManager.getPackageInfo(packageName, 0)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
