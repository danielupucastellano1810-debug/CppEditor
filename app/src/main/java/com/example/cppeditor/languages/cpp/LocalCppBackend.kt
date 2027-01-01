package com.example.cppeditor.languages.cpp

import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.example.cppeditor.TabSessionManager
import com.example.cppeditor.language.BackendAvailability
import com.example.cppeditor.language.BuildDiagnostic
import com.example.cppeditor.language.BuildRequest
import com.example.cppeditor.language.BuildResult
import com.example.cppeditor.language.CompilerDiagnosticParser
import com.example.cppeditor.language.ExecutionBackend
import com.example.cppeditor.language.LanguageSupport
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class LocalCppBackend(
    private val appFilesDir: File,
    private val nativeLibraryDir: String? = null,
    private val toolchainResolver: () -> File? = { null },
    private val targetTriple: String = "armv7a-linux-androideabi24",
    private val sysrootResolver: () -> File? = { defaultSysrootDir(appFilesDir) },
    private val autoInstallSysroot: Boolean = true
) : ExecutionBackend {

    override val id: String = "local-cpp"
    override val displayName: String = "Toolchain C/C++ local"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()

    @Volatile
    private var currentProcess: Process? = null

    @Volatile
    private var cancelledByUser = false

    data class CandidateProbe(
        val source: String,
        val path: String,
        val exists: Boolean,
        val isFile: Boolean,
        val canExecute: Boolean
    )

    companion object {
        fun defaultSysrootDir(appFilesDir: File): File? {
            val candidates = listOf(
                File(appFilesDir, "sysroot"),
                File(appFilesDir, "toolchains/llvm/sysroot")
            )
            return candidates.firstOrNull { it.exists() && it.isDirectory }
        }
    }

    private fun normalizedTargetTriple(): String {
        val trimmed = targetTriple.trim()
        return if (trimmed.isEmpty() || trimmed.equals("unknown", ignoreCase = true)) {
            "armv7a-linux-androideabi24"
        } else {
            trimmed
        }
    }

    private fun findClangResourceDir(sysroot: File?): File? {
        val candidates = buildList {
            if (sysroot != null) {
                add(File(sysroot, "clang-resource-dir"))
                add(File(sysroot, "lib/clang"))
            }
            add(File(appFilesDir, "clang-resource-dir"))
            add(File(appFilesDir, "toolchains/llvm/lib/clang"))
        }

        for (base in candidates) {
            if (!base.isDirectory) continue
            if (File(base, "include/stdarg.h").isFile) return base
            val versioned = base.listFiles()
                ?.filter { it.isDirectory && File(it, "include/stdarg.h").isFile }
                ?.maxByOrNull { it.name }
            if (versioned != null) return versioned
        }
        return null
    }

    fun inspectToolchain(languageId: String = "cpp"): List<CandidateProbe> {
        val binName = if (languageId == "c") "clang" else "clang++"
        val nativeCandidates = if (languageId == "c") {
            listOf("libclang.so", "libclang_bin.so")
        } else {
            listOf("libclang++.so", "libclangpp_bin.so", "libclang.so", "libclang_bin.so")
        }
        val probes = ArrayList<CandidateProbe>()

        toolchainResolver()?.let { dir ->
            val binTarget = File(dir, "bin/$binName")
            probes.add(
                CandidateProbe(
                    source = "resolver/override",
                    path = binTarget.absolutePath,
                    exists = binTarget.exists(),
                    isFile = binTarget.isFile,
                    canExecute = binTarget.canExecute()
                )
            )
            nativeCandidates.forEach { libName ->
                val libTarget = File(dir, libName)
                if (libTarget.exists()) {
                    probes.add(
                        CandidateProbe(
                            source = "resolver/jni",
                            path = libTarget.absolutePath,
                            exists = libTarget.exists(),
                            isFile = libTarget.isFile,
                            canExecute = libTarget.canExecute()
                        )
                    )
                }
            }
        }

        val installed = File(appFilesDir, "toolchains/llvm/bin/$binName")
        probes.add(
            CandidateProbe(
                source = "filesDir",
                path = installed.absolutePath,
                exists = installed.exists(),
                isFile = installed.isFile,
                canExecute = installed.canExecute()
            )
        )

        if (!nativeLibraryDir.isNullOrBlank()) {
            nativeCandidates.forEach { libName ->
                val nativeBin = File(nativeLibraryDir, libName)
                probes.add(
                    CandidateProbe(
                        source = "nativeLibraryDir",
                        path = nativeBin.absolutePath,
                        exists = nativeBin.exists(),
                        isFile = nativeBin.isFile,
                        canExecute = nativeBin.canExecute()
                    )
                )
            }
        }

        return probes
    }

    fun cacheSizeBytes(): Long {
        val root = File(appFilesDir, "build_cache")
        if (!root.exists()) return 0L
        return root.walkTopDown()
            .filter { it.isFile }
            .sumOf { it.length() }
    }

    fun clearBuildCache(keepLatestFiles: Int = 0): Int {
        val root = File(appFilesDir, "build_cache")
        if (!root.exists()) return 0

        val files = root.walkTopDown()
            .filter { it.isFile }
            .sortedByDescending { it.lastModified() }
            .toList()

        val toDelete = if (keepLatestFiles > 0) files.drop(keepLatestFiles) else files
        var deleted = 0
        for (file in toDelete) {
            if (file.delete()) deleted++
        }

        root.walkTopDown()
            .filter { it.isDirectory && it != root }
            .toList()
            .sortedByDescending { it.absolutePath.length }
            .forEach { dir ->
                if (dir.listFiles().isNullOrEmpty()) dir.delete()
            }
        return deleted
    }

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
            val probes = inspectToolchain(language.id)
            val details = probes.joinToString("\n") { p ->
                "  - [${p.source}] ${p.path} (exists=${p.exists}, exec=${p.canExecute})"
            }
            val sysrootStatus = sysrootResolver()?.absolutePath ?: "no detectado"
            val msg = "[WARN] Toolchain de ${language.displayName} no encontrado en esta build.\n" +
                "[INFO] Sysroot opcional: $sysrootStatus\n" +
                "[INFO] Rutas comprobadas:\n$details\n"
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
            val result = try {
                executePipeline(compiler, request, onLog, startMs)
            } catch (e: Exception) {
                val msg = "[ERROR] Fallo interno en pipeline de compilación: ${e.message}\n"
                postLog(onLog, msg)
                BuildResult(exitCode = 1, stderr = msg, durationMs = elapsed(startMs))
            }
            mainHandler.post {
                onBusyChanged(false)
                onResult(result)
            }
        }
    }

    private fun resolveCompilerBinary(languageId: String): File? {
        val probe = inspectToolchain(languageId)
            .firstOrNull { it.exists && it.isFile && it.canExecute }
        return probe?.let { File(it.path) }
    }

    private fun ensureSysroot(onLog: (String) -> Unit): File? {
        val existing = sysrootResolver()
        if (existing != null && existing.exists() && existing.isDirectory) {
            return existing
        }
        if (!autoInstallSysroot) return null

        val installer = SysrootInstaller(appFilesDir)
        if (installer.isInstalled()) {
            return defaultSysrootDir(appFilesDir)
        }

        val installResult = installer.installIfNeeded { status ->
            postLog(onLog, "[SYSROOT] $status\n")
        }
        installResult.onFailure { err ->
            postLog(onLog, "[WARN] No se pudo instalar sysroot automáticamente: ${err.message}\n")
        }
        return sysrootResolver() ?: defaultSysrootDir(appFilesDir)
    }

    private fun buildTargetFlags(): List<String> =
        listOf("--target=${normalizedTargetTriple()}")

    private fun buildSysrootFlags(
        sysroot: File?,
        languageId: String,
        onLog: (String) -> Unit
    ): List<String> {
        if (sysroot == null || !sysroot.exists() || !sysroot.isDirectory) return emptyList()

        val flags = ArrayList<String>()
        flags.add("--sysroot=${sysroot.absolutePath}")

        val resourceDir = findClangResourceDir(sysroot)
        if (resourceDir != null) {
            flags.add("-resource-dir")
            flags.add(resourceDir.absolutePath)
        } else {
            postLog(onLog, "[WARN] No se encontró resource-dir de Clang con stdarg.h\n")
        }

        if (languageId == "cpp") {
            val cxxCandidates = listOf(
                File(sysroot, "include/c++/v1"),
                File(sysroot, "usr/include/c++/v1")
            )
            cxxCandidates.firstOrNull { it.isDirectory }?.let { cxxInclude ->
                flags.add("-stdlib=libc++")
                flags.add("-isystem")
                flags.add(cxxInclude.absolutePath)
            }
        }

        return flags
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

        val effectiveTarget = normalizedTargetTriple()
        val sysrootDir = ensureSysroot(onLog)
        val sysrootKey = sysrootDir?.absolutePath ?: "none"
        val contentHash = sha256(
            "${request.languageId}|$effectiveTarget|$sysrootKey|${request.flags}|${request.sourceContent}"
        )
        val objFile = File(cacheDir, "$contentHash.o")
        val binFile = File(cacheDir, "$contentHash.bin")

        val allDiagnostics = ArrayList<BuildDiagnostic>()
        val stdoutBuilder = StringBuilder()
        val stderrBuilder = StringBuilder()

        if (sysrootDir != null) {
            postLog(onLog, "[INFO] Usando sysroot: ${sysrootDir.absolutePath}\n")
        }

        if (!objFile.exists() || objFile.length() == 0L) {
            objFile.delete()
            val compileCmd = buildList {
                add(compiler.absolutePath)
                if (request.languageId == "cpp") add("-std=c++17")
                addAll(buildTargetFlags())
                addAll(buildSysrootFlags(sysrootDir, request.languageId, onLog))
                addAll(request.flags.split(" ").filter { it.isNotBlank() })
                add("-c")
                add(sourceFile.absolutePath)
                add("-o")
                add(objFile.absolutePath)
            }
            postLog(onLog, "[CC] ${request.fileName} (${request.flags})\n")
            val cc = runProcessSafe(compileCmd, request.workspaceDir, request.timeoutSeconds, onLog)
            stdoutBuilder.append(cc.stdout)
            stderrBuilder.append(cc.stderr)
            allDiagnostics.addAll(CompilerDiagnosticParser.parse(cc.stderr + "\n" + cc.stdout))

            if (cc.timedOut) {
                val msg = "error: compilación cancelada por timeout (${request.timeoutSeconds}s)\n"
                postLog(onLog, msg)
                return BuildResult(124, stdout = stdoutBuilder.toString(), stderr = stderrBuilder.toString() + msg, durationMs = elapsed(startMs))
            }
            if (cc.stdout.isNotBlank()) postLog(onLog, cc.stdout)
            if (cc.stderr.isNotBlank()) postLog(onLog, cc.stderr)
            if (cc.exitCode != 0) {
                objFile.delete()
                postLog(onLog, "[ERROR] Falló la compilación (exit ${cc.exitCode})\n")
                return BuildResult(
                    exitCode = cc.exitCode,
                    stdout = stdoutBuilder.toString(),
                    stderr = stderrBuilder.toString(),
                    durationMs = elapsed(startMs),
                    diagnostics = allDiagnostics
                )
            }
        } else {
            postLog(onLog, "[INFO] Caché de objeto reutilizada: ${objFile.name}\n")
        }

        val linkCmd = buildList {
            add(compiler.absolutePath)
            addAll(buildTargetFlags())
            addAll(buildSysrootFlags(sysrootDir, request.languageId, onLog))
            add(objFile.absolutePath)
            add("-o")
            add(binFile.absolutePath)
        }
        postLog(onLog, "[LD] ${binFile.name}\n")
        var ld = runProcessSafe(linkCmd, request.workspaceDir, request.timeoutSeconds, onLog)

        val lldSo = nativeLibraryDir?.let { dir ->
            listOf("libld_lld.so", "liblld_bin.so")
                .map { File(dir, it) }
                .firstOrNull { it.exists() }
        }
        val driverCouldNotExecuteLinker = ld.exitCode != 0 &&
            (ld.stderr.contains("doesn't exist", ignoreCase = true) ||
                ld.stderr.contains("could not be executed", ignoreCase = true) ||
                ld.stderr.contains("due to signal", ignoreCase = true))

        if (driverCouldNotExecuteLinker && lldSo != null) {
            postLog(onLog, "[INFO] Reintentando enlace directo con ${lldSo.name}...\n")
            val directLldCmd = buildDirectLldCommand(lldSo, sysrootDir, request.languageId, objFile, binFile)
            ld = runProcessSafe(directLldCmd, request.workspaceDir, request.timeoutSeconds, onLog)

            if (ld.exitCode != 0 && LldBridge.isAvailable()) {
                val bridgeArgs = directLldCmd.drop(1).toTypedArray()
                postLog(onLog, "[INFO] Reintentando enlace vía LldBridge (argv[0]=ld.lld)...\n")
                postLog(onLog, "[LD-ARGS] ld.lld ${bridgeArgs.joinToString(" ")}\n")

                val errFile = File(appFilesDir, "lld_bridge_error.txt")
                val stderrFile = File(appFilesDir, "lld_stderr.txt")
                if (errFile.exists()) errFile.delete()
                if (stderrFile.exists()) stderrFile.delete()

                val rc = LldBridge.runLdLld(lldSo.absolutePath, bridgeArgs, appFilesDir.absolutePath)
                val bridgeErr = if (rc != 0 && errFile.exists()) {
                    errFile.readText().trim().takeIf { it.isNotEmpty() }
                } else {
                    null
                }
                val lldStderr = if (stderrFile.exists()) {
                    stderrFile.readText().trim().takeIf { it.isNotEmpty() }
                } else {
                    null
                }

                val detail = buildString {
                    if (ld.stderr.isNotBlank()) append(ld.stderr.trim()).append('\n')
                    if (rc != 0) {
                        append("[LldBridge] exit=$rc")
                        if (bridgeErr != null) append(" ($bridgeErr)")
                        if (lldStderr != null) append("\n$lldStderr")
                    }
                }
                ld = ProcOutput(
                    exitCode = rc,
                    stdout = ld.stdout,
                    stderr = detail,
                    timedOut = false
                )
            }
        }

        stdoutBuilder.append(ld.stdout)
        stderrBuilder.append(ld.stderr)
        allDiagnostics.addAll(CompilerDiagnosticParser.parse(ld.stderr + "\n" + ld.stdout))

        if (ld.timedOut) {
            val msg = "error: enlace cancelado por timeout (${request.timeoutSeconds}s)\n"
            postLog(onLog, msg)
            return BuildResult(124, stdout = stdoutBuilder.toString(), stderr = stderrBuilder.toString() + msg, durationMs = elapsed(startMs))
        }
        if (ld.stdout.isNotBlank()) postLog(onLog, ld.stdout)
        if (ld.stderr.isNotBlank()) postLog(onLog, ld.stderr)
        if (ld.exitCode != 0) {
            postLog(onLog, "[ERROR] Falló el enlace (exit ${ld.exitCode})\n")
            return BuildResult(
                exitCode = ld.exitCode,
                stdout = stdoutBuilder.toString(),
                stderr = stderrBuilder.toString(),
                durationMs = elapsed(startMs),
                diagnostics = allDiagnostics
            )
        }

        if (!binFile.canExecute()) {
            binFile.setExecutable(true, true)
        }

        postLog(onLog, "$ ./${binFile.name}\n")
        val run = runProcessSafe(listOf(binFile.absolutePath), request.workspaceDir, request.timeoutSeconds, onLog)
        stdoutBuilder.append(run.stdout)
        stderrBuilder.append(run.stderr)

        if (run.timedOut) {
            val msg = "error: ejecución cancelada por timeout (${request.timeoutSeconds}s)\n"
            postLog(onLog, msg)
            return BuildResult(124, stdout = stdoutBuilder.toString(), stderr = stderrBuilder.toString() + msg, durationMs = elapsed(startMs))
        }
        if (run.stdout.isNotBlank()) postLog(onLog, run.stdout)
        if (run.stderr.isNotBlank()) postLog(onLog, run.stderr)
        postLog(
            onLog,
            if (run.exitCode == 0) "[SUCCESS] Finalizó con código 0 (${elapsed(startMs)} ms)\n"
            else "[ERROR] Finalizó con código ${run.exitCode} (${elapsed(startMs)} ms)\n"
        )

        return BuildResult(
            exitCode = run.exitCode,
            stdout = stdoutBuilder.toString(),
            stderr = stderrBuilder.toString(),
            durationMs = elapsed(startMs),
            diagnostics = allDiagnostics,
            artifactPath = binFile.absolutePath
        )
    }

    private fun buildDirectLldCommand(
        lldSo: File,
        sysroot: File?,
        languageId: String,
        objFile: File,
        binFile: File
    ): List<String> {
        val abiRoot = sysroot?.let { File(it, "usr/lib/arm-linux-androideabi") }?.takeIf { it.isDirectory }
        val apiDir = sysroot?.let { File(it, "usr/lib/arm-linux-androideabi/24") }?.takeIf { it.isDirectory }
        val libDir = apiDir ?: abiRoot

        val crtBegin = listOfNotNull(apiDir, abiRoot)
            .map { File(it, "crtbegin_dynamic.o") }
            .firstOrNull { it.exists() }
        val crtEnd = listOfNotNull(apiDir, abiRoot)
            .map { File(it, "crtend_android.o") }
            .firstOrNull { it.exists() }

        val hasSharedLibCpp = listOfNotNull(apiDir, abiRoot)
            .any { File(it, "libc++_shared.so").exists() }
        val hasStaticLibCpp = listOfNotNull(apiDir, abiRoot)
            .any { File(it, "libc++_static.a").exists() }

        return buildList {
            add(lldSo.absolutePath)
            add("--hash-style=both")
            add("--eh-frame-hdr")
            add("-m")
            add("armelf_linux_eabi")
            add("-dynamic-linker")
            add("/system/bin/linker")
            crtBegin?.let { add(it.absolutePath) }
            apiDir?.let { add("-L${it.absolutePath}") }
            if (abiRoot != null && abiRoot != apiDir) {
                add("-L${abiRoot.absolutePath}")
            }
            add(objFile.absolutePath)
            if (languageId == "cpp") {
                when {
                    hasSharedLibCpp -> add("-lc++_shared")
                    hasStaticLibCpp -> {
                        add("-lc++_static")
                        add("-lc++abi")
                    }
                }
            }
            add("-lc")
            add("-lm")
            add("-ldl")
            crtEnd?.let { add(it.absolutePath) }
            add("-o")
            add(binFile.absolutePath)
        }
    }

    private data class ProcOutput(
        val exitCode: Int,
        val stdout: String,
        val stderr: String,
        val timedOut: Boolean
    )

    private fun runProcessSafe(
        cmd: List<String>,
        workDir: File,
        timeoutSeconds: Long,
        onLog: (String) -> Unit
    ): ProcOutput {
        return try {
            runProcess(cmd, workDir, timeoutSeconds)
        } catch (e: Exception) {
            val errMsg = "[ERROR] No se pudo lanzar ${cmd.firstOrNull().orEmpty()}: ${e.message}\n"
            postLog(onLog, errMsg)
            ProcOutput(exitCode = 126, stdout = "", stderr = errMsg, timedOut = false)
        }
    }

    private fun runProcess(cmd: List<String>, workDir: File, timeoutSeconds: Long): ProcOutput {
        val process = ProcessBuilder(cmd)
            .directory(workDir)
            .redirectErrorStream(false)
            .start()
        currentProcess = process

        val ioPool = Executors.newFixedThreadPool(2)
        val outFuture = ioPool.submit(Callable {
            runCatching { process.inputStream.bufferedReader().use { it.readText() } }.getOrDefault("")
        })
        val errFuture = ioPool.submit(Callable {
            runCatching { process.errorStream.bufferedReader().use { it.readText() } }.getOrDefault("")
        })

        val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
        }

        val stdout = runCatching { outFuture.get(2, TimeUnit.SECONDS) }.getOrDefault("")
        val stderr = runCatching { errFuture.get(2, TimeUnit.SECONDS) }.getOrDefault("")
        ioPool.shutdownNow()
        currentProcess = null

        if (!finished) {
            return ProcOutput(exitCode = 124, stdout = stdout, stderr = stderr, timedOut = true)
        }
        val code = if (cancelledByUser) 130 else process.exitValue()
        return ProcOutput(exitCode = code, stdout = stdout, stderr = stderr, timedOut = false)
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
