package com.example.cppeditor

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.OvershootInterpolator
import kotlin.math.min

class SplashLogoView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var eyeOpenProgress = 0f
    private var dripProgress = 0f
    private var animSet: AnimatorSet? = null

    private val blueStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1E96F3")
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val plusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1E96F3")
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val mouthPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1E96F3")
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E6ECF5")
        style = Paint.Style.FILL
    }

    private val pathBody = Path()
    private val pathPlus = Path()
    private val pathMouth = Path()

    fun startIntroAnimation(onBodyReady: () -> Unit) {
        animSet?.cancel()
        eyeOpenProgress = 0f
        dripProgress = 0f
        invalidate()

        val eyeAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            startDelay = 220L
            duration = 340L
            interpolator = OvershootInterpolator(1.2f)
            addUpdateListener {
                eyeOpenProgress = it.animatedValue as Float
                invalidate()
            }
        }

        val dripAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            startDelay = 580L
            duration = 760L
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                dripProgress = it.animatedValue as Float
                invalidate()
            }
        }

        val revealNameAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            startDelay = 1360L
            duration = 10L
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    onBodyReady()
                }
            })
        }

        animSet = AnimatorSet().apply {
            playTogether(eyeAnim, dripAnim, revealNameAnim)
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size = min(width, height).toFloat()
        if (size <= 0f) return

        val scale = size / 108f
        val offsetX = (width - size) * 0.5f
        val offsetY = (height - size) * 0.5f

        blueStrokePaint.strokeWidth = 7.4f * scale
        plusPaint.strokeWidth = 3.5f * scale
        mouthPaint.strokeWidth = 6.0f * scale

        canvas.save()
        canvas.translate(offsetX, offsetY)
        canvas.scale(scale, scale)

        // 1. Ojos rectangulares abriéndose desde el centro vertical
        if (eyeOpenProgress > 0.001f) {
            val eyeH = 11f * eyeOpenProgress
            val eyeY = 51.7f - eyeH * 0.5f
            canvas.drawRect(45.2f, eyeY, 50.2f, eyeY + eyeH, eyePaint)
            canvas.drawRect(57.8f, eyeY, 62.8f, eyeY + eyeH, eyePaint)
        }

        // 2. Cuerpo y detalles escurriéndose con el corte limpio para '++'
        if (dripProgress > 0.001f) {
            drawDrippingPart(canvas, 0.00f, 0.85f, -26f) {
                pathBody.reset()
                pathBody.moveTo(67f, 31.5f)
                pathBody.lineTo(43.5f, 31.5f)
                pathBody.cubicTo(35.8f, 31.5f, 31.5f, 35.8f, 31.5f, 43.5f)
                pathBody.lineTo(31.5f, 47.5f)
                pathBody.lineTo(24.5f, 54f)
                pathBody.lineTo(31.5f, 60.5f)
                pathBody.lineTo(31.5f, 64.5f)
                pathBody.cubicTo(31.5f, 72.2f, 35.8f, 76.5f, 43.5f, 76.5f)
                pathBody.lineTo(64.5f, 76.5f)
                pathBody.cubicTo(72.2f, 76.5f, 76.5f, 72.2f, 76.5f, 64.5f)
                pathBody.lineTo(76.5f, 60.5f)
                pathBody.lineTo(83.5f, 54f)
                pathBody.lineTo(76.5f, 47.5f)
                pathBody.lineTo(76.5f, 43.5f)
                canvas.drawPath(pathBody, blueStrokePaint)
            }

            drawDrippingPart(canvas, 0.16f, 0.92f, -32f) {
                pathPlus.reset()
                pathPlus.moveTo(71.5f, 27.2f); pathPlus.lineTo(71.5f, 33.8f)
                pathPlus.moveTo(68.2f, 30.5f); pathPlus.lineTo(74.8f, 30.5f)
                pathPlus.moveTo(79.2f, 27.2f); pathPlus.lineTo(79.2f, 33.8f)
                pathPlus.moveTo(75.9f, 30.5f); pathPlus.lineTo(82.5f, 30.5f)
                canvas.drawPath(pathPlus, plusPaint)
            }

            drawDrippingPart(canvas, 0.28f, 1.00f, -20f) {
                pathMouth.reset()
                pathMouth.moveTo(43.2f, 63.2f)
                pathMouth.cubicTo(45.8f, 69.5f, 51.4f, 69.5f, 54f, 65.2f)
                pathMouth.cubicTo(56.6f, 69.5f, 62.2f, 69.5f, 64.8f, 63.2f)
                canvas.drawPath(pathMouth, mouthPaint)
            }
        }

        canvas.restore()
    }

    private inline fun drawDrippingPart(
        canvas: Canvas,
        start: Float,
        end: Float,
        startOffsetY: Float,
        drawBlock: () -> Unit
    ) {
        val raw = ((dripProgress - start) / (end - start)).coerceIn(0f, 1f)
        if (raw <= 0f) return
        val eased = 1f - (1f - raw) * (1f - raw) * (1f - raw)
        val ty = startOffsetY * (1f - eased)
        val stretchY = 1f + (1f - eased) * 0.22f

        canvas.save()
        canvas.translate(0f, ty)
        canvas.scale(1f, stretchY, 54f, 54f)
        drawBlock()
        canvas.restore()
    }

    override fun onDetachedFromWindow() {
        animSet?.cancel()
        super.onDetachedFromWindow()
    }
}
