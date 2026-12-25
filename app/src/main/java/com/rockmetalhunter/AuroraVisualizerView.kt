package com.rockmetalhunter

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * Lightweight Aurora-style animated spectrum for the player.
 * It animates only while playback is active and needs no microphone permission.
 */
class AuroraVisualizerView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val barRect = RectF()
    private var playing = false
    private var attached = false
    private val density = resources.displayMetrics.density
    private val frame = object : Runnable {
        override fun run() {
            if (!attached || !playing) return
            invalidate()
            postDelayed(this, 33L)
        }
    }

    init {
        contentDescription = "Aurora animated music visualization"
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    fun setPlaying(value: Boolean) {
        if (playing == value) return
        playing = value
        removeCallbacks(frame)
        if (attached && playing) post(frame)
        invalidate()
    }

    fun stopAnimation() {
        playing = false
        removeCallbacks(frame)
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attached = true
        if (playing) post(frame)
    }

    override fun onDetachedFromWindow() {
        attached = false
        removeCallbacks(frame)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val labelPaint = paint
        labelPaint.clearShadowLayer()
        labelPaint.textSize = 8.5f * density
        labelPaint.letterSpacingCompat()
        labelPaint.color = 0xFF83DDE8.toInt()
        labelPaint.alpha = 210
        canvas.drawText("A U R O R A   •   LIVE VISUALIZER", 2f * density, 10f * density, labelPaint)

        val count =  thirtySix
        val usableWidth = w - 4f * density
        val gap = 3f * density
        val barWidth = ((usableWidth - gap * (count - 1)) / count).coerceAtLeast(1f)
        val centerY = h * 0.69f
        val maxHeight = h * 0.47f
        val phase = if (playing) SystemClock.uptimeMillis() / 185.0 else 0.0

        for (i in 0 until count) {
            val x = 2f * density + i * (barWidth + gap)
            val envelope = 0.22 + 0.78 * abs(sin((i.toDouble() / count * PI) + phase * 0.10))
            val waveA = abs(sin(phase * 0.075 + i * 0.47))
            val waveB = abs(sin(phase * 0.043 - i * 0.23 + 1.2))
            val movement = if (playing) (0.16 + waveA * 0.57 + waveB * 0.27) else 0.10
            val barHeight = (maxHeight * envelope * movement).toFloat().coerceAtLeast(2f * density)
            val top = centerY - barHeight
            val fraction = i.toFloat() / (count - 1).coerceAtLeast(1)
            paint.color = blend(0xFF5DE4E4.toInt(), 0xFFB79BFF.toInt(), fraction)
            paint.alpha = if (playing) 245 else 115
            paint.setShadowLayer(if (playing) 5f * density else 0f, 0f, 0f, paint.color)
            barRect.set(x, top, x + barWidth, centerY + 1f * density)
            canvas.drawRoundRect(barRect, barWidth / 2f, barWidth / 2f, paint)
            paint.clearShadowLayer()
        }

        paint.alpha = 150
        paint.color = 0xFF5CCDD8.toInt()
        paint.strokeWidth = 1f * density
        canvas.drawLine(2f * density, centerY + 3f * density, w - 2f * density, centerY + 3f * density, paint)
        paint.alpha = 255
    }

    private fun blend(start: Int, end: Int, amount: Float): Int {
        val t = amount.coerceIn(0f, 1f)
        val a = ((start ushr 24) and 0xFF) + (((end ushr 24) and 0xFF) - ((start ushr 24) and 0xFF)) * t
        val r = ((start ushr 16) and 0xFF) + (((end ushr 16) and 0xFF) - ((start ushr 16) and 0xFF)) * t
        val g = ((start ushr 8) and 0xFF) + (((end ushr 8) and 0xFF) - ((start ushr 8) and 0xFF)) * t
        val b = (start and 0xFF) + ((end and 0xFF) - (start and 0xFF)) * t
        return (a.toInt() shl 24) or (r.toInt() shl 16) or (g.toInt() shl 8) or b.toInt()
    }

    private fun Paint.letterSpacingCompat() {
        // Canvas text spacing is intentionally left at the platform default.
    }

    private val thirtySix: Int get() = 36
}
