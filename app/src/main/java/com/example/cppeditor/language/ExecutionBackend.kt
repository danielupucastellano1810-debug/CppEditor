package com.example.cppeditor.language

import android.net.Uri
import com.example.cppeditor.TabSessionManager
import java.io.File

interface ExecutionBackend {
    val id: String
    val displayName: String

    fun isAvailable(): Boolean = true

    fun compileAndRun(
        language: LanguageSupport,
        activeTab: TabSessionManager.OpenTab?,
        currentTreeUri: Uri?,
        currentRootDir: File?,
        profileFlags: String,
        onLog: (String) -> Unit,
        onBusyChanged: (Boolean) -> Unit
    )

    fun cancel() {}
    fun release() {}
}

class UnconfiguredBackend : ExecutionBackend {
    override val id: String = "unconfigured"
    override val displayName: String = "Sin motor de compilación"

    override fun isAvailable(): Boolean = false

    override fun compileAndRun(
        language: LanguageSupport,
        activeTab: TabSessionManager.OpenTab?,
        currentTreeUri: Uri?,
        currentRootDir: File?,
        profileFlags: String,
        onLog: (String) -> Unit,
        onBusyChanged: (Boolean) -> Unit
    ) {
        onBusyChanged(true)
        try {
            onLog(
                "[INFO] No hay un motor de compilación configurado para ${language.displayName} " +
                    "(flags: $profileFlags). Activa o instala el backend propio de Brace Code.\n"
            )
        } finally {
            onBusyChanged(false)
        }
    }
}
