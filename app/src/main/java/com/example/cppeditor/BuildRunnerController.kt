package com.example.cppeditor

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.Base64
import android.view.View
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.example.cppeditor.language.LanguageRegistry
import java.io.File
import java.security.MessageDigest

class BuildRunnerController(
    private val context: Context,
    private val packageName: String,
    private val filesDir: File,
    private val tvConsoleTabTitle: TextView,
    private val tvConsoleOutput: TextView,
    private val consoleScroll: ScrollView,
    private val tvTermuxStatus: TextView,
    private val viewTermuxDot: View,
    private val btnCompile: View,
    private val ensureTermuxPermission: (() -> Unit) -> Unit,
    private val onOpenConsoleDrawer: () -> Unit
) {
    companion object {
        const val SHARED_TERMUX_DIR = "/storage/emulated/0/BraceCode"
        private const val TERMUX_EXEC_BIN = "\$HOME/.cache/brace_app_out"
        private const val TERMUX_OBJ_CACHE_DIR = "\$HOME/.cache/brace_obj"
    }

    enum class BuildProfile(val label: String, val flags: String) {
        FAST("Rápido", "-O0 -Wall"),
        STRICT("Estricto", "-O0 -Wall -Wextra")
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var termuxPollRunnable: Runnable? = null
    private var isDestroyed = false
    private var isCompiling = false
    private var lastConsoleCommand: String? = null

    var currentProfile: BuildProfile = loadProfilePref()
        private set

    val bridge = TermuxBridge(
        context = context,
        onLog = { line -> appendConsole(line) },
        onBusyChanged = { busy ->
            isCompiling = busy
            btnCompile.alpha = if (busy) 0.55f else 1f
        }
    )

    private fun loadProfilePref(): BuildProfile {
        val saved = context.getSharedPreferences("cpp_editor_prefs", Context.MODE_PRIVATE)
            .getString("build_profile", BuildProfile.FAST.name)
        return runCatching { BuildProfile.valueOf(saved ?: BuildProfile.FAST.name) }
            .getOrDefault(BuildProfile.FAST)
    }

    fun toggleProfile(currentTreeUri: Uri?, currentRootDir: File?) {
        currentProfile = if (currentProfile == BuildProfile.FAST) BuildProfile.STRICT else BuildProfile.FAST
        context.getSharedPreferences("cpp_editor_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("build_profile", currentProfile.name)
            .apply()
        updateConsoleTitle(currentTreeUri = currentTreeUri, currentRootDir = currentRootDir)
        Toast.makeText(
            context,
            "Perfil: ${currentProfile.label} (${currentProfile.flags})",
            Toast.LENGTH_SHORT
        ).show()
    }

    fun updateConsoleTitle(
        workDir: String? = null,
        currentTreeUri: Uri? = null,
        currentRootDir: File? = null
    ) {
        val dir = workDir
            ?: resolveSharedDirFromTreeUri(currentTreeUri)?.absolutePath
            ?: currentRootDir?.absolutePath
            ?: SHARED_TERMUX_DIR
        tvConsoleTabTitle.text = "termux [${currentProfile.label}]: $dir $"
    }

    fun resolveSharedDirFromTreeUri(treeUri: Uri?): File? {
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

    private fun isPrivateAppDirectory(path: String): Boolean =
        path.startsWith("/data/user/0/$packageName") || path.startsWith("/data/data/$packageName")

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
                if (child.isDirectory) stack.add(child)
                else if (child.extension.equals("cpp", ignoreCase = true)) {
                    count++
                    if (count > 1) return count
                }
            }
        }
        return count
    }

    private fun md5Hex(input: String): String =
        MessageDigest.getInstance("MD5")
            .digest(input.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    fun compileActiveProject(
        activeTab: TabSessionManager.OpenTab?,
        currentTreeUri: Uri?,
        currentRootDir: File?,
        onBeforeCompileSave: () -> Unit
    ) {
        if (isCompiling || bridge.isBusy()) return
        if (activeTab?.modified == true) onBeforeCompileSave()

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
        val termuxWorkDir = if (useFallbackSharedDir || candidatePath == null) SHARED_TERMUX_DIR else candidatePath

        val fileName = activeTab?.title ?: activeTab?.localFile?.name ?: "main.cpp"
        val safeFile = fileName.replace("'", "'\\''")
        val flags = currentProfile.flags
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
                "  [ -z \"\$SRC\" ] && continue; FOUND=1; REL=\${SRC#./}; " +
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
                "  eval \"\$COMPILER \$OBJS -o $TERMUX_EXEC_BIN\" && chmod +x $TERMUX_EXEC_BIN && $TERMUX_EXEC_BIN; " +
                "elif [ \"\$FAILED\" -eq 0 ]; then " +
                "  printf '\${C_ERR}[ERROR] No se encontraron archivos .cpp en %s\${C_RST}\\n' \"\$PWD\"; " +
                "fi"
        }

        val cmd = if (useFallbackSharedDir) {
            val targetFile = activeTab?.localFile ?: File(privateBase, fileName)
            val codeContent = activeTab?.content ?: runCatching { targetFile.readText() }.getOrDefault("")
            val b64Code = Base64.encodeToString(codeContent.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            "mkdir -p '$termuxWorkDir' && mkdir -p \"\$(dirname '$safeFile')\" && " +
                "printf '%s' '$b64Code' | base64 -d > '$safeFile' && " + compileAndRun + pauseSuffix
        } else {
            compileAndRun + pauseSuffix
        }

        tvConsoleOutput.text = ""
        when {
            useFallbackSharedDir -> appendConsole("[INFO] Sin ruta compartida directa; usando respaldo $termuxWorkDir\n")
            isCppMultiCandidate -> appendConsole("[INFO] Compilación multi-archivo en: $termuxWorkDir\n")
            else -> appendConsole("[INFO] Ejecutando ${lang.displayName} en: $termuxWorkDir\n")
        }

        updateConsoleTitle(workDir = termuxWorkDir)
        lastConsoleCommand = cmd
        appendConsole("$ cd '$termuxWorkDir' && clear && printf '\\033[3J' && $cmd\n")

        onOpenConsoleDrawer()
        ensureTermuxPermission {
            bridge.runCommand(command = cmd, workDir = termuxWorkDir, bringToFront = true, clearScreen = true)
        }
    }

    fun isTermuxInstalled(): Boolean = bridge.isInstalled()

    fun refreshTermuxStatus() {
        val installed = isTermuxInstalled()
        tvTermuxStatus.text = if (installed) "Termux detectado y listo" else "Termux no instalado"
        val dotColor = if (installed) 0xFF22C55E.toInt() else 0xFFEF4444.toInt()
        (viewTermuxDot.background?.mutate() as? GradientDrawable)?.setColor(dotColor)
    }

    fun startPolling() {
        termuxPollRunnable?.let { mainHandler.removeCallbacks(it) }
        val r = object : Runnable {
            override fun run() {
                if (isDestroyed) return
                refreshTermuxStatus()
                mainHandler.postDelayed(this, 5000L)
            }
        }
        termuxPollRunnable = r
        mainHandler.postDelayed(r, 5000L)
    }

    fun appendConsole(text: String) {
        val combined = tvConsoleOutput.text?.toString().orEmpty() + text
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
                spannable.setSpan(ForegroundColorSpan(color), lineStart, lineEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (nextBreak == -1) break
            lineStart = nextBreak + 1
        }

        tvConsoleOutput.text = spannable
        consoleScroll.post { consoleScroll.fullScroll(View.FOCUS_DOWN) }
    }

    fun release() {
        isDestroyed = true
        termuxPollRunnable?.let { mainHandler.removeCallbacks(it) }
        mainHandler.removeCallbacksAndMessages(null)
        bridge.release()
    }
}
