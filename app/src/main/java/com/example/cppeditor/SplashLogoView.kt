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
    private var plus1Progress = 0f
    private var plus2Progress = 0f
    private var frameProgress = 0f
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
    private val pathPlus1 = Path()
    private val pathPlus2 = Path()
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
        plus1Progress = 0f
        plus2Progress = 0f
        frameProgress = 0f
        invalidate()

        // 1. Abrir los ojos
        val eyeAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            startDelay = 120L
            duration = 300L
            interpolator = OvershootInterpolator(1.1f)
            addUpdateListener {
                eyeOpenProgress = it.animatedValue as Float
                invalidate()
            }
        }

        // 2. Primer '+'
        val plus1Anim = ValueAnimator.ofFloat(0f, 1f).apply {
            startDelay = 420L
            duration = 190L
            interpolator = OvershootInterpolator(1.25f)
            addUpdateListener {
                plus1Progress = it.animatedValue as Float
                invalidate()
            }
        }

        // 3. Segundo '+'
        val plus2Anim = ValueAnimator.ofFloat(0f, 1f).apply {
            startDelay = 600L
            duration = 190L
            interpolator = OvershootInterpolator(1.25f)
            addUpdateListener {
                plus2Progress = it.animatedValue as Float
                invalidate()
            }
        }

        // 4. Marco + sonrisa al final
        val frameAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            startDelay = 820L
            duration = 420L
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                frameProgress = it.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    onBodyReady()
                }
            })
        }

        animSet = AnimatorSet().apply {
            playTogether(eyeAnim, plus1Anim, plus2Anim, frameAnim)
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

        // Badge oscuro redondeado del icono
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

        // Escalado y centrado coincidente con el icono
        canvas.save()
        canvas.translate(11.88f, 12.39f)
        canvas.scale(0.78f, 0.78f)

        // 1. Ojos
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

        // 2. Primer '+'
        if (plus1Progress > 0.001f) {
            drawPopPart(canvas, plus1Progress, 64.1f, 29.5f, -6f) {
                pathPlus1.reset()
                pathPlus1.moveTo(61.8f, 29.5f); pathPlus1.lineTo(66.4f, 29.5f)
                pathPlus1.moveTo(64.1f, 27.2f); pathPlus1.lineTo(64.1f, 31.8f)
                val prevAlpha = plusPaint.alpha
                plusPaint.alpha = (plus1Progress.coerceIn(0f, 1f) * 255).toInt()
                canvas.drawPath(pathPlus1, plusPaint)
                plusPaint.alpha = prevAlpha
            }
        }

        // 3. Segundo '+'
        if (plus2Progress > 0.001f) {
            drawPopPart(canvas, plus2Progress, 71.1f, 29.5f, -6f) {
                pathPlus2.reset()
                pathPlus2.moveTo(68.8f, 29.5f); pathPlus2.lineTo(73.4f, 29.5f)
                pathPlus2.moveTo(71.1f, 27.2f); pathPlus2.lineTo(71.1f, 31.8f)
                val prevAlpha = plusPaint.alpha
                plusPaint.alpha = (plus2Progress.coerceIn(0f, 1f) * 255).toInt()
                canvas.drawPath(pathPlus2, plusPaint)
                plusPaint.alpha = prevAlpha
            }
        }

        // 4. Marco + sonrisa al final
        if (frameProgress > 0.001f) {
            val eased = 1f - (1f - frameProgress) * (1f - frameProgress) * (1f - frameProgress)
            val ty = -8f * (1f - eased)

            canvas.save()
            canvas.translate(0f, ty)

            val prevFrameAlpha = framePaint.alpha
            val prevMouthAlpha = mouthPaint.alpha
            val alphaInt = (eased * 255).toInt().coerceIn(0, 255)
            framePaint.alpha = alphaInt
            mouthPaint.alpha = alphaInt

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

            framePaint.alpha = prevFrameAlpha
            mouthPaint.alpha = prevMouthAlpha
            canvas.restore()
        }

        canvas.restore()
        canvas.restore()
    }

    private inline fun drawPopPart(
        canvas: Canvas,
        progress: Float,
        pivotX: Float,
        pivotY: Float,
        offsetY: Float,
        drawBlock: () -> Unit
    ) {
        val clamped = progress.coerceIn(0f, 1.2f)
        val scale = (0.35f + 0.65f * clamped).coerceAtLeast(0f)
        val ty = offsetY * (1f - progress.coerceIn(0f, 1f))

        canvas.save()
        canvas.translate(0f, ty)
        canvas.scale(scale, scale, pivotX, pivotY)
        drawBlock()
        canvas.restore()
    }

    override fun onDetachedFromWindow() {
        animSet?.cancel()
        super.onDetachedFromWindow()
    }
}
