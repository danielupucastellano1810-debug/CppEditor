package com.example.cppeditor.languages.cpp

import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.example.cppeditor.TabSessionManager
import com.example.cppeditor.language.BackendAvailability
import com.example.cppeditor.language.BuildRequest
import com.example.cppeditor.language.BuildResult
import com.example.cppeditor.language.CompilerDiagnosticParser
import com.example.cppeditor.language.ExecutionBackend
import com.example.cppeditor.language.LanguageSupport
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class LocalCppBackend(
    private val appFilesDir: File,
    private val toolchainResolver: () -> File? = { null }
) : ExecutionBackend {

    override val id: String = "local-cpp"
    override val displayName: String = "Toolchain C/C++ local"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()

    @Volatile
    private var currentProcess: Process? = null

    override fun availabilityFor(language: LanguageSupport): BackendAvailability {
        if (language.id != "cpp" && language.id != "c") {
            return BackendAvailability.UNSUPPORTED_LANGUAGE
        }
        val compiler = resolveCompilerBinary(language.id)
        return if (compiler != null) BackendAvailability.READY else BackendAvailability.TOOLCHAIN_MISSING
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
        val compiler = resolveCompilerBinary(language.id)
        if (compiler == null) {
            onBusyChanged(true)
            val msg = "[WARN] Toolchain de ${language.displayName} no encontrado en esta build.\n" +
                "[INFO] El código puede editarse, pero la compilación local está deshabilitada.\n"
            onLog(msg)
            onBusyChanged(false)
            onResult(BuildResult(exitCode = 127, stderr = msg))
            return
        }

        val fileName = activeTab?.title ?: activeTab?.localFile?.name ?: "main.cpp"
        val source = activeTab?.content
            ?: activeTab?.localFile?.let { runCatching { it.readText() }.getOrNull() }
            ?: ""
        val workspaceDir = activeTab?.localFile?.parentFile
            ?: currentRootDir
            ?: File(appFilesDir, "workspace").apply { mkdirs() }

        val request = BuildRequest(
            languageId = language.id,
            fileName = fileName,
            sourceContent = source,
            workspaceDir = workspaceDir,
            flags = profileFlags,
            timeoutSeconds = 20L
        )

        mainHandler.post { onBusyChanged(true) }
        executor.execute {
            val start = System.currentTimeMillis()
            val result = runCompileStep(compiler, request, onLog, start)
            mainHandler.post {
                onBusyChanged(false)
                onResult(result)
            }
        }
    }

    private fun resolveCompilerBinary(languageId: String): File? {
        val root = toolchainResolver() ?: return null
        val binName = if (languageId == "c") "clang" else "clang++"
        val candidate = File(root, "bin/$binName")
        return candidate.takeIf { it.exists() && it.canExecute() }
    }

    private fun runCompileStep(
        compiler: File,
        request: BuildRequest,
        onLog: (String) -> Unit,
        startMs: Long
    ): BuildResult {
        val cacheDir = File(appFilesDir, "build_cache/${sha256(request.workspaceDir.absolutePath)}").apply {
            mkdirs()
        }
        val sourceFile = File(cacheDir, request.fileName).apply {
            parentFile?.mkdirs()
            writeText(request.sourceContent)
        }
        val objFile = File(cacheDir, "${sha256(request.fileName + request.flags + request.sourceContent)}.o")

        val cmd = buildList {
            add(compiler.absolutePath)
            if (request.languageId == "cpp") add("-std=c++17")
            addAll(request.flags.split(" ").filter { it.isNotBlank() })
            add("-c")
            add(sourceFile.absolutePath)
            add("-o")
            add(objFile.absolutePath)
        }

        mainHandler.post { onLog("[CC] ${request.fileName} (${request.flags})\n") }

        val process = ProcessBuilder(cmd)
            .directory(request.workspaceDir)
            .redirectErrorStream(false)
            .start()
        currentProcess = process

        val finished = process.waitFor(request.timeoutSeconds, TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
            currentProcess = null
            val msg = "error: compilación cancelada por timeout (${request.timeoutSeconds}s)\n"
            mainHandler.post { onLog(msg) }
            return BuildResult(
                exitCode = 124,
                stderr = msg,
                durationMs = System.currentTimeMillis() - startMs
            )
        }

        val stdout = process.inputStream.bufferedReader().use { it.readText() }
        val stderr = process.errorStream.bufferedReader().use { it.readText() }
        val exitCode = process.exitValue()
        currentProcess = null

        val combined = buildString {
            if (stdout.isNotBlank()) append(stdout)
            if (stderr.isNotBlank()) append(stderr)
        }
        val diagnostics = CompilerDiagnosticParser.parse(combined)

        mainHandler.post {
            if (combined.isNotBlank()) onLog(combined)
            if (exitCode == 0) {
                onLog("[SUCCESS] Objeto generado: ${objFile.name}\n")
            } else {
                onLog("[ERROR] Falló la compilación (exit $exitCode)\n")
            }
        }

        return BuildResult(
            exitCode = exitCode,
            stdout = stdout,
            stderr = stderr,
            durationMs = System.currentTimeMillis() - startMs,
            diagnostics = diagnostics,
            artifactPath = if (exitCode == 0) objFile.absolutePath else null
        )
    }

    private fun sha256(input: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    override fun cancel() {
        currentProcess?.destroyForcibly()
        currentProcess = null
    }

    override fun release() {
        cancel()
        executor.shutdownNow()
    }
}
