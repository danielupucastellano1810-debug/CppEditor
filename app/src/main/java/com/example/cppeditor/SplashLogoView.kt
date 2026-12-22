package com.example.cppeditor

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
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

    private val bgBadgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1B2430")
        style = Paint.Style.FILL
    }

    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.BUTT
        strokeJoin = Paint.Join.ROUND
    }

    private val plusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val mouthPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F6FCFF")
        style = Paint.Style.FILL
    }

    private val pathFrame = Path()
    private val pathPlus = Path()
    private val pathMouth = Path()
    private val leftEyeRect = RectF()
    private val rightEyeRect = RectF()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val size = min(w, h).toFloat()
        if (size <= 0f) return
        val scale = size / 108f

        val bodyShader = LinearGradient(
            0f, 28f * scale,
            0f, 82f * scale,
            intArrayOf(
                Color.parseColor("#7CF0FF"),
                Color.parseColor("#35B8FF"),
                Color.parseColor("#1677E8")
            ),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )
        framePaint.shader = bodyShader
        mouthPaint.shader = bodyShader

        plusPaint.shader = LinearGradient(
            61f * scale, 27f * scale,
            74f * scale, 32f * scale,
            intArrayOf(
                Color.parseColor("#D6FBFF"),
                Color.parseColor("#35B8FF")
            ),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    fun startIntroAnimation(onBodyReady: () -> Unit) {
        animSet?.cancel()
        eyeOpenProgress = 0f
        dripProgress = 0f
        invalidate()

        val eyeAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            startDelay = 200L
            duration = 320L
            interpolator = OvershootInterpolator(1.1f)
            addUpdateListener {
                eyeOpenProgress = it.animatedValue as Float
                invalidate()
            }
        }

        val dripAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            startDelay = 420L
            duration = 640L
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                dripProgress = it.animatedValue as Float
                invalidate()
            }
        }

        val revealNameAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            startDelay = 1100L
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

        framePaint.strokeWidth = 3.2f * scale
        plusPaint.strokeWidth = 2.5f * scale
        mouthPaint.strokeWidth = 2.7f * scale

        canvas.save()
        canvas.translate(offsetX, offsetY)

        // Fondo oscuro redondeado del badge (mismo tono que el icono)
        val badgeRadius = 26f * scale
        canvas.drawRoundRect(
            6f * scale,
            6f * scale,
            102f * scale,
            102f * scale,
            badgeRadius,
            badgeRadius,
            bgBadgePaint
        )

        canvas.scale(scale, scale)

        // Escalado y centrado igual que ic_launcher_foreground.xml
        canvas.save()
        canvas.translate(14.04f, 14.52f)
        canvas.scale(0.74f, 0.74f)

        // 1. Ojos rectangulares con esquinas suaves
        if (eyeOpenProgress > 0.001f) {
            val fullH = 9.9f
            val h = (fullH * eyeOpenProgress).coerceAtLeast(1.4f)
            val top = 52.15f - h * 0.5f
            val bottom = 52.15f + h * 0.5f

            leftEyeRect.set(41.8f, top, 46.6f, bottom)
            rightEyeRect.set(61.4f, top, 66.2f, bottom)
            canvas.drawRoundRect(leftEyeRect, 1.3f, 1.3f, eyePaint)
            canvas.drawRoundRect(rightEyeRect, 1.3f, 1.3f, eyePaint)
        }

        // 2. Contorno continuo, ++ y sonrisa con entrada suave
        if (dripProgress > 0.001f) {
            drawPart(canvas, 0.00f, 0.88f, -10f) {
                pathFrame.reset()
                pathFrame.moveTo(58.5f, 31.5f)
                pathFrame.lineTo(40.5f, 31.5f)
                pathFrame.arcTo(RectF(29.5f, 31.5f, 51.5f, 53.5f), 270f, -90f, false)
                pathFrame.lineTo(29.5f, 48.5f)
                pathFrame.lineTo(24.5f, 55f)
                pathFrame.lineTo(29.5f, 61.5f)
                pathFrame.lineTo(29.5f, 68.5f)
                pathFrame.arcTo(RectF(29.5f, 57.5f, 51.5f, 79.5f), 180f, -90f, false)
                pathFrame.lineTo(67.5f, 79.5f)
                pathFrame.arcTo(RectF(56.5f, 57.5f, 78.5f, 79.5f), 90f, -90f, false)
                pathFrame.lineTo(78.5f, 61.5f)
                pathFrame.lineTo(83.5f, 55f)
                pathFrame.lineTo(78.5f, 48.5f)
                pathFrame.lineTo(78.5f, 42.5f)
                pathFrame.arcTo(RectF(56.5f, 31.5f, 78.5f, 53.5f), 0f, -38f, false)
                canvas.drawPath(pathFrame, framePaint)
            }

            drawPart(canvas, 0.14f, 0.94f, -12f) {
                pathPlus.reset()
                pathPlus.moveTo(61.8f, 29.5f); pathPlus.lineTo(66.4f, 29.5f)
                pathPlus.moveTo(64.1f, 27.2f); pathPlus.lineTo(64.1f, 31.8f)
                pathPlus.moveTo(68.8f, 29.5f); pathPlus.lineTo(73.4f, 29.5f)
                pathPlus.moveTo(71.1f, 27.2f); pathPlus.lineTo(71.1f, 31.8f)
                canvas.drawPath(pathPlus, plusPaint)
            }

            drawPart(canvas, 0.22f, 1.00f, -8f) {
                pathMouth.reset()
                pathMouth.moveTo(42.5f, 62f)
                pathMouth.lineTo(42.5f, 63.3f)
                pathMouth.cubicTo(42.5f, 65.8f, 44.4f, 66.8f, 46.8f, 66.8f)
                pathMouth.cubicTo(49.2f, 66.8f, 50.7f, 67.6f, 51.7f, 69.3f)
                pathMouth.cubicTo(52.4f, 70.4f, 53.1f, 70.9f, 54f, 70.9f)
                pathMouth.cubicTo(54.9f, 70.9f, 55.6f, 70.4f, 56.3f, 69.3f)
                pathMouth.cubicTo(57.3f, 67.6f, 58.8f, 66.8f, 61.2f, 66.8f)
                pathMouth.cubicTo(63.6f, 66.8f, 65.5f, 65.8f, 65.5f, 63.3f)
                pathMouth.lineTo(65.5f, 62f)
                canvas.drawPath(pathMouth, mouthPaint)
            }
        }

        canvas.restore()
        canvas.restore()
    }

    private inline fun drawPart(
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

        canvas.save()
        canvas.translate(0f, ty)
        drawBlock()
        canvas.restore()
    }

    override fun onDetachedFromWindow() {
        animSet?.cancel()
        super.onDetachedFromWindow()
    }
}
