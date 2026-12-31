package com.example.cppeditor

import android.content.Context
import android.net.Uri
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.View
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.example.cppeditor.language.BackendAvailability
import com.example.cppeditor.language.BuildDiagnostic
import com.example.cppeditor.language.BuildResult
import com.example.cppeditor.language.ExecutionBackend
import com.example.cppeditor.language.LanguageRegistry
import com.example.cppeditor.language.PlainTextLanguage
import com.example.cppeditor.language.UnconfiguredBackend
import java.io.File

class BuildRunnerController(
    private val context: Context,
    private val filesDir: File,
    private val tvConsoleTabTitle: TextView,
    private val tvConsoleOutput: TextView,
    private val consoleScroll: ScrollView,
    private val btnCompile: View,
    private val onOpenConsoleDrawer: () -> Unit,
    private var backend: ExecutionBackend = UnconfiguredBackend(),
    private val onDiagnosticsReceived: (List<BuildDiagnostic>) -> Unit = {}
) {
    enum class BuildProfile(val label: String, val flags: String) {
        FAST("Rápido", "-O0 -Wall"),
        STRICT("Estricto", "-O0 -Wall -Wextra")
    }

    private var isCompiling = false

    var currentProfile: BuildProfile = loadProfilePref()
        private set

    private fun loadProfilePref(): BuildProfile {
        val saved = context.getSharedPreferences("cpp_editor_prefs", Context.MODE_PRIVATE)
            .getString("build_profile", BuildProfile.FAST.name)
        return runCatching { BuildProfile.valueOf(saved ?: BuildProfile.FAST.name) }
            .getOrDefault(BuildProfile.FAST)
    }

    fun setBackend(newBackend: ExecutionBackend) {
        backend.release()
        backend = newBackend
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
            ?: currentRootDir?.absolutePath
            ?: currentTreeUri?.lastPathSegment
            ?: File(filesDir, "workspace").absolutePath
        tvConsoleTabTitle.text = "salida [${currentProfile.label}]: $dir"
    }

    fun compileActiveProject(
        activeTab: TabSessionManager.OpenTab?,
        currentTreeUri: Uri?,
        currentRootDir: File?,
        onBeforeCompileSave: () -> Unit
    ) {
        if (isCompiling) return

        val fileName = activeTab?.title ?: activeTab?.localFile?.name ?: "untitled.txt"
        val lang = activeTab?.language ?: LanguageRegistry.forFileName(fileName)

        if (lang.id == PlainTextLanguage.id || lang.buildRunner == null) {
            Toast.makeText(
                context,
                "Activa o instala el plugin de ${fileName.substringAfterLast('.', "este lenguaje")} para compilar",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        when (backend.availabilityFor(lang)) {
            BackendAvailability.TOOLCHAIN_MISSING -> {
                Toast.makeText(
                    context,
                    "${lang.displayName} está activo, pero falta el toolchain local en esta build",
                    Toast.LENGTH_LONG
                ).show()

                val workDir = activeTab?.localFile?.parentFile?.absolutePath
                    ?: currentRootDir?.absolutePath
                    ?: File(filesDir, "workspace").absolutePath

                tvConsoleOutput.text = ""
                updateConsoleTitle(workDir = workDir)
                onOpenConsoleDrawer()

                backend.compileAndRun(
                    language = lang,
                    activeTab = activeTab,
                    currentTreeUri = currentTreeUri,
                    currentRootDir = currentRootDir,
                    profileFlags = currentProfile.flags,
                    onLog = ::appendConsole,
                    onBusyChanged = { busy ->
                        isCompiling = busy
                        btnCompile.alpha = if (busy) 0.55f else 1f
                    },
                    onResult = { _ -> }
                )
                return
            }
            BackendAvailability.UNSUPPORTED_LANGUAGE -> {
                Toast.makeText(
                    context,
                    "El motor actual no soporta compilar ${lang.displayName}",
                    Toast.LENGTH_SHORT
                ).show()
                return
            }
            BackendAvailability.READY -> Unit
        }

        if (activeTab?.modified == true) onBeforeCompileSave()

        val workDir = activeTab?.localFile?.parentFile?.absolutePath
            ?: currentRootDir?.absolutePath
            ?: File(filesDir, "workspace").absolutePath

        tvConsoleOutput.text = ""
        updateConsoleTitle(workDir = workDir)
        onOpenConsoleDrawer()

        backend.compileAndRun(
            language = lang,
            activeTab = activeTab,
            currentTreeUri = currentTreeUri,
            currentRootDir = currentRootDir,
            profileFlags = currentProfile.flags,
            onLog = ::appendConsole,
            onBusyChanged = { busy ->
                isCompiling = busy
                btnCompile.alpha = if (busy) 0.55f else 1f
            },
            onResult = { result: BuildResult ->
                if (result.diagnostics.isNotEmpty()) {
                    onDiagnosticsReceived(result.diagnostics)
                }
            }
        )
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
                line.startsWith("[WARN]") -> 0xFFF59E0B.toInt()
                line.startsWith("[SUCCESS]") -> 0xFF22C55E.toInt()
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
        backend.cancel()
        backend.release()
    }
}
