package com.example.cppeditor.packages

import java.io.File
import java.security.MessageDigest

data class PackageManifest(
    val id: String,
    val version: Int,
    val sha256: String,
    val entryFile: String
)

object DeclarativePackageLoader {

    fun verifyAndRead(packageDir: File, manifest: PackageManifest): String? {
        val target = File(packageDir, manifest.entryFile)
        if (!target.exists() || !target.isFile) return null
        val bytes = target.readBytes()
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }
        if (!digest.equals(manifest.sha256, ignoreCase = true)) return null
        return bytes.toString(Charsets.UTF_8)
    }
}
