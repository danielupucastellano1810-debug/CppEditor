package com.example.cppeditor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatEditText

/**
 * EditText personalizado que dibuja números de línea en el margen izquierdo.
 * Usa una fuente monoespaciada y se integra con el núcleo C++ mediante NativeBridge.
 */
class EditorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = android.R.attr.editTextStyle
) : AppCompatEditText(context, attrs, defStyleAttr) {

    private val lineNumberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#888888")
        textSize = 28f
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.RIGHT
    }

    private val lineNumberRect = Rect()
    private var lineNumberWidth = 0

    init {
        typeface = Typeface.MONOSPACE
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f)
        setBackgroundColor(Color.parseColor("#1E1E1E"))
        setTextColor(Color.parseColor("#D4D4D4"))
        setHintTextColor(Color.parseColor("#666666"))
        isVerticalScrollBarEnabled = true
        isHorizontalScrollBarEnabled = true
    }

    override fun onDraw(canvas: Canvas) {
        val lineCount = lineCount
        val layout = layout ?: run {
            super.onDraw(canvas)
            return
        }

        // Calcular ancho del margen según el número de líneas
        val maxLineNumber = lineCount
        val digits = maxLineNumber.toString().length
        lineNumberPaint.getTextBounds("9".repeat(digits), 0, digits, lineNumberRect)
        lineNumberWidth = lineNumberRect.width() + 24

        // Ajustar padding izquierdo para dejar espacio a los números
        if (paddingLeft != lineNumberWidth) {
            setPadding(lineNumberWidth, paddingTop, paddingRight, paddingBottom)
        }

        // Dibujar números de línea
        val scrollY = scrollY
        val firstVisibleLine = layout.getLineForVertical(scrollY)
        val lastVisibleLine = layout.getLineForVertical(scrollY + height)

        for (i in firstVisibleLine..lastVisibleLine) {
            if (i < 0 || i >= lineCount) continue
            val baseline = layout.getLineBaseline(i).toFloat()
            val lineNumber = (i + 1).toString()
            canvas.drawText(
                lineNumber,
                (lineNumberWidth - 12).toFloat(),
                baseline,
                lineNumberPaint
            )
        }

        super.onDraw(canvas)
    }

    /**
     * Sincroniza el texto del EditText con el núcleo C++.
     * Llamar después de cambios importantes.
     */
    fun syncToNative() {
        text?.toString()?.let { NativeBridge.setText(it) }
    }

    /**
     * Carga texto desde el núcleo C++ al EditText.
     */
    fun syncFromNative() {
        setText(NativeBridge.getText())
    }
}
