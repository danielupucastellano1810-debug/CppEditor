package com.example.cppeditor.build

import android.app.Activity
import com.example.cppeditor.language.LanguageSupport

fun interface BuildGate {
    fun checkAndAuthorize(
        activity: Activity,
        language: LanguageSupport,
        onAuthorized: () -> Unit,
        onDenied: (reason: String) -> Unit
    )
}

object NoOpBuildGate : BuildGate {
    override fun checkAndAuthorize(
        activity: Activity,
        language: LanguageSupport,
        onAuthorized: () -> Unit,
        onDenied: (reason: String) -> Unit
    ) {
        onAuthorized()
    }
}
