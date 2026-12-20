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
import android.graphics.RectF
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

    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1E90FF")
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.BUTT
        strokeJoin = Paint.Join.ROUND
    }

    private val bracketPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1E90FF")
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.BUTT
        strokeJoin = Paint.Join.ROUND
    }

    private val plusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38A3FF")
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val mouthPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1E90FF")
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E6E6E6")
        style = Paint.Style.FILL
    }

    private val pathTopLeft = Path()
    private val pathBottom = Path()
    private val pathTopRight = Path()
    private val pathPlus = Path()
    private val pathBrackets = Path()
    private val pathMouth = Path()
    private val leftEyeRect = RectF()
    private val rightEyeRect = RectF()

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
            startDelay = 480L
            duration = 680L
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                dripProgress = it.animatedValue as Float
                invalidate()
            }
        }

        val revealNameAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            startDelay = 1180L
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
        bracketPaint.strokeWidth = 3.0f * scale
        plusPaint.strokeWidth = 2.5f * scale
        mouthPaint.strokeWidth = 2.9f * scale

        canvas.save()
        canvas.translate(offsetX, offsetY)
        canvas.scale(scale, scale)

        // 1. Ojos rectangulares con esquinas suaves (mismo rectángulo del SVG)
        if (eyeOpenProgress > 0.001f) {
            val fullH = 11f
            val h = (fullH * eyeOpenProgress).coerceAtLeast(1.2f)
            val top = 52f - h * 0.5f
            val bottom = 52f + h * 0.5f

            leftEyeRect.set(42.2f, top, 46.8f, bottom)
            rightEyeRect.set(61.2f, top, 65.8f, bottom)
            canvas.drawRoundRect(leftEyeRect, 1f, 1f, eyePaint)
            canvas.drawRoundRect(rightEyeRect, 1f, 1f, eyePaint)
        }

        // 2. Marco, ++, corchetes < > y sonrisa con entrada suave sin deformar
        if (dripProgress > 0.001f) {
            drawPart(canvas, 0.00f, 0.85f, -12f) {
                pathTopLeft.reset()
                pathTopLeft.moveTo(59.5f, 31.5f)
                pathTopLeft.lineTo(40.5f, 31.5f)
                pathTopLeft.arcTo(RectF(29.5f, 31.5f, 51.5f, 53.5f), 270f, -90f, false)
                pathTopLeft.lineTo(29.5f, 48.0f)
                canvas.drawPath(pathTopLeft, framePaint)

                pathBottom.reset()
                pathBottom.moveTo(29.5f, 58.0f)
                pathBottom.lineTo(29.5f, 68.5f)
                pathBottom.arcTo(RectF(29.5f, 57.5f, 51.5f, 79.5f), 180f, -90f, false)
                pathBottom.lineTo(67.5f, 79.5f)
                pathBottom.arcTo(RectF(56.5f, 57.5f, 78.5f, 79.5f), 90f, -90f, false)
                pathBottom.lineTo(78.5f, 58.0f)
                canvas.drawPath(pathBottom, framePaint)

                pathTopRight.reset()
                pathTopRight.moveTo(78.5f, 47.5f)
                pathTopRight.lineTo(78.5f, 42.5f)
                pathTopRight.arcTo(RectF(56.5f, 31.5f, 78.5f, 53.5f), 0f, -38f, false)
                canvas.drawPath(pathTopRight, framePaint)
            }

            drawPart(canvas, 0.14f, 0.92f, -14f) {
                pathPlus.reset()
                pathPlus.moveTo(61.8f, 30.2f); pathPlus.lineTo(67.2f, 30.2f)
                pathPlus.moveTo(64.5f, 27.5f); pathPlus.lineTo(64.5f, 32.9f)
                pathPlus.moveTo(70.8f, 30.2f); pathPlus.lineTo(76.2f, 30.2f)
                pathPlus.moveTo(73.5f, 27.5f); pathPlus.lineTo(73.5f, 32.9f)
                canvas.drawPath(pathPlus, plusPaint)
            }

            drawPart(canvas, 0.10f, 0.90f, -8f) {
                canvas.save()
                canvas.translate(54f, 55f)
                canvas.scale(0.78f, 0.78f)
                pathBrackets.reset()
                pathBrackets.moveTo(26.2f - 54f, 46f - 55f)
                pathBrackets.lineTo(17.5f - 54f, 55f - 55f)
                pathBrackets.lineTo(26.2f - 54f, 64f - 55f)
                pathBrackets.moveTo(81.8f - 54f, 46f - 55f)
                pathBrackets.lineTo(90.5f - 54f, 55f - 55f)
                pathBrackets.lineTo(81.8f - 54f, 64f - 55f)
                canvas.drawPath(pathBrackets, bracketPaint)
                canvas.restore()
            }

            drawPart(canvas, 0.22f, 1.00f, -10f) {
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
