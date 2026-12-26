package com.example.cppeditor.languages.cpp

import com.example.cppeditor.language.BuildRunner

class CppBuildRunner : BuildRunner {
    override fun buildCommand(fileName: String, workDir: String, profileFlags: String): String {
        val safeFile = fileName.replace("'", "'\\''")
        val safeDir = workDir.replace("'", "'\\''")
        return "cd '$safeDir' && " +
            "COMPILER=\$(command -v clang++ >/dev/null 2>&1 && echo 'clang++' || echo 'g++'); " +
            "\$COMPILER -std=c++17 $profileFlags -I. '$safeFile' -o \"\$HOME/.cache/brace_app_out\" && " +
            "chmod +x \"\$HOME/.cache/brace_app_out\" && \"\$HOME/.cache/brace_app_out\""
    }
}
