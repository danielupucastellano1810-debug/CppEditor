package com.example.cppeditor.languages.cpp

object LldBridge {
    private val loaded: Boolean = runCatching {
        System.loadLibrary("lld_bridge")
        true
    }.getOrDefault(false)

    fun isAvailable(): Boolean = loaded

    external fun runLdLld(libPath: String, args: Array<String>, logDir: String): Int
}
