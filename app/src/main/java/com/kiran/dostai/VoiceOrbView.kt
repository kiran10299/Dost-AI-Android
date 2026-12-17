package com.kiran.dostai

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class VoiceOrbView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var phaseDeg = 0f
    private var rmsTarget = 0.15f
    private var rmsSmooth = 0.15f
    private var mode = "idle" // idle, listening, thinking, done

    private val animator = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 2800L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { anim ->
            phaseDeg = anim.animatedValue as Float
            val speed = if (mode == "thinking") 0.35f else 0.22f
            rmsSmooth += (rmsTarget - rmsSmooth) * speed
            invalidate()
        }
    }

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val innerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val ringBounds = RectF()

    fun setStateMode(newMode: String) {
        mode = newMode
        rmsTarget = when (newMode) {
            "listening" -> 0.48f
            "thinking" -> 0.65f
            "done" -> 0.30f
            else -> 0.14f
        }
    }

    fun setRmsLevel(level0to1: Float) {
        rmsTarget = level0to1.coerceIn(0.08f, 1.0f)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!animator.isStarted) animator.start()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width * 0.5f
        val cy = height * 0.5f
        val baseRadius = (minOf(width, height) * 0.29f).coerceAtLeast(18f)
        val pulse = 1f + 0.12f * rmsSmooth + 0.04f * sin(phaseDeg * PI / 90.0).toFloat()
        val r = baseRadius * pulse

        val cPrimary = when (mode) {
            "listening" -> Color.parseColor("#34D399")
            "thinking" -> Color.parseColor("#A855F7")
            "done" -> Color.parseColor("#22D3EE")
            else -> Color.parseColor("#38BDF8")
        }
        val cSecondary = when (mode) {
            "listening" -> Color.parseColor("#38BDF8")
            "thinking" -> Color.parseColor("#38BDF8")
            "done" -> Color.parseColor("#10B981")
            else -> Color.parseColor("#6366F1")
        }

        // Ambient radial aura
        val auraR = r * 1.85f
        glowPaint.shader = RadialGradient(
            cx, cy, auraR,
            intArrayOf(Color.argb((120 + (rmsSmooth * 70)).toInt().coerceAtMost(200), Color.red(cPrimary), Color.green(cPrimary), Color.blue(cPrimary)), Color.TRANSPARENT),
            floatArrayOf(0.25f, 1.0f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, auraR, glowPaint)

        // Rotating holographic sweep ring
        ringPaint.strokeWidth = r * 0.14f
        ringPaint.shader = SweepGradient(
            cx, cy,
            intArrayOf(cPrimary, cSecondary, Color.parseColor("#EC4899"), cPrimary),
            floatArrayOf(0f, 0.35f, 0.7f, 1f)
        )
        canvas.save()
        canvas.rotate(phaseDeg * if (mode == "thinking") 2f else 1f, cx, cy)
        ringBounds.set(cx - r, cy - r, cx + r, cy + r)
        canvas.drawOval(ringBounds, ringPaint)
        canvas.restore()

        // Deep obsidian core with inner sheen
        innerPaint.shader = LinearGradient(
            cx - r, cy - r, cx + r, cy + r,
            Color.parseColor("#0A1633"), Color.parseColor("#050916"),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r * 0.84f, innerPaint)

        // Symmetric animated equalizer bars inside core
        val barCount = 7
        val span = r * 1.05f
        val step = span / (barCount - 1)
        barPaint.strokeWidth = (r * 0.085f).coerceAtLeast(3f)
        for (i in 0 until barCount) {
            val bx = cx - span * 0.5f + i * step
            val wave = kotlin.math.abs(sin((phaseDeg * 2f + i * 38f) * PI / 180.0)).toFloat()
            val edgeDecay = 1f - kotlin.math.abs(i - (barCount - 1) * 0.5f) / (barCount * 0.65f)
            val bh = (r * 0.14f + r * 0.38f * rmsSmooth * (0.4f + 0.6f * wave)) * edgeDecay
            barPaint.color = if (i % 2 == 0) cPrimary else cSecondary
            canvas.drawLine(bx, cy - bh, bx, cy + bh, barPaint)
        }

        // Orbiting spark dot on ring
        val rad = (phaseDeg * 1.5f) * PI / 180.0
        val sx = cx + r * cos(rad).toFloat()
        val sy = cy + r * sin(rad).toFloat()
        innerPaint.shader = null
        innerPaint.color = Color.WHITE
        canvas.drawCircle(sx, sy, (r * 0.08f).coerceAtLeast(3f), innerPaint)
    }
}
