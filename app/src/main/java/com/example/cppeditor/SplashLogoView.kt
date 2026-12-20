package com.example.cppeditor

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

    private var eyeOpenProgress = 0f      // 0 -> 1 (ojos abriéndose)
    private var dripProgress = 0f         // 0 -> 1 (cuerpo escurriéndose)
    private var animSet: AnimatorSet? = null

    private val blueStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1A8FE3")
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val plusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1A8FE3")
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E2E6EC")
        style = Paint.Style.FILL
    }

    private val pathTopLeft = Path()
    private val pathTopRight = Path()
    private val pathBottom = Path()
    private val pathLeftBracket = Path()
    private val pathRightBracket = Path()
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
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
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

        val scale = size / 160f
        val offsetX = (width - size) * 0.5f
        val offsetY = (height - size) * 0.5f

        blueStrokePaint.strokeWidth = 8f * scale
        plusPaint.strokeWidth = 6.5f * scale

        canvas.save()
        canvas.translate(offsetX, offsetY)
        canvas.scale(scale, scale)

        // 1. Ojos abriéndose desde el centro vertical
        if (eyeOpenProgress > 0.001f) {
            val eyeH = 26f * eyeOpenProgress
            val eyeY = 71f - eyeH * 0.5f
            canvas.drawRect(56f, eyeY, 68f, eyeY + eyeH, eyePaint)
            canvas.drawRect(92f, eyeY, 104f, eyeY + eyeH, eyePaint)
        }

        // 2. Partes escurriéndose desde arriba con escalonamiento suave
        if (dripProgress > 0.001f) {
            drawDrippingPart(canvas, 0.00f, 0.68f, -44f) {
                pathTopLeft.reset()
                pathTopLeft.moveTo(90f, 26f)
                pathTopLeft.lineTo(46f, 26f)
                pathTopLeft.cubicTo(34.95f, 26f, 26f, 34.95f, 26f, 46f)
                pathTopLeft.lineTo(26f, 60f)
                canvas.drawPath(pathTopLeft, blueStrokePaint)
            }

            drawDrippingPart(canvas, 0.14f, 0.80f, -56f) {
                pathPlus.reset()
                pathPlus.moveTo(104f, 19f); pathPlus.lineTo(104f, 33f)
                pathPlus.moveTo(97f, 26f); pathPlus.lineTo(111f, 26f)
                pathPlus.moveTo(125f, 19f); pathPlus.lineTo(125f, 33f)
                pathPlus.moveTo(118f, 26f); pathPlus.lineTo(132f, 26f)
                canvas.drawPath(pathPlus, plusPaint)
            }

            drawDrippingPart(canvas, 0.10f, 0.76f, -48f) {
                pathTopRight.reset()
                pathTopRight.moveTo(134f, 46f)
                pathTopRight.lineTo(134f, 60f)
                canvas.drawPath(pathTopRight, blueStrokePaint)
            }

            drawDrippingPart(canvas, 0.22f, 0.88f, -38f) {
                pathLeftBracket.reset()
                pathLeftBracket.moveTo(40f, 62f)
                pathLeftBracket.lineTo(20f, 80f)
                pathLeftBracket.lineTo(40f, 98f)
                canvas.drawPath(pathLeftBracket, blueStrokePaint)
            }

            drawDrippingPart(canvas, 0.26f, 0.92f, -38f) {
                pathRightBracket.reset()
                pathRightBracket.moveTo(120f, 62f)
                pathRightBracket.lineTo(140f, 80f)
                pathRightBracket.lineTo(120f, 98f)
                canvas.drawPath(pathRightBracket, blueStrokePaint)
            }

            drawDrippingPart(canvas, 0.32f, 1.00f, -34f) {
                pathMouth.reset()
                pathMouth.moveTo(52f, 96f)
                pathMouth.lineTo(52f, 102f)
                pathMouth.cubicTo(52f, 107.5f, 56.5f, 112f, 62f, 112f)
                pathMouth.lineTo(73f, 112f)
                pathMouth.cubicTo(76.5f, 112f, 78.5f, 114.5f, 80f, 119f)
                pathMouth.cubicTo(81.5f, 114.5f, 83.5f, 112f, 87f, 112f)
                pathMouth.lineTo(98f, 112f)
                pathMouth.cubicTo(103.5f, 112f, 108f, 107.5f, 108f, 102f)
                pathMouth.lineTo(108f, 96f)
                canvas.drawPath(pathMouth, blueStrokePaint)
            }

            drawDrippingPart(canvas, 0.28f, 1.00f, -42f) {
                pathBottom.reset()
                pathBottom.moveTo(26f, 100f)
                pathBottom.lineTo(26f, 114f)
                pathBottom.cubicTo(26f, 125.05f, 34.95f, 134f, 46f, 134f)
                pathBottom.lineTo(114f, 134f)
                pathBottom.cubicTo(125.05f, 134f, 134f, 125.05f, 134f, 114f)
                pathBottom.lineTo(134f, 100f)
                canvas.drawPath(pathBottom, blueStrokePaint)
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
        val stretchY = 1f + (1f - eased) * 0.28f

        canvas.save()
        canvas.translate(0f, ty)
        canvas.scale(1f, stretchY, 80f, 80f)
        drawBlock()
        canvas.restore()
    }

    override fun onDetachedFromWindow() {
        animSet?.cancel()
        super.onDetachedFromWindow()
    }
}
