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
    private val nativeLibraryDir: String? = null,
    private val toolchainResolver: () -> File? = { null }
) : ExecutionBackend {

    override val id: String = "local-cpp"
    override val displayName: String = "Toolchain C/C++ local"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()

    @Volatile
    private var currentProcess: Process? = null

    @Volatile
    private var cancelledByUser = false

    override fun availabilityFor(language: LanguageSupport): BackendAvailability {
        if (language.id != "cpp" && language.id != "c") {
            return BackendAvailability.UNSUPPORTED_LANGUAGE
        }
        return if (resolveCompilerBinary(language.id) != null) {
            BackendAvailability.READY
        } else {
            BackendAvailability.TOOLCHAIN_MISSING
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
        val compiler = resolveCompilerBinary(language.id)
        if (compiler == null) {
            val msg = "[WARN] Toolchain de ${language.displayName} no encontrado en esta build.\n" +
                "[INFO] El código puede editarse, pero la compilación local está deshabilitada.\n"
            onBusyChanged(true)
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

        cancelledByUser = false
        mainHandler.post { onBusyChanged(true) }

        executor.execute {
            val startMs = System.currentTimeMillis()
            val result = executePipeline(compiler, request, onLog, startMs)
            mainHandler.post {
                onBusyChanged(false)
                onResult(result)
            }
        }
    }

    private fun resolveCompilerBinary(languageId: String): File? {
        val binName = if (languageId == "c") "clang" else "clang++"
        val candidates = buildList {
            toolchainResolver()?.let { add(File(it, "bin/$binName")) }
            add(File(appFilesDir, "toolchains/llvm/bin/$binName"))
            nativeLibraryDir?.let { add(File(it, "lib$binName.so")) }
        }
        return candidates.firstOrNull { it.exists() && it.canExecute() }
    }

    private fun executePipeline(
        compiler: File,
        request: BuildRequest,
        onLog: (String) -> Unit,
        startMs: Long
    ): BuildResult {
        val cacheDir = File(appFilesDir, "build_cache/${sha256(request.workspaceDir.absolutePath)}").apply {
            mkdirs()
        }
        val safeName = request.fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val sourceFile = File(cacheDir, safeName).apply { writeText(request.sourceContent) }

        val contentHash = sha256("${request.languageId}|${request.flags}|${request.sourceContent}")
        val objFile = File(cacheDir, "$contentHash.o")
        val binFile = File(cacheDir, "$contentHash.bin")

        val allDiagnostics = ArrayList<com.example.cppeditor.language.BuildDiagnostic>()
        val combinedLogs = StringBuilder()

        // 1. Compilar a objeto (con caché)
        if (!objFile.exists()) {
            val compileCmd = buildList {
                add(compiler.absolutePath)
                if (request.languageId == "cpp") add("-std=c++17")
                addAll(request.flags.split(" ").filter { it.isNotBlank() })
                add("-c")
                add(sourceFile.absolutePath)
                add("-o")
                add(objFile.absolutePath)
            }
            postLog(onLog, "[CC] ${request.fileName} (${request.flags})\n")
            val cc = runProcess(compileCmd, request.workspaceDir, request.timeoutSeconds)
            combinedLogs.append(cc.output)
            allDiagnostics.addAll(CompilerDiagnosticParser.parse(cc.output))

            if (cc.timedOut) {
                val msg = "error: compilación cancelada por timeout (${request.timeoutSeconds}s)\n"
                postLog(onLog, msg)
                return BuildResult(124, stderr = msg, durationMs = elapsed(startMs))
            }
            if (cc.output.isNotBlank()) postLog(onLog, cc.output)
            if (cc.exitCode != 0) {
                postLog(onLog, "[ERROR] Falló la compilación (exit ${cc.exitCode})\n")
                return BuildResult(
                    exitCode = cc.exitCode,
                    stderr = cc.output,
                    durationMs = elapsed(startMs),
                    diagnostics = allDiagnostics
                )
            }
        } else {
            postLog(onLog, "[INFO] Caché de objeto reutilizada: ${objFile.name}\n")
        }

        // 2. Enlazar ejecutable
        val linkCmd = listOf(
            compiler.absolutePath,
            objFile.absolutePath,
            "-o",
            binFile.absolutePath
        )
        postLog(onLog, "[LD] ${binFile.name}\n")
        val ld = runProcess(linkCmd, request.workspaceDir, request.timeoutSeconds)
        combinedLogs.append(ld.output)
        allDiagnostics.addAll(CompilerDiagnosticParser.parse(ld.output))

        if (ld.timedOut) {
            val msg = "error: enlace cancelado por timeout (${request.timeoutSeconds}s)\n"
            postLog(onLog, msg)
            return BuildResult(124, stderr = msg, durationMs = elapsed(startMs))
        }
        if (ld.output.isNotBlank()) postLog(onLog, ld.output)
        if (ld.exitCode != 0) {
            postLog(onLog, "[ERROR] Falló el enlace (exit ${ld.exitCode})\n")
            return BuildResult(
                exitCode = ld.exitCode,
                stderr = ld.output,
                durationMs = elapsed(startMs),
                diagnostics = allDiagnostics
            )
        }

        // 3. Ejecutar binario de consola (nota: en Android 10+ W^X puede bloquear exec() directo)
        postLog(onLog, "$ ./${binFile.name}\n")
        val run = runProcess(listOf(binFile.absolutePath), request.workspaceDir, request.timeoutSeconds)
        combinedLogs.append(run.output)

        if (run.timedOut) {
            val msg = "error: ejecución cancelada por timeout (${request.timeoutSeconds}s)\n"
            postLog(onLog, msg)
            return BuildResult(124, stderr = msg, durationMs = elapsed(startMs))
        }
        if (run.output.isNotBlank()) postLog(onLog, run.output)
        postLog(
            onLog,
            if (run.exitCode == 0) "[SUCCESS] Finalizó con código 0 (${elapsed(startMs)} ms)\n"
            else "[ERROR] Finalizó con código ${run.exitCode} (${elapsed(startMs)} ms)\n"
        )

        return BuildResult(
            exitCode = run.exitCode,
            stdout = run.output,
            durationMs = elapsed(startMs),
            diagnostics = allDiagnostics,
            artifactPath = binFile.absolutePath
        )
    }

    private data class ProcOutput(val exitCode: Int, val output: String, val timedOut: Boolean)

    private fun runProcess(cmd: List<String>, workDir: File, timeoutSeconds: Long): ProcOutput {
        val process = ProcessBuilder(cmd)
            .directory(workDir)
            .redirectErrorStream(true)
            .start()
        currentProcess = process

        val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
        val output = runCatching {
            process.inputStream.bufferedReader().use { it.readText() }
        }.getOrDefault("")

        currentProcess = null
        if (!finished) {
            process.destroyForcibly()
            return ProcOutput(exitCode = 124, output = output, timedOut = true)
        }
        val code = if (cancelledByUser) 130 else process.exitValue()
        return ProcOutput(exitCode = code, output = output, timedOut = false)
    }

    private fun postLog(onLog: (String) -> Unit, text: String) {
        mainHandler.post { onLog(text) }
    }

    private fun elapsed(startMs: Long): Long = System.currentTimeMillis() - startMs

    private fun sha256(input: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    override fun cancel() {
        cancelledByUser = true
        currentProcess?.destroyForcibly()
        currentProcess = null
    }

    override fun release() {
        cancel()
        executor.shutdownNow()
    }
}
