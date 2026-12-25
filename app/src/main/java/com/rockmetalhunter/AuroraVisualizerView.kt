package com.rockmetalhunter

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import kotlin.math.abs
import kotlin.math.sin

/**
 * Aurora-inspired vertical-line visualizer.
 * The lines pulse rhythmically while playback is active; no microphone permission is used.
 */
class AuroraVisualizerView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val lineRect = RectF()
    private var playing = false
    private var attached = false
    private val density = resources.displayMetrics.density

    private val frame = object : Runnable {
        override fun run() {
            if (!attached || !playing) return
            invalidate()
            postDelayed(this, 30L)
        }
    }

    init {
        contentDescription = "Animated vertical music visualizer"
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

        val count = 48
        val side = 3f * density
        val gap = 2.4f * density
        val lineWidth = ((w - side * 2f - gap * (count - 1)) / count).coerceAtLeast(1f)
        val centerY = h * 0.52f
        val maxHalfHeight = h * 0.43f
        val now = SystemClock.uptimeMillis().toDouble()
        // A steady pulse with layered waves gives the lines a musical, beat-like motion.
        val beatPhase = if (playing) now / 430.0 else 0.0
        val beat = if (playing) (0.5 + 0.5 * sin(beatPhase * 2.0 * Math.PI)).toFloat() else 0f
        val smoothPulse = if (playing) (0.28f + 0.72f * beat * beat) else 0.07f

        for (i in 0 until count) {
            val position = i.toFloat() / (count - 1)
            val waveOne = abs(sin(beatPhase * 0.72 + i * 0.31)).toFloat()
            val waveTwo = abs(sin(beatPhase * 0.39 - i * 0.17 + 1.4)).toFloat()
            val centerEnvelope = 0.35f + 0.65f * abs(sin(position * Math.PI)).toFloat()
            val heightFactor = if (playing) {
                (0.12f + smoothPulse * 0.48f + waveOne * 0.25f + waveTwo * 0.15f) * centerEnvelope
            } else {
                0.055f + 0.035f * centerEnvelope
            }
            val halfHeight = (maxHalfHeight * heightFactor).coerceAtLeast(2f * density)
            val x = side + i * (lineWidth + gap)
            val color = blend(0xFF54E6E0.toInt(), 0xFFB58CFF.toInt(), position)
            paint.color = color
            paint.alpha = if (playing) 245 else 95
            paint.setShadowLayer(if (playing) 5f * density else 0f, 0f, 0f, color)
            lineRect.set(x, centerY - halfHeight, x + lineWidth, centerY + halfHeight)
            canvas.drawRoundRect(lineRect, lineWidth / 2f, lineWidth / 2f, paint)
            paint.clearShadowLayer()
        }
        paint.color = 0xFF5CCDD8.toInt()
        paint.alpha = if (playing) 105 else 55
        paint.strokeWidth = 1f * density
        canvas.drawLine(side, centerY, w - side, centerY, paint)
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
}
