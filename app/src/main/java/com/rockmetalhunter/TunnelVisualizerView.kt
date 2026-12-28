package com.rockmetalhunter

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * A perspective music tunnel used as a living fallback when no album artwork exists.
 * It consumes the same Visualizer waveform samples as Aurora, so it needs no second
 * audio capture session and does not interfere with playback.
 */
class TunnelVisualizerView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val polygon = Path()
    private val waveform = FloatArray(96) { 0.02f }
    private var phase = 0f
    private var mode = "tunnel"
    private var playing = false
    private var attached = false
    private var energy = 0.08f
    private var pulse = 0.08f
    private val cyan = 0xFF45E8E0.toInt()
    private val blue = 0xFF647BFF.toInt()
    private val violet = 0xFFB65CFF.toInt()
    private val pink = 0xFFFF4F9A.toInt()

    private val frame = object : Runnable {
        override fun run() {
            if (!attached || !playing || visibility != VISIBLE) return
            phase = (phase + 0.012f + energy * 0.035f) % 1f
            pulse = max(energy, pulse * 0.91f)
            invalidate()
            postDelayed(this, 32L)
        }
    }

    init {
        contentDescription = "Музична візуалізація: політ крізь тунель"
        setLayerType(LAYER_TYPE_HARDWARE, null)
        isClickable = false
        isFocusable = false
    }

    fun setMode(value: String) { mode = value; invalidate() }

    fun setAudioLevels(levels: FloatArray) {
        if (levels.isEmpty()) return
        var total = 0f
        var peak = 0f
        for (i in waveform.indices) {
            val value = levels[(i * levels.size / waveform.size).coerceIn(0, levels.lastIndex)]
                .coerceIn(0f, 1f)
            waveform[i] = waveform[i] * 0.38f + value * 0.62f
            total += value
            peak = max(peak, value)
        }
        val average = total / waveform.size
        energy = (average * 1.8f + peak * 0.28f).coerceIn(0.04f, 1f)
        pulse = max(pulse, (peak * 0.72f).coerceIn(0f, 1f))
        if (playing) invalidate()
    }

    fun setPlaying(value: Boolean) {
        if (playing == value) return
        playing = value
        removeCallbacks(frame)
        if (attached && playing && visibility == VISIBLE) post(frame)
        invalidate()
    }

    fun resetMotion() {
        phase = 0f
        energy = 0.08f
        pulse = 0.08f
        waveform.fill(0.02f)
        invalidate()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        removeCallbacks(frame)
        if (attached && playing && visibility == VISIBLE) post(frame)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attached = true
        if (playing && visibility == VISIBLE) post(frame)
    }

    override fun onDetachedFromWindow() {
        attached = false
        removeCallbacks(frame)
        super.onDetachedFromWindow()
    }


    private fun drawAurora(canvas: Canvas, w: Float, h: Float, cx: Float, cy: Float, beat: Float) {
        val colors = intArrayOf(cyan, blue, violet, pink)
        for (layer in 0..3) {
            polygon.reset()
            val baseline = h * (0.38f + layer * 0.075f)
            val amp = h * (0.07f + beat * 0.12f) * (1f - layer * 0.12f)
            for (step in 0..100) {
                val x = w * step / 100f
                val p = step / 100f
                val sample = waveform[(p * (waveform.size - 1)).toInt()]
                val y = baseline + sin(p * 10.0 + phase * 6.0 + layer * 1.3).toFloat() * amp * (0.35f + sample)
                if (step == 0) polygon.moveTo(x, y) else polygon.lineTo(x, y)
            }
            ringPaint.color = colors[layer]
            ringPaint.alpha = 190 - layer * 25
            ringPaint.strokeWidth = (2.2f - layer * 0.25f) * density
            ringPaint.setShadowLayer(8f * density, 0f, 0f, colors[layer])
            canvas.drawPath(polygon, ringPaint)
            ringPaint.clearShadowLayer()
        }
    }

    private fun drawSpectrum(canvas: Canvas, w: Float, h: Float, beat: Float) {
        val count = 48
        val gap = 2f * density
        val barWidth = ((w - gap * (count - 1)) / count).coerceAtLeast(1f)
        for (i in 0 until count) {
            val value = waveform[(i * waveform.size / count).coerceIn(0, waveform.lastIndex)]
            val barHeight = h * (0.06f + value * 0.78f + beat * 0.08f)
            val left = i * (barWidth + gap)
            val top = h - barHeight
            ringPaint.style = Paint.Style.FILL
            ringPaint.shader = LinearGradient(left, top, left, h, intArrayOf(cyan, blue, violet), null, Shader.TileMode.CLAMP)
            canvas.drawRoundRect(left, top, left + barWidth, h, 2f * density, 2f * density, ringPaint)
            ringPaint.shader = null
            ringPaint.style = Paint.Style.STROKE
        }
    }

    private fun drawPulse(canvas: Canvas, w: Float, h: Float, cx: Float, cy: Float, beat: Float) {
        val radius = w.coerceAtMost(h) * (0.12f + beat * 0.25f)
        for (i in 0..5) {
            val r = radius * (0.55f + i * 0.28f) + ((phase * 45f) % 24f)
            ringPaint.color = when (i % 4) { 0 -> cyan; 1 -> blue; 2 -> violet; else -> pink }
            ringPaint.alpha = (180 - i * 18).coerceIn(40, 200)
            ringPaint.strokeWidth = (1.5f + beat * 2f) * density
            canvas.drawCircle(cx, cy, r, ringPaint)
        }
        glowPaint.color = cyan
        glowPaint.alpha = (100 + beat * 130).toInt().coerceIn(80, 230)
        glowPaint.setShadowLayer(18f * density, 0f, 0f, violet)
        canvas.drawCircle(cx, cy, radius * 0.22f, glowPaint)
        glowPaint.clearShadowLayer()
        glowPaint.alpha = 255
    }

    private fun drawParticles(canvas: Canvas, w: Float, h: Float, cx: Float, cy: Float, beat: Float) {
        for (i in 0 until 72) {
            val angle = i * 2.399963
            val depth = ((i / 72f + phase * (0.35f + beat * 0.8f)) % 1f)
            val radius = depth * w.coerceAtMost(h) * 0.72f
            val x = cx + cos(angle + phase * 2.0).toFloat() * radius
            val y = cy + sin(angle + phase * 2.0).toFloat() * radius
            val size = (1.1f + waveform[i % waveform.size] * 3.2f) * density
            glowPaint.color = when (i % 4) { 0 -> cyan; 1 -> blue; 2 -> violet; else -> pink }
            glowPaint.alpha = (90 + depth * 150).toInt().coerceIn(50, 230)
            canvas.drawCircle(x, y, size, glowPaint)
        }
        glowPaint.alpha = 255
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        backgroundPaint.shader = LinearGradient(
            0f, 0f, w, h,
            intArrayOf(0xFF050914.toInt(), 0xFF10102B.toInt(), 0xFF080817.toInt()),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, backgroundPaint)
        val cx = w * (0.5f + 0.025f * sin(phase * 2.0 * PI).toFloat())
        val cy = h * (0.5f + 0.018f * cos(phase * 2.0 * PI).toFloat())
        val beat = if (playing) pulse else 0.06f
        when (mode) {
            "aurora" -> { drawAurora(canvas, w, h, cx, cy, beat); return }
            "spectrum" -> { drawSpectrum(canvas, w, h, beat); return }
            "pulse" -> { drawPulse(canvas, w, h, cx, cy, beat); return }
            "particles" -> { drawParticles(canvas, w, h, cx, cy, beat); return }
            // "auto" intentionally uses the tunnel only while artwork is unavailable.
        }
        val glowRadius = (w.coerceAtMost(h) * (0.18f + beat * 0.13f)).coerceAtLeast(1f)
        glowPaint.shader = RadialGradient(
            cx, cy, glowRadius,
            intArrayOf(0x665E5BFF, 0x2235DDE8, 0x00000000),
            floatArrayOf(0f, 0.48f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, glowRadius, glowPaint)
        glowPaint.shader = null

        // Concentric perspective frames rush from the vanishing point toward the viewer.
        val ringCount = 19
        for (i in 0 until ringCount) {
            val depth = ((i.toFloat() / ringCount + phase) % 1f)
            val perspective = 0.055f + depth * 1.42f
            val wobble = sin(depth * 8.0 + phase * 5.0).toFloat() * (0.012f + beat * 0.012f)
            val halfW = w * (0.055f + perspective * 0.48f) * (1f + wobble)
            val halfH = h * (0.055f + perspective * 0.48f) * (1f - wobble * 0.5f)
            val color = when (i % 4) { 0 -> cyan; 1 -> blue; 2 -> violet; else -> pink }
            val alpha = (45 + depth * 165).toInt().coerceIn(35, 210)
            ringPaint.color = color
            ringPaint.alpha = alpha
            ringPaint.strokeWidth = (0.8f + depth * 2.2f + beat * 1.4f) * density
            ringPaint.setShadowLayer((2f + beat * 7f) * density, 0f, 0f, color)

            polygon.reset()
            val sides = 8
            for (side in 0 until sides) {
                val angle = (side.toDouble() / sides * 2.0 * PI) + PI / 8.0
                val x = cx + cos(angle).toFloat() * halfW
                val y = cy + sin(angle).toFloat() * halfH
                if (side == 0) polygon.moveTo(x, y) else polygon.lineTo(x, y)
            }
            polygon.close()
            canvas.drawPath(polygon, ringPaint)
            ringPaint.clearShadowLayer()
        }

        // Fine radial light trails emphasize forward movement without heavy geometry.
        val rays = 28
        for (i in 0 until rays) {
            val angle = i.toDouble() / rays * 2.0 * PI
            val inner = 0.10f + ((i % 5) * 0.012f)
            val outer = 0.32f + ((i % 7) * 0.075f)
            val wobble = sin(phase * 9.0 + i).toFloat() * 0.025f
            val x1 = cx + cos(angle).toFloat() * w * inner
            val y1 = cy + sin(angle).toFloat() * h * inner
            val x2 = cx + cos(angle).toFloat() * w * (outer + wobble)
            val y2 = cy + sin(angle).toFloat() * h * (outer + wobble)
            linePaint.color = if (i % 3 == 0) violet else if (i % 2 == 0) cyan else blue
            linePaint.alpha = (35 + beat * 105).toInt().coerceIn(25, 150)
            linePaint.strokeWidth = (0.6f + beat * 1.1f) * density
            canvas.drawLine(x1, y1, x2, y2, linePaint)
        }

        // The center breathes with the captured waveform, rather than showing static bars.
        val centerRadius = (w.coerceAtMost(h) * (0.018f + beat * 0.035f)).coerceAtLeast(2f * density)
        glowPaint.color = cyan
        glowPaint.alpha = (100 + beat * 130).toInt().coerceIn(80, 230)
        glowPaint.setShadowLayer(12f * density, 0f, 0f, blue)
        canvas.drawCircle(cx, cy, centerRadius, glowPaint)
        glowPaint.clearShadowLayer()
        glowPaint.alpha = 255
    }
}
