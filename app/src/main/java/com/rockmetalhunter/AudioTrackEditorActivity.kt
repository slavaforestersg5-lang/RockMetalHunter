package com.rockmetalhunter

import android.app.Activity
import android.content.Intent
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.MotionEvent
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.io.IOException

class AudioTrackEditorActivity : AppCompatActivity() {
    private val pickSource = 6201
    private val saveOutput = 6202
    private var source: Uri? = null
    private var durationUs = 0L
    private var startMs = 0L
    private var endMs = 0L
    private var player: MediaPlayer? = null
    private var previewDuration = 0
    private var isSeeking = false
    private lateinit var startBar: SeekBar
    private lateinit var endBar: SeekBar
    private lateinit var rangeLabel: TextView
    private lateinit var nameInput: EditText
    private lateinit var saveButton: Button
    private lateinit var previewBar: SeekBar
    private lateinit var previewTime: TextView
    private lateinit var playButton: Button
    private val handler = Handler(Looper.getMainLooper())
    private var holdDirection = 0
    private val previewTicker = object : Runnable {
        override fun run() {
            val p = player
            if (p != null && p.isPlaying && !isSeeking) {
                previewBar.progress = p.currentPosition.coerceAtLeast(0)
                previewTime.text = "${time(p.currentPosition.toLong())} / ${time(previewDuration.toLong())}"
            }
            handler.postDelayed(this, 200)
        }
    }
    private val holdSeek = object : Runnable {
        override fun run() {
            val p = player
            if (holdDirection != 0 && p != null) {
                p.seekTo((p.currentPosition + holdDirection * 2000).coerceIn(0, previewDuration))
                handler.postDelayed(this, 180)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); buildUi(); handler.post(previewTicker) }

    private fun buildUi() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(16)); setBackgroundColor(0xFF080D18.toInt()) }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(TextView(this).apply { text = "РЕДАКТОР ТРЕКІВ"; textSize = 20f; setTextColor(0xFF83E9F2.toInt()) }, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(button("←") { finish() }, LinearLayout.LayoutParams(dp(48), dp(42))); root.addView(header)
        root.addView(button("＋  ОБРАТИ АУДІОФАЙЛ") { chooseSource() }, LinearLayout.LayoutParams(-1, dp(48)))
        root.addView(section("ПРОСЛУХОВУВАННЯ"))
        previewBar = SeekBar(this).apply { max = 1; isEnabled = false }
        root.addView(previewBar)
        previewTime = TextView(this).apply { text = "00:00 / 00:00"; setTextColor(0xFF9CB9CA.toInt()); textSize = 12f }
        root.addView(previewTime)
        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; weightSum = 4f }
        val back = button("⏪") {}; val play = button("▶") { togglePreview() }; val stop = button("■") { stopPreview() }; val forward = button("⏩") {}
        controls.addView(back, LinearLayout.LayoutParams(0, dp(44), 1f))
        controls.addView(play, LinearLayout.LayoutParams(0, dp(44), 1f))
        controls.addView(stop, LinearLayout.LayoutParams(0, dp(44), 1f))
        controls.addView(forward, LinearLayout.LayoutParams(0, dp(44), 1f))
        playButton = play
        bindHoldSeek(back, -1); bindHoldSeek(forward, 1)
        root.addView(controls)
        previewBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, value: Int, user: Boolean) { if (user) previewTime.text = "${time(value.toLong())} / ${time(previewDuration.toLong())}" }
            override fun onStartTrackingTouch(s: SeekBar?) { isSeeking = true }
            override fun onStopTrackingTouch(s: SeekBar?) { player?.seekTo(s?.progress ?: 0); isSeeking = false }
        })
        root.addView(section("ПОЧАТОК ФРАГМЕНТА"))
        startBar = SeekBar(this).apply { max = 1000; isEnabled = false }; root.addView(startBar)
        root.addView(section("КІНЕЦЬ ФРАГМЕНТА"))
        endBar = SeekBar(this).apply { max = 1000; progress = 1000; isEnabled = false }; root.addView(endBar)
        rangeLabel = TextView(this).apply { text = "Оберіть аудіофайл"; setTextColor(0xFF83E9F2.toInt()); textSize = 12f }; root.addView(rangeLabel)
        startBar.setOnSeekBarChangeListener(listener { v -> startMs = durationUs / 1000L * v / 1000L; if (startMs >= endMs) endMs = (startMs + 250L).coerceAtMost(durationUs / 1000L); updateRange() })
        endBar.setOnSeekBarChangeListener(listener { v -> endMs = durationUs / 1000L * v / 1000L; if (endMs <= startMs) startMs = (endMs - 250L).coerceAtLeast(0L); updateRange() })
        root.addView(section("НАЗВА ФАЙЛУ"))
        nameInput = EditText(this).apply { setSingleLine(true); setTextColor(0xFFEAF7FF.toInt()); hint = "Назва треку"; setPadding(dp(10), 0, dp(10), 0); setBackgroundColor(0xFF142638.toInt()) }
        root.addView(nameInput, LinearLayout.LayoutParams(-1, dp(48)))
        root.addView(section("ФОРМАТ І ЯКІСТЬ"))
        root.addView(TextView(this).apply { text = "MP3 зберігається без перекодування, із початковою якістю. Для інших форматів поки доступний експорт M4A без перекодування."; textSize = 12f; setTextColor(0xFF9CB9CA.toInt()) })
        saveButton = button("ЗБЕРЕГТИ ОБРІЗАНИЙ ТРЕК") { createOutput() }.apply { isEnabled = false }
        root.addView(saveButton, LinearLayout.LayoutParams(-1, dp(50))); setContentView(root)
    }

    private fun bindHoldSeek(button: Button, direction: Int) {
        button.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> { holdDirection = direction; handler.removeCallbacks(holdSeek); handler.postDelayed(holdSeek, 350); true }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { holdDirection = 0; handler.removeCallbacks(holdSeek); if (event.action == MotionEvent.ACTION_UP) player?.let { it.seekTo((it.currentPosition + direction * 5000).coerceIn(0, previewDuration)) }; true }
                else -> true
            }
        }
    }

    private fun togglePreview() {
        val p = player ?: return
        if (p.isPlaying) { p.pause(); playButton.text = "▶" } else { p.start(); playButton.text = "Ⅱ" }
    }

    private fun stopPreview() { player?.let { it.pause(); it.seekTo(0) }; playButton.text = "▶"; previewBar.progress = 0 }

    private fun preparePreview(uri: Uri) {
        releasePlayer()
        val p = MediaPlayer()
        player = p
        try {
            p.setDataSource(this, uri)
            p.setOnPreparedListener {
                previewDuration = it.duration.coerceAtLeast(1)
                previewBar.max = previewDuration
                previewBar.progress = 0
                previewBar.isEnabled = true
                previewTime.text = "00:00 / ${time(previewDuration.toLong())}"
                playButton.isEnabled = true
            }
            p.setOnCompletionListener { playButton.text = "▶" }
            p.setOnErrorListener { _, _, _ -> Toast.makeText(this, "Не вдалося відтворити цей файл", Toast.LENGTH_LONG).show(); true }
            p.prepareAsync()
        } catch (e: Exception) { releasePlayer(); Toast.makeText(this, e.message ?: "Помилка відтворення", Toast.LENGTH_LONG).show() }
    }

    private fun releasePlayer() {
        holdDirection = 0; handler.removeCallbacks(holdSeek)
        try { player?.release() } catch (_: Exception) {}
        player = null; previewBar.isEnabled = false; playButton.text = "▶"
    }

    private fun chooseSource() { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "audio/*" }, pickSource) }
    @Deprecated("Document picker compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data); if (resultCode != Activity.RESULT_OK) return
        val uri = data?.data ?: return
        if (requestCode == pickSource) inspectSource(uri) else if (requestCode == saveOutput) exportTo(uri)
    }

    private fun inspectSource(uri: Uri) {
        try {
            val ex = MediaExtractor(); ex.setDataSource(this, uri, null)
            var fmt: MediaFormat? = null
            for (i in 0 until ex.trackCount) { val f = ex.getTrackFormat(i); if ((f.getString(MediaFormat.KEY_MIME) ?: "").startsWith("audio/")) { fmt = f; break } }; ex.release()
            val f = fmt ?: throw IOException("Аудіодоріжку не знайдено")
            durationUs = f.getLong(MediaFormat.KEY_DURATION); if (durationUs <= 0) throw IOException("Не вдалося визначити тривалість")
            source = uri; try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
            startMs = 0; endMs = durationUs / 1000L; startBar.isEnabled = true; endBar.isEnabled = true; startBar.progress = 0; endBar.progress = 1000
            val display = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else "audio" } ?: "audio"
            nameInput.setText(display.substringBeforeLast('.')); saveButton.isEnabled = true; updateRange(); preparePreview(uri)
        } catch (e: Exception) { source = null; saveButton.isEnabled = false; Toast.makeText(this, e.message ?: "Помилка читання аудіо", Toast.LENGTH_LONG).show() }
    }

    private fun createOutput() {
        val isMp3 = contentResolver.getType(source ?: return)?.equals("audio/mpeg", true) == true || nameInput.text.toString().endsWith(".mp3", true)
        val safe = nameInput.text.toString().trim().replace("/", "_").replace("\\", "_").ifBlank { "trimmed_track" }
        val mime = if (isMp3) "audio/mpeg" else "audio/mp4"
        val ext = if (isMp3) ".mp3" else ".m4a"
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = mime; putExtra(Intent.EXTRA_TITLE, safe.removeSuffix(".mp3").removeSuffix(".m4a") + ext) }, saveOutput)
    }

    private fun exportTo(destination: Uri) {
        val inputUri = source ?: return
        saveButton.isEnabled = false
        Thread {
            var ex: MediaExtractor? = null; var mux: MediaMuxer? = null; var temp: File? = null
            try {
                val mime = contentResolver.getType(inputUri) ?: ""
                if (mime.equals("audio/mpeg", true) || mime.equals("audio/mp3", true)) {
                    temp = File(cacheDir, "trim_${System.currentTimeMillis()}.mp3")
                    val raw = File(cacheDir, "source_${System.currentTimeMillis()}.mp3")
                    try {
                        contentResolver.openInputStream(inputUri)?.use { input -> raw.outputStream().use { input.copyTo(it) } } ?: throw IOException("Не вдалося прочитати MP3")
                        Mp3FrameTrimmer.trim(raw, temp, startMs, endMs)
                        contentResolver.openOutputStream(destination, "wt")?.use { out -> temp.inputStream().use { it.copyTo(out) } } ?: throw IOException("Не вдалося записати MP3")
                    } finally { raw.delete() }
                } else {
                    ex = MediaExtractor(); ex.setDataSource(this, inputUri, null); var index = -1; var fmt: MediaFormat? = null
                    for (i in 0 until ex.trackCount) { val f = ex.getTrackFormat(i); if ((f.getString(MediaFormat.KEY_MIME) ?: "").startsWith("audio/")) { index = i; fmt = f; break } }
                    if (index < 0 || fmt == null) throw IOException("Аудіодоріжку не знайдено")
                    temp = File(cacheDir, "trim_${System.currentTimeMillis()}.m4a")
                    mux = MediaMuxer(temp.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4); ex.selectTrack(index); val outTrack = mux.addTrack(fmt); mux.start()
                    ex.seekTo(startMs * 1000L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                    val buffer = java.nio.ByteBuffer.allocate(1024 * 1024); val info = android.media.MediaCodec.BufferInfo()
                    while (true) { buffer.clear(); val size = ex.readSampleData(buffer, 0); if (size < 0) break; val pts = ex.sampleTime; if (pts < 0 || pts >= endMs * 1000L) break; if (pts >= startMs * 1000L) { info.set(0, size, pts - startMs * 1000L, ex.sampleFlags); mux.writeSampleData(outTrack, buffer, info) }; ex.advance() }
                    mux.stop(); mux.release(); mux = null; ex.release(); ex = null
                    contentResolver.openOutputStream(destination, "wt")?.use { out -> temp.inputStream().use { it.copyTo(out) } } ?: throw IOException("Не вдалося записати файл")
                }
                runOnUiThread { Toast.makeText(this, "Фрагмент збережено", Toast.LENGTH_LONG).show(); saveButton.isEnabled = true }
            } catch (e: Exception) { runOnUiThread { Toast.makeText(this, "Помилка експорту: " + (e.message ?: "невідома"), Toast.LENGTH_LONG).show(); saveButton.isEnabled = true } }
            finally { try { mux?.release() } catch (_: Exception) {}; try { ex?.release() } catch (_: Exception) {}; temp?.delete() }
        }.start()
    }

    private fun updateRange() { rangeLabel.text = "Від ${time(startMs)} до ${time(endMs)} • фрагмент ${time((endMs - startMs).coerceAtLeast(0))}" }
    private fun time(ms: Long) = String.format(java.util.Locale.US, "%02d:%02d", ms / 60000L, (ms / 1000L) % 60L)
    private fun section(s: String) = TextView(this).apply { text = s; textSize = 11f; setTextColor(0xFF83E9F2.toInt()); setPadding(0, dp(12), 0, dp(4)) }
    private fun button(s: String, action: () -> Unit) = Button(this).apply { text = s; isAllCaps = false; setOnClickListener { action() } }
    private fun listener(action: (Int) -> Unit) = object : SeekBar.OnSeekBarChangeListener { override fun onProgressChanged(s: SeekBar?, p: Int, user: Boolean) { if (user) action(p) }; override fun onStartTrackingTouch(s: SeekBar?) {}; override fun onStopTrackingTouch(s: SeekBar?) {} }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onDestroy() { handler.removeCallbacks(previewTicker); releasePlayer(); super.onDestroy() }
}
