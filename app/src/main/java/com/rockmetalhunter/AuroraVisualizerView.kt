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
    // Keep the Media3 audio session so capture can be recreated if this View is detached and reattached.
    private var audioSessionId: Int = 0
    private var playing = false
    private var attached = false
    private var phase = 0f
    private var primaryColor = 0xFF54E6E0.toInt()
    private var secondaryColor = 0xFF648BFF.toInt()
    var onBeatLevel: ((Float) -> Unit)? = null
    var onWaveformLevels: ((FloatArray) -> Unit)? = null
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
        // A transient zero during Media3 controller/service reconnection must not
        // erase the last valid session ID or tear down a working capture.
        if (sessionId <= 0) return
        if (sessionId == audioSessionId && visualizer != null) return
        audioSessionId = sessionId
        releaseCapture()
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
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
                        val snapshot = levels.copyOf()
                        post { onWaveformLevels?.invoke(snapshot) }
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
        // The View may be removed/re-added when the player is collapsed or expanded.
        // onDetachedFromWindow releases Visualizer, so recreate its capture binding here.
        if (audioSessionId > 0 && ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            attachToAudioSession(audioSessionId)
        }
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
                // Keep the Aurora visibly animated even when Android blocks or delays audio capture.
                // Real waveform samples still raise the amplitude and make the waves react to music.
                val fallback = 0.16f + 0.08f * (0.5f + 0.5f * sin((phase * 1.8f + position * 7f + offsets[layer]).toDouble()).toFloat())
                val audio = if (playing) max(levels[index], fallback) else 0.025f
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


/** Classic Winamp-style spectrum bars fed by the same audio capture as Aurora. */
class WinampBarsView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bars = FloatArray(48) { 0.04f }
    private var primaryColor = 0xFF54E6E0.toInt()
    private var secondaryColor = 0xFF648BFF.toInt()
    private var playing = false

    fun setThemeColors(primary: Int, secondary: Int) {
        primaryColor = primary
        secondaryColor = secondary
        invalidate()
    }

    fun setPlaying(value: Boolean) {
        playing = value
        if (!value) for (i in bars.indices) bars[i] *= 0.35f
        invalidate()
    }

    fun setAudioLevels(levels: FloatArray) {
        if (levels.isEmpty()) return
        for (i in bars.indices) {
            val source = (i * levels.size / bars.size).coerceIn(0, levels.lastIndex)
            val target = (levels[source] * 2.35f).coerceIn(0.035f, 1f)
            bars[i] = maxOf(target, bars[i] * 0.72f)
        }
        invalidate()
    }

    init {
        contentDescription = "Winamp-style vertical audio spectrum"
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val gap = 2f * density
        val barWidth = ((w - gap * (bars.size - 1)) / bars.size).coerceAtLeast(1f)
        val baseline = h - 2f * density
        paint.style = Paint.Style.FILL
        paint.shader = null
        paint.color = primaryColor
        paint.alpha = 45
        canvas.drawRect(0f, baseline, w, baseline + density, paint)
        for (i in bars.indices) {
            val value = if (playing) bars[i] else bars[i] * 0.35f
            val barHeight = (h * 0.88f * value.coerceIn(0.025f, 1f)).coerceAtLeast(2f * density)
            val left = i * (barWidth + gap)
            val top = baseline - barHeight
            paint.alpha = 230
            paint.shader = LinearGradient(left, top, left, baseline,
                intArrayOf(secondaryColor, primaryColor), null, Shader.TileMode.CLAMP)
            canvas.drawRoundRect(left, top, left + barWidth, baseline, 1.2f * density, 1.2f * density, paint)
            paint.shader = null
            paint.alpha = 190
            paint.color = 0xFFFFFFFF.toInt()
            val capHeight = (2f * density).coerceAtMost(barHeight)
            canvas.drawRect(left, top, left + barWidth, top + capHeight, paint)
            paint.color = primaryColor
        }
        paint.shader = null
        paint.alpha = 255
    }
}


/** Small skulls around the player frame, pulsing to the captured music waveform. */
class PlayerSpectrumBorderDrawable(private val density: Float = 1f) : android.graphics.drawable.Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private var levels = FloatArray(96) { 0.025f }
    private var primary = 0xFF83E9F2.toInt()
    private var secondary = 0xFF9C8CFF.toInt()
    private var active = false

    fun setThemeColors(first: Int, second: Int) {
        primary = first
        secondary = second
        invalidateSelf()
    }

    fun setAudioLevels(values: FloatArray) {
        if (values.isEmpty()) return
        for (i in levels.indices) {
            val source = (i * values.size / levels.size).coerceIn(0, values.lastIndex)
            val target = values[source].coerceIn(0f, 1f)
            levels[i] = max(target, levels[i] * 0.62f)
        }
        active = true
        invalidateSelf()
    }

    fun setActive(value: Boolean) {
        active = value
        if (!value) for (i in levels.indices) levels[i] *= 0.25f
        invalidateSelf()
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        if (w <= 0f || h <= 0f) return
        val step = 27f * density
        val skullSize = 13f * density
        val inset = skullSize * 0.72f
        val horizontalCount = (w / step).toInt().coerceAtLeast(2)
        val verticalCount = (h / step).toInt().coerceAtLeast(2)
        var index = 0

        fun levelAt(): Float {
            val value = levels[index % levels.size]
            index++
            return if (active) value else value * 0.12f
        }

        for (i in 0..horizontalCount) {
            val x = inset + (w - inset * 2f) * i / horizontalCount
            val topLevel = levelAt()
            drawSkull(canvas, x, inset, skullSize, if (i % 2 == 0) primary else secondary, topLevel)
            val bottomLevel = levelAt()
            drawSkull(canvas, x, h - inset, skullSize, if (i % 2 == 0) secondary else primary, bottomLevel)
        }
        for (i in 1 until verticalCount) {
            val y = inset + (h - inset * 2f) * i / verticalCount
            val leftLevel = levelAt()
            drawSkull(canvas, inset, y, skullSize, if (i % 2 == 0) primary else secondary, leftLevel)
            val rightLevel = levelAt()
            drawSkull(canvas, w - inset, y, skullSize, if (i % 2 == 0) secondary else primary, rightLevel)
        }
    }

    private fun drawSkull(canvas: Canvas, cx: Float, cy: Float, baseSize: Float, color: Int, audioLevel: Float) {
        val pulse = audioLevel.coerceIn(0f, 1f)
        val scale = 0.78f + pulse * 0.42f
        val size = baseSize * scale
        val half = size * 0.5f
        canvas.save()
        canvas.translate(cx, cy)
        paint.color = color
        paint.alpha = (150 + pulse * 105).toInt().coerceIn(0, 255)
        paint.setShadowLayer((1.5f + pulse * 3f) * density, 0f, 0f, color)

        // Rounded cranium and short jaw form a recognizable compact skull silhouette.
        canvas.drawRoundRect(-half * 0.78f, -half * 0.78f, half * 0.78f, half * 0.48f,
            half * 0.42f, half * 0.42f, paint)
        canvas.drawRoundRect(-half * 0.55f, half * 0.18f, half * 0.55f, half * 0.88f,
            half * 0.13f, half * 0.13f, paint)
        paint.clearShadowLayer()

        // Dark eye sockets, nose and separated teeth make the skull readable at small sizes.
        paint.color = 0xFF10131B.toInt()
        paint.alpha = 235
        canvas.drawOval(-half * 0.59f, -half * 0.28f, -half * 0.08f, half * 0.22f, paint)
        canvas.drawOval(half * 0.08f, -half * 0.28f, half * 0.59f, half * 0.22f, paint)
        val nose = Path().apply {
            moveTo(0f, half * 0.18f)
            lineTo(-half * 0.13f, half * 0.43f)
            lineTo(half * 0.13f, half * 0.43f)
            close()
        }
        canvas.drawPath(nose, paint)
        paint.color = color
        paint.alpha = 245
        paint.strokeWidth = (0.9f * density).coerceAtLeast(0.7f)
        paint.style = Paint.Style.STROKE
        canvas.drawLine(-half * 0.35f, half * 0.55f, half * 0.35f, half * 0.55f, paint)
        canvas.drawLine(-half * 0.16f, half * 0.53f, -half * 0.16f, half * 0.79f, paint)
        canvas.drawLine(half * 0.16f, half * 0.53f, half * 0.16f, half * 0.79f, paint)
        paint.style = Paint.Style.FILL
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) { paint.colorFilter = colorFilter; invalidateSelf() }
    override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
}
