package com.example.cppeditor.languages.cpp

import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

class SysrootInstaller(
    private val appFilesDir: File,
    private val releaseAssetUrl: String = DEFAULT_RELEASE_ASSET_URL
) {
    companion object {
        const val DEFAULT_RELEASE_ASSET_URL =
            "https://github.com/danielupucastellano1810-debug/CppEditor/releases/download/" +
                "sysroot-armeabi-v7a-api24-r1/android-sysroot-armeabi-v7a-api24.zip"
    }

    private val sysrootDir: File = File(appFilesDir, "sysroot")
    private val readyMarker: File = File(sysrootDir, ".ready")

    fun isInstalled(): Boolean {
        return readyMarker.exists() && File(sysrootDir, "usr/include").isDirectory
    }

    fun installIfNeeded(
        forceReinstall: Boolean = false,
        onProgress: (String) -> Unit = {}
    ): Result<File> {
        if (!forceReinstall && isInstalled()) {
            return Result.success(sysrootDir)
        }

        return runCatching {
            val cacheDir = File(appFilesDir, "sysroot_tmp").apply { mkdirs() }
            val zipFile = File(cacheDir, "android-sysroot-armeabi-v7a-api24.zip")
            val stagingDir = File(cacheDir, "extracted")

            if (stagingDir.exists()) stagingDir.deleteRecursively()
            stagingDir.mkdirs()

            onProgress("Descargando sysroot desde GitHub Releases...")
            downloadFile(releaseAssetUrl, zipFile)

            onProgress("Extrayendo sysroot...")
            unzipSafely(zipFile, stagingDir)

            val nestedSysroot = File(stagingDir, "sysroot")
            val sourceDir = if (nestedSysroot.isDirectory) nestedSysroot else stagingDir

            if (sysrootDir.exists()) sysrootDir.deleteRecursively()
            sysrootDir.parentFile?.mkdirs()

            if (!sourceDir.renameTo(sysrootDir)) {
                sourceDir.copyRecursively(sysrootDir, overwrite = true)
            }

            if (!File(sysrootDir, "usr/include").isDirectory) {
                error("El ZIP no contiene usr/include dentro de sysroot")
            }

            readyMarker.writeText("ok\n")
            zipFile.delete()
            stagingDir.deleteRecursively()
            onProgress("Sysroot listo en ${sysrootDir.absolutePath}")
            sysrootDir
        }
    }

    private fun downloadFile(urlString: String, outFile: File) {
        var currentUrl = urlString
        var redirects = 0

        while (redirects < 5) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 20_000
                readTimeout = 60_000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "CppEditor-SysrootInstaller")
            }
            conn.connect()
            val code = conn.responseCode

            if (code in 300..399) {
                val location = conn.getHeaderField("Location") ?: error("Redirección sin Location ($code)")
                currentUrl = URL(URL(currentUrl), location).toString()
                conn.disconnect()
                redirects++
                continue
            }

            if (code !in 200..299) {
                conn.disconnect()
                error("Error descargando sysroot: HTTP $code")
            }

            BufferedInputStream(conn.inputStream).use { input ->
                FileOutputStream(outFile).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                    }
                    output.flush()
                }
            }
            conn.disconnect()
            return
        }
        error("Demasiadas redirecciones al descargar el sysroot")
    }

    private fun unzipSafely(zipFile: File, destDir: File) {
        val canonicalDest = destDir.canonicalPath
        ZipInputStream(BufferedInputStream(zipFile.inputStream())).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val outFile = File(destDir, entry.name)
                val canonicalOut = outFile.canonicalPath
                if (!canonicalOut.startsWith(canonicalDest + File.separator) && canonicalOut != canonicalDest) {
                    error("Entrada ZIP insegura: ${entry.name}")
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = zip.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                        }
                        output.flush()
                    }
                }
                zip.closeEntry()
            }
        }
    }
}
