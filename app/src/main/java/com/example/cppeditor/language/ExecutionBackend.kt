package com.example.cppeditor.language

import android.net.Uri
import com.example.cppeditor.TabSessionManager
import java.io.File

data class BuildRequest(
    val languageId: String,
    val fileName: String,
    val sourceContent: String,
    val workspaceDir: File,
    val flags: String,
    val timeoutSeconds: Long = 20L
)

data class BuildDiagnostic(
    val fileName: String,
    val line: Int,
    val column: Int,
    val severity: DiagnosticSpan.Severity,
    val message: String
)

data class BuildResult(
    val exitCode: Int,
    val stdout: String = "",
    val stderr: String = "",
    val durationMs: Long = 0L,
    val diagnostics: List<BuildDiagnostic> = emptyList(),
    val artifactPath: String? = null
)

enum class BackendAvailability {
    READY,
    TOOLCHAIN_MISSING,
    UNSUPPORTED_LANGUAGE
}

interface ExecutionBackend {
    val id: String
    val displayName: String

    fun availabilityFor(language: LanguageSupport): BackendAvailability =
        BackendAvailability.UNSUPPORTED_LANGUAGE

    fun isAvailableFor(language: LanguageSupport): Boolean =
        availabilityFor(language) == BackendAvailability.READY

    fun compileAndRun(
        language: LanguageSupport,
        activeTab: TabSessionManager.OpenTab?,
        currentTreeUri: Uri?,
        currentRootDir: File?,
        profileFlags: String,
        onLog: (String) -> Unit,
        onBusyChanged: (Boolean) -> Unit,
        onResult: (BuildResult) -> Unit = {}
    )

    fun cancel() {}
    fun release() {}
}

object CompilerDiagnosticParser {
    private val lineRegex = Regex("""^(.+?):(\d+):(\d+):\s*(fatal error|error|warning|note):\s*(.+)$""")

    fun parse(output: String): List<BuildDiagnostic> {
        if (output.isBlank()) return emptyList()
        val result = ArrayList<BuildDiagnostic>()
        for (rawLine in output.lineSequence()) {
            val match = lineRegex.matchEntire(rawLine.trim()) ?: continue
            val file = match.groupValues[1]
            val line = match.groupValues[2].toIntOrNull() ?: continue
            val col = match.groupValues[3].toIntOrNull() ?: 1
            val kind = match.groupValues[4].lowercase()
            val message = match.groupValues[5]

            val severity = when (kind) {
                "note" -> null
                "warning" -> DiagnosticSpan.Severity.WARNING
                else -> DiagnosticSpan.Severity.ERROR
            } ?: continue

            result.add(BuildDiagnostic(file, line, col, severity, message))
        }
        return result
    }
}

class UnconfiguredBackend : ExecutionBackend {
    override val id: String = "unconfigured"
    override val displayName: String = "Sin motor de compilación"

    override fun availabilityFor(language: LanguageSupport): BackendAvailability =
        BackendAvailability.TOOLCHAIN_MISSING

    override fun compileAndRun(
        language: LanguageSupport,
        activeTab: TabSessionManager.OpenTab?,
        currentTreeUri: Uri?,
        currentRootDir: File?,
        profileFlags: String,
        onLog: (String) -> Unit,
        onBusyChanged: (Boolean) -> Unit,
        onResult: (BuildResult) -> Unit
    ) {
        onBusyChanged(true)
        try {
            val msg = "[WARN] ${language.displayName} está habilitado para editar, pero no hay " +
                "toolchain/motor local instalado en esta build (flags: $profileFlags).\n" +
                "[INFO] Usa compilación externa (PC/CI) o instala una build/módulo con soporte nativo.\n"
            onLog(msg)
            onResult(BuildResult(exitCode = 127, stderr = msg))
        } finally {
            onBusyChanged(false)
        }
    }
}

class RoutingExecutionBackend(
    private val backends: List<ExecutionBackend>,
    private val fallback: ExecutionBackend = UnconfiguredBackend()
) : ExecutionBackend {
    override val id: String = "router"
    override val displayName: String = "Router de compilación"

    private var activeDelegate: ExecutionBackend = fallback

    override fun availabilityFor(language: LanguageSupport): BackendAvailability {
        val statuses = backends.map { it.availabilityFor(language) }
        return when {
            statuses.contains(BackendAvailability.READY) -> BackendAvailability.READY
            statuses.contains(BackendAvailability.TOOLCHAIN_MISSING) -> BackendAvailability.TOOLCHAIN_MISSING
            else -> BackendAvailability.UNSUPPORTED_LANGUAGE
        }
    }

    override fun compileAndRun(
        language: LanguageSupport,
        activeTab: TabSessionManager.OpenTab?,
        currentTreeUri: Uri?,
        currentRootDir: File?,
        profileFlags: String,
        onLog: (String) -> Unit,
        onBusyChanged: (Boolean) -> Unit,
        onResult: (BuildResult) -> Unit
    ) {
        val delegate = backends.firstOrNull { it.availabilityFor(language) == BackendAvailability.READY }
            ?: fallback
        activeDelegate = delegate
        delegate.compileAndRun(
            language = language,
            activeTab = activeTab,
            currentTreeUri = currentTreeUri,
            currentRootDir = currentRootDir,
            profileFlags = profileFlags,
            onLog = onLog,
            onBusyChanged = onBusyChanged,
            onResult = onResult
        )
    }

    override fun cancel() {
        activeDelegate.cancel()
    }

    override fun release() {
        backends.forEach { it.release() }
        fallback.release()
    }
}
