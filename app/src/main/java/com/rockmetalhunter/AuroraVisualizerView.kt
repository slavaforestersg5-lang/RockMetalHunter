package com.rockmetalhunter

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.LinearGradient
import android.graphics.Shader
import android.media.audiofx.Visualizer
import android.os.Build
import android.view.View
import androidx.core.content.ContextCompat
import kotlin.math.max
import kotlin.math.sin

/** Smooth Aurora waveforms driven by the playing audio session. */
class AuroraVisualizerView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val paths = Array(3) { Path() }
    private val levels = FloatArray(96) { 0.025f }
    private var visualizer: Visualizer? = null
    private var playing = false
    private var attached = false
    private var phase = 0f
    private var primaryColor = 0xFF54E6E0.toInt()
    private var secondaryColor = 0xFF648BFF.toInt()
    var onBeatLevel: ((Float) -> Unit)? = null
    private var bassEnvelope = 0f
    private var waveformEnvelope = 0f

    fun setThemeColors(primary: Int, secondary: Int) {
        primaryColor = primary
        secondaryColor = secondary
        invalidate()
    }

    private val frame = object : Runnable {
        override fun run() {
            if (!attached || !playing) return
            phase += 0.045f
            invalidate()
            postDelayed(this, 25L)
        }
    }

    init {
        contentDescription = "Aurora audio reactive waves"
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    fun attachToAudioSession(sessionId: Int) {
        releaseCapture()
        if (sessionId <= 0 || ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        try {
            visualizer = Visualizer(sessionId).apply {
                captureSize = Visualizer.getCaptureSizeRange()[1]
                setDataCaptureListener(object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(v: Visualizer, data: ByteArray, samplingRate: Int) {
                        val count = levels.size
                        var squareTotal = 0f
                        var peak = 0f
                        for (i in data.indices) {
                            val sample = ((data[i].toInt() and 0xFF) - 128) / 128f
                            val magnitude = kotlin.math.abs(sample)
                            squareTotal += sample * sample
                            if (magnitude > peak) peak = magnitude
                        }
                        val rms = kotlin.math.sqrt(squareTotal / data.size.coerceAtLeast(1))
                        val attack = (rms * 4.8f + (peak - waveformEnvelope).coerceAtLeast(0f) * 1.4f).coerceIn(0f, 1f)
                        waveformEnvelope = max(attack, waveformEnvelope * 0.72f)
                        post { onBeatLevel?.invoke(waveformEnvelope) }
                        for (i in 0 until count) {
                            val index = i * data.size / count
                            val sample = ((data[index].toInt() and 0xFF) - 128) / 128f
                            val next = (kotlin.math.abs(sample) * 1.8f).coerceIn(0.025f, 1f)
                            levels[i] = levels[i] * 0.48f + next * 0.52f
                        }
                        postInvalidate()
                    }
                    override fun onFftDataCapture(v: Visualizer, data: ByteArray, samplingRate: Int) {
                        val nyquist = samplingRate / 2000f
                        var bassTotal = 0f
                        var bassBins = 0
                        for (bin in 2 until minOf(24, data.size / 2)) {
                            val frequency = bin * nyquist / (data.size / 2f)
                            if (frequency in 35f..180f) {
                                val real = data[2 * bin].toInt()
                                val imaginary = data[2 * bin + 1].toInt()
                                bassTotal += kotlin.math.sqrt((real * real + imaginary * imaginary).toFloat())
                                bassBins++
                            }
                        }
                        val bass = if (bassBins > 0) (bassTotal / bassBins / 42f).coerceIn(0f, 1f) else 0f
                        val transient = (bass - bassEnvelope).coerceAtLeast(0f) * 3.5f
                        bassEnvelope = max(bass, bassEnvelope * 0.78f)
                        val pulse = max(bassEnvelope * 0.72f, transient).coerceIn(0f, 1f)
                        post { onBeatLevel?.invoke(pulse) }
                    }
                }, Visualizer.getMaxCaptureRate() / 2, true, true)
                enabled = true
            }
        } catch (_: Exception) {
            releaseCapture()
        }
    }

    fun setPlaying(value: Boolean) {
        if (playing == value) return
        playing = value
        if (!value) onBeatLevel?.invoke(0f)
        removeCallbacks(frame)
        if (attached && playing) post(frame)
        invalidate()
    }

    fun stopAnimation() {
        playing = false
        onBeatLevel?.invoke(0f)
        removeCallbacks(frame)
        releaseCapture()
        invalidate()
    }

    private fun releaseCapture() {
        try { visualizer?.enabled = false } catch (_: Exception) {}
        try { visualizer?.release() } catch (_: Exception) {}
        visualizer = null
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attached = true
        if (playing) post(frame)
    }

    override fun onDetachedFromWindow() {
        attached = false
        removeCallbacks(frame)
        releaseCapture()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val colors = intArrayOf(primaryColor and 0x00FFFFFF, primaryColor, secondaryColor, secondaryColor and 0x00FFFFFF)
        val shader = LinearGradient(0f, 0f, w, 0f, colors, null, Shader.TileMode.CLAMP)
        val center = h * 0.5f
        val amplitudes = floatArrayOf(0.30f, 0.22f, 0.15f)
        val offsets = floatArrayOf(0f, 1.7f, 3.2f)
        for (layer in 0..2) {
            val path = paths[layer]
            path.reset()
            val step = 3f * density
            var x = 0f
            while (x <= w + step) {
                val position = (x / w).coerceIn(0f, 1f)
                val index = (position * (levels.size - 1)).toInt().coerceIn(0, levels.lastIndex)
                val audio = if (playing) levels[index] else 0.025f
                val envelope = 0.35f + 0.65f * sin(position * Math.PI).toFloat()
                val wave = sin(position * 10.5 + phase + offsets[layer]).toFloat()
                val detail = sin(position * 23.0 - phase * 1.4 + offsets[layer]).toFloat()
                val y = center + (wave * audio * amplitudes[layer] * h * envelope) +
                    (detail * audio * 0.10f * h * envelope)
                if (x == 0f) path.moveTo(x, y) else path.lineTo(x, y)
                x += step
            }
            paint.shader = shader
            paint.strokeWidth = (if (layer == 0) 2.8f else 1.7f) * density
            paint.alpha = if (playing) (190 - layer * 35) else 55
            paint.setShadowLayer((if (layer == 0) 9f else 5f) * density, 0f, 0f, primaryColor)
            canvas.drawPath(path, paint)
            paint.clearShadowLayer()
        }
        paint.shader = null
        paint.alpha = 255
    }
}
