package com.example.cppeditor

/**
 * Puente JNI hacia el núcleo C++.
 * Todos los métodos son estáticos porque el núcleo es una instancia única.
 */
object NativeBridge {

    init {
        System.loadLibrary("cppeditor")
    }

    external fun nativeSetText(text: String)
    external fun nativeGetText(): String
    external fun nativeGetLineCount(): Int
    external fun nativeGetLine(index: Int): String
    external fun nativeInsertText(position: Int, text: String)
    external fun nativeDeleteRange(start: Int, length: Int)
    external fun nativeLength(): Int
    external fun nativeSuggest(text: String, cursor: Int): Array<String>?
    external fun nativeSuggestWithExternal(
        text: String,
        cursor: Int,
        externalSymbols: Array<String>
    ): Array<String>?

    // Envoltorios Kotlin para claridad
    fun setText(text: String) = nativeSetText(text)
    fun getText(): String = nativeGetText()
    fun getLineCount(): Int = nativeGetLineCount()
    fun getLine(index: Int): String = nativeGetLine(index)
    fun insertText(position: Int, text: String) = nativeInsertText(position, text)
    fun deleteRange(start: Int, length: Int) = nativeDeleteRange(start, length)
    fun length(): Int = nativeLength()
    fun suggest(text: String, cursor: Int): Array<String>? = nativeSuggest(text, cursor)
    fun suggestWithExternal(
        text: String,
        cursor: Int,
        externalSymbols: Array<String>
    ): Array<String>? = nativeSuggestWithExternal(text, cursor, externalSymbols)
}
