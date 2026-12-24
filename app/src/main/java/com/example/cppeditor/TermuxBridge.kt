package com.example.cppeditor

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class TermuxBridge(
    private val context: Context,
    private val onLog: (String) -> Unit,
    private val onBusyChanged: (Boolean) -> Unit
) {

    companion object {
        private const val TERMUX_PKG = "com.termux"
        private const val TERMUX_ACTIVITY = "com.termux.app.TermuxActivity"
        private const val RUN_COMMAND_SERVICE = "com.termux.app.RunCommandService"
        private const val ACTION_RUN_COMMAND = "com.termux.RUN_COMMAND"
        private const val TERMUX_SH = "/data/data/com.termux/files/usr/bin/sh"
        private const val COOLDOWN_MS = 1200L
        private const val WATCHDOG_MS = 15000L
        private const val BRING_TO_FRONT_DELAY_MS = 250L
        private const val RETRY_AFTER_FOREGROUND_MS = 900L
    }

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val busy = AtomicBoolean(false)
    private val lastDispatchMs = AtomicLong(0L)

    private val watchdogRunnable = Runnable {
        if (busy.getAndSet(false)) {
            onBusyChanged(false)
            onLog("[TERMUX] Tiempo de espera de despacho agotado; listo para reintentar.\n")
        }
    }

    fun isInstalled(): Boolean {
        val pm = appContext.packageManager
        return listOf("com.termux", "com.termux.x11").any { pkg ->
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0L))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(pkg, 0)
                }
                true
            }.getOrDefault(false)
        }
    }

    fun isBusy(): Boolean = busy.get()

    fun runCommand(
        command: String,
        workDir: String? = null,
        bringToFront: Boolean = true,
        clearScreen: Boolean = false
    ): Boolean {
        val trimmedCmd = command.trim()
        if (trimmedCmd.isEmpty()) return false

        val now = System.currentTimeMillis()
        if (busy.get() || (now - lastDispatchMs.get()) < 350L) {
            onLog("[INFO] Ya hay un comando en proceso, espera un momento.\n")
            return false
        }

        if (!isInstalled()) {
            onLog("error: Termux no está instalado.\n")
            return false
        }

        val prefix = if (clearScreen) "clear && printf '\\033[3J' && " else ""
        val baseCmd = "$prefix$trimmedCmd"
        val finalCommand = if (!workDir.isNullOrBlank()) {
            "cd ${shellQuote(workDir)} && $baseCmd"
        } else {
            baseCmd
        }

        val intent = Intent(ACTION_RUN_COMMAND).apply {
            setClassName(TERMUX_PKG, RUN_COMMAND_SERVICE)
            putExtra("com.termux.RUN_COMMAND_PATH", TERMUX_SH)
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-c", finalCommand))
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", !bringToFront)
            if (!workDir.isNullOrBlank()) {
                putExtra("com.termux.RUN_COMMAND_WORKDIR", workDir)
            }
        }

        val resolved = appContext.packageManager.resolveService(intent, 0)
        if (resolved == null) {
            onLog("error: RunCommandService no disponible (verifica 'allow-external-apps = true' en ~/.termux/termux.properties).\n")
            return false
        }

        busy.set(true)
        lastDispatchMs.set(now)
        onBusyChanged(true)
        armWatchdog()

        val dispatchContext = context as? Activity ?: appContext

        return try {
            dispatchContext.startService(intent)
            onLog("[INFO] Enviado a Termux de forma segura.\n")

            if (bringToFront) {
                mainHandler.postDelayed({
                    openTermuxForeground()
                }, BRING_TO_FRONT_DELAY_MS)
            }

            mainHandler.postDelayed({
                clearWatchdog()
                if (busy.getAndSet(false)) {
                    onBusyChanged(false)
                }
            }, COOLDOWN_MS)
            true
        } catch (se: SecurityException) {
            clearWatchdog()
            busy.set(false)
            onBusyChanged(false)
            onLog("error: Permiso denegado por Termux (RUN_COMMAND): ${se.message}\n")
            false
        } catch (ise: IllegalStateException) {
            val msg = ise.message.orEmpty()
            if (msg.contains("background", ignoreCase = true) && bringToFront) {
                onLog("[TERMUX] Android bloqueó el servicio en segundo plano; abriendo Termux para reintentar...\n")
                openTermuxForeground()
                mainHandler.postDelayed({
                    runCatching {
                        dispatchContext.startService(intent)
                        onLog("[INFO] Reenviado a Termux tras traerlo al frente.\n")
                    }.onFailure { retryErr ->
                        onLog("error: Reintento fallido: ${retryErr.message}\n")
                    }
                    clearWatchdog()
                    if (busy.getAndSet(false)) {
                        onBusyChanged(false)
                    }
                }, RETRY_AFTER_FOREGROUND_MS)
                true
            } else {
                clearWatchdog()
                busy.set(false)
                onBusyChanged(false)
                onLog("error: No se pudo conectar con Termux: ${ise.message}\n")
                false
            }
        } catch (t: Throwable) {
            clearWatchdog()
            busy.set(false)
            onBusyChanged(false)
            onLog("error: No se pudo conectar con Termux: ${t.message}\n")
            false
        }
    }

    fun openTermuxForeground(): Boolean {
        return runCatching {
            val launchIntent = Intent(Intent.ACTION_MAIN).apply {
                setClassName(TERMUX_PKG, TERMUX_ACTIVITY)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            val launchContext = context as? Activity ?: appContext
            launchContext.startActivity(launchIntent)
            true
        }.getOrDefault(false)
    }

    fun release() {
        clearWatchdog()
        mainHandler.removeCallbacksAndMessages(null)
        busy.set(false)
    }

    private fun armWatchdog() {
        clearWatchdog()
        mainHandler.postDelayed(watchdogRunnable, WATCHDOG_MS)
    }

    private fun clearWatchdog() {
        mainHandler.removeCallbacks(watchdogRunnable)
    }

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
}
