package com.bazassistant.app

import android.animation.ArgbEvaluator
import android.annotation.SuppressLint
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.TextView
import kotlin.math.min
import kotlin.math.sin

/**
 * Shared motion language for BAZ. All decorative motion is lifecycle-aware and
 * automatically becomes static when Android's animator scale is disabled.
 */
object BazMotion {
    private val easing = PathInterpolator(0.2f, 0f, 0f, 1f)

    fun animationsEnabled(): Boolean = try {
        ValueAnimator.areAnimatorsEnabled()
    } catch (_: Exception) {
        true
    }

    fun duration(baseDurationMs: Long): Long =
        if (animationsEnabled()) baseDurationMs.coerceAtLeast(1L) else 0L

    fun enter(
        view: View?,
        offsetPx: Float = 8f,
        delayMs: Long = 0L,
        durationMs: Long = 260L
    ) {
        if (view == null) return
        view.animate().cancel()
        if (!animationsEnabled()) {
            view.alpha = 1f
            view.translationY = 0f
            return
        }
        view.alpha = 0f
        view.translationY = offsetPx
        view.animate()
            .alpha(1f)
            .translationY(0f)
            .setStartDelay(delayMs.coerceAtLeast(0L))
            .setDuration(duration(durationMs))
            .setInterpolator(easing)
            .start()
    }

    fun fadeOut(view: View?, durationMs: Long = 150L, onEnd: () -> Unit) {
        if (view == null || !animationsEnabled()) {
            onEnd()
            return
        }
        view.animate().cancel()
        view.animate()
            .alpha(0f)
            .setDuration(duration(durationMs))
            .setInterpolator(easing)
            .withEndAction(onEnd)
            .start()
    }

    /**
     * Adds visual-only press feedback. The listener deliberately returns false so
     * View's existing click/performClick path remains responsible for accessibility.
     */
    @SuppressLint("ClickableViewAccessibility")
    fun bindPressFeedback(view: View) {
        view.setOnTouchListener { target, event ->
            if (!animationsEnabled()) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    target.animate().cancel()
                    target.animate()
                        .scaleX(0.985f)
                        .scaleY(0.985f)
                        .setDuration(duration(90L))
                        .setInterpolator(easing)
                        .start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    target.animate().cancel()
                    target.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(duration(170L))
                        .setInterpolator(easing)
                        .start()
                }
            }
            false
        }
    }

    /** A short cross-fade makes selected navigation labels feel less abrupt. */
    fun animateTextColor(view: TextView, targetColor: Int) {
        if (view.currentTextColor == targetColor) return
        view.animate().cancel()
        if (!animationsEnabled()) {
            view.setTextColor(targetColor)
            view.alpha = 1f
            return
        }
        view.animate()
            .alpha(0.72f)
            .setDuration(duration(70L))
            .setInterpolator(easing)
            .withEndAction {
                view.setTextColor(targetColor)
                view.animate()
                    .alpha(1f)
                    .setDuration(duration(150L))
                    .setInterpolator(easing)
                    .start()
            }
            .start()
    }
}

enum class BazOrbState {
    IDLE, LISTENING, PROCESSING, SPEAKING
}

/**
 * Lightweight canvas-based assistant indicator shared by the home and voice screens.
 * It draws locally (no bitmaps or blur layers), follows real assistant states and
 * accepts a throttled microphone level supplied by the existing AudioRecord loop.
 */
class BazMotionOrbView(
    context: Context,
    private val palette: BazPalette
) : View(context) {
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
    }

    private var state = BazOrbState.IDLE
    private var phase = 0f
    private var targetLevel = 0f
    private var smoothedLevel = 0f
    private var glowShader: RadialGradient? = null

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 2600L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase = it.animatedValue as Float
            smoothedLevel += (targetLevel - smoothedLevel) * 0.24f
            invalidate()
        }
    }

    fun setState(next: BazOrbState) {
        if (state == next) return
        state = next
        if (next != BazOrbState.LISTENING) targetLevel = 0f
        syncAnimation()
        invalidate()
    }

    fun setInputLevel(level: Float) {
        targetLevel = level.coerceIn(0f, 1f)
        if (!animationsEnabledOrRunning()) {
            smoothedLevel = targetLevel
            invalidate()
        }
    }

    private fun animationsEnabledOrRunning(): Boolean =
        BazMotion.animationsEnabled() && animator.isStarted

    private fun syncAnimation() {
        val shouldRun = BazMotion.animationsEnabled() && isAttachedToWindow && isShown
        if (shouldRun && !animator.isStarted) {
            animator.start()
        } else if (!shouldRun && animator.isStarted) {
            animator.cancel()
            phase = 0f
            smoothedLevel = targetLevel
            invalidate()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val radius = min(w, h).coerceAtLeast(1) * 0.82f
        glowShader = RadialGradient(
            w / 2f,
            h / 2f,
            radius,
            intArrayOf(
                Color.argb(44, Color.red(palette.accent), Color.green(palette.accent), Color.blue(palette.accent)),
                Color.argb(13, Color.red(palette.accent), Color.green(palette.accent), Color.blue(palette.accent)),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.58f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        post { syncAnimation() }
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        syncAnimation()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        syncAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        val cx = width / 2f
        val cy = height / 2f
        val radius = min(width, height) * 0.285f
        val wave = if (animator.isStarted) (sin(phase * Math.PI * 2.0).toFloat() + 1f) * 0.5f else 0f
        val breath = when (state) {
            BazOrbState.IDLE -> wave * 0.024f
            BazOrbState.LISTENING -> smoothedLevel * 0.06f
            BazOrbState.PROCESSING -> 0.018f + wave * 0.012f
            BazOrbState.SPEAKING -> 0.018f + wave * 0.025f
        }
        val coreRadius = radius * (1f + breath)

        fillPaint.shader = glowShader
        canvas.drawCircle(cx, cy, radius * 1.42f, fillPaint)
        fillPaint.shader = null

        val accentR = Color.red(palette.accent)
        val accentG = Color.green(palette.accent)
        val accentB = Color.blue(palette.accent)

        when (state) {
            BazOrbState.IDLE -> {
                strokePaint.strokeWidth = dp(1f)
                strokePaint.color = Color.argb(34 + (wave * 16f).toInt(), accentR, accentG, accentB)
                canvas.drawCircle(cx, cy, radius * (1.22f + wave * 0.035f), strokePaint)
            }
            BazOrbState.LISTENING -> {
                for (index in 0..2) {
                    val level = if (index == 0) smoothedLevel else smoothedLevel * (0.72f / index)
                    strokePaint.strokeWidth = dp(1f)
                    strokePaint.color = Color.argb(
                        (24 + level * 92f).toInt().coerceIn(20, 120),
                        accentR, accentG, accentB
                    )
                    canvas.drawCircle(cx, cy, radius * (1.17f + index * 0.19f + level * 0.055f), strokePaint)
                }
            }
            BazOrbState.PROCESSING -> {
                strokePaint.strokeWidth = dp(2f)
                for (index in 0..3) {
                    strokePaint.color = Color.argb(80 + index * 28, accentR, accentG, accentB)
                    val start = phase * 360f + index * 90f
                    canvas.drawArc(
                        cx - radius * (1.24f + index * 0.13f),
                        cy - radius * (1.24f + index * 0.13f),
                        cx + radius * (1.24f + index * 0.13f),
                        cy + radius * (1.24f + index * 0.13f),
                        start,
                        42f,
                        false,
                        strokePaint
                    )
                }
            }
            BazOrbState.SPEAKING -> {
                strokePaint.strokeWidth = dp(1.5f)
                strokePaint.color = Color.argb(75 + (wave * 55f).toInt(), accentR, accentG, accentB)
                canvas.drawCircle(cx, cy, radius * (1.22f + wave * 0.10f), strokePaint)
                strokePaint.color = Color.argb(34 + (wave * 28f).toInt(), accentR, accentG, accentB)
                canvas.drawCircle(cx, cy, radius * (1.40f + wave * 0.12f), strokePaint)
            }
        }

        fillPaint.color = palette.surface
        canvas.drawCircle(cx, cy, coreRadius, fillPaint)
        strokePaint.strokeWidth = dp(1.5f)
        strokePaint.color = Color.argb(190, accentR, accentG, accentB)
        canvas.drawCircle(cx, cy, coreRadius, strokePaint)

        textPaint.color = palette.accent
        textPaint.textSize = radius * 0.62f
        canvas.drawText("B", cx, cy + radius * 0.20f, textPaint)
        textPaint.color = palette.muted
        textPaint.textSize = dp(9f)
        canvas.drawText("BAZ", cx, cy + radius * 0.58f, textPaint)
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density
}
