package com.rockmetalhunter

import android.app.Activity
import android.content.Intent
import android.media.*
import android.net.Uri
import android.os.*
import android.provider.OpenableColumns
import android.view.Gravity
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AlertDialog
import java.io.*
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.Executors

class StemSeparationActivity : AppCompatActivity() {
    companion object {
        private const val PICK_AUDIO = 4104
    private const val SAVE_STEM = 4105
        private const val PICK_OUTPUT_TREE = 4106
        private const val MODEL_URL = "https://huggingface.co/adefossez/HTDemucs-6s/resolve/3c5ee475be622df764938de97e4281a7b07ffa58/5c90dfd2.safetensors"
        private const val MODEL_SHA = "d2a1745f0744721f6b8ca5bf469b67c651ea5ed1b52998cab033b2158609d411"
        private const val SPECIALIST_MODEL_URL = "https://media.githubusercontent.com/media/slavaforestersg5-lang/RockMetalHunter/guitar-specialist-weights-v1/models/guitar_htdemucs_6s.safetensors"
        private const val SPECIALIST_MODEL_SHA = "01216286f87f14bf2569e8214a77ff3b0ff1e317573f65f62f7fdf84eab874f7"
        private val STEMS = listOf("drums", "bass", "other", "vocals", "guitar", "piano")
        private val LABELS = listOf("Ударні", "Бас-гітара", "Інші інструменти", "Вокал", "Гітара", "Клавішні")
    }
    private val worker = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val bars = ArrayList<SeekBar>()
    private var mixer: StemPcmMixer? = null
    private var guitarCandidatePlayer: MediaPlayer? = null
    private val levels = IntArray(6) { 100 }
    private var soloPreviewIndex: Int? = null
    private var sourceUri: Uri? = null
    private var nativeEngineTouched = false
    private var sourceName = "Аудіофайл"
    private var lastOutputDir: File? = null
    private var pendingExportFile: File? = null
    private var pendingExportFormat = "wav"
    private var pendingAacBitrate = 192_000
        get() = field
        set(value) {
            field = value
            exportPrefs.edit().putInt("aac_bitrate", value).apply()
        }
    private var pendingSampleRate = 44100
        get() = field
        set(value) {
            field = value
            exportPrefs.edit().putInt("sample_rate", value).apply()
        }
    private var pendingFolderExportDir: File? = null
    private val exportPrefs by lazy { getSharedPreferences("stem_export_settings", MODE_PRIVATE) }
    private fun savedExportTree(): Uri? =
        exportPrefs.getString("last_export_tree_uri", null)?.let { Uri.parse(it) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingAacBitrate = exportPrefs.getInt("aac_bitrate", 192_000)
        pendingSampleRate = exportPrefs.getInt("sample_rate", 44100).let { if (it == 48000) 48000 else 44100 }
        buildUi()
        if (Build.VERSION.SDK_INT < 29 || Build.SUPPORTED_ABIS.none { it == "arm64-v8a" }) {
            status?.text = "Потрібен Android 10 або новіший і 64-бітний процесор ARM."
            startButton?.isEnabled = false
        }
    }
    private var progressStartedAt = 0L
    private var lastProgressFraction = 0f
    private var status: TextView? = null
    private var fileLabel: TextView? = null
    private var progress: ProgressBar? = null
    private var progressLabel: TextView? = null
    private var startButton: Button? = null
    private var playButton: Button? = null
    private var positionBar: SeekBar? = null
    private val ticker = object : Runnable {
        override fun run() {
            val m = mixer
            if (m != null && m.duration > 0) {
                if (positionBar?.isPressed != true)
                    positionBar?.progress = (m.currentPosition * 1000L / m.duration).toInt().coerceIn(0, 1000)
                if (!m.isPlaying && m.currentPosition >= m.duration)
                    playButton?.text = "▶  СЛУХАТИ"
            }
            handler.postDelayed(this, 300)
        }
    }



    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(16))
            setBackgroundColor(0xFF080D18.toInt())
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(TextView(this).apply {
            text = "РОЗДІЛЕННЯ ДОРІЖОК"; textSize = 20f
            typeface = android.graphics.Typeface.DEFAULT_BOLD; setTextColor(0xFF83E9F2.toInt())
        }, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(makeButton("←") { finish() }, LinearLayout.LayoutParams(dp(44), dp(42)))
        root.addView(header)
        root.addView(TextView(this).apply {
            text = "Відокремлення музичних доріжок нейромережею безпосередньо на телефоні"; textSize = 12f
            setTextColor(0xFF9CB9CA.toInt()); setPadding(0, dp(4), 0, dp(10))
        })
        root.addView(makeButton("＋  ОБРАТИ ПІСНЮ") { chooseAudio() }, LinearLayout.LayoutParams(-1, dp(46)))
        fileLabel = TextView(this).apply { text = "Файл не вибрано"; textSize = 12f; setTextColor(0xFFEAF7FF.toInt()); setPadding(0, dp(8), 0, dp(8)) }
        root.addView(fileLabel)
        startButton = makeButton("РОЗДІЛИТИ ПІСНЮ") { startSeparation() }
        root.addView(startButton, LinearLayout.LayoutParams(-1, dp(46)))
        val fileActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fileActions.addView(makeButton("📁  ПАПКА") { showOutputFolder() },
            LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(4); topMargin = dp(6) })
        fileActions.addView(makeButton("ЗБЕРЕГТИ ЯК") { chooseStemToExport() },
            LinearLayout.LayoutParams(0, dp(42), 1f).apply { leftMargin = dp(4); topMargin = dp(6) })
        root.addView(fileActions)
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000; progressTintList = android.content.res.ColorStateList.valueOf(0xFF20D5E8.toInt())
        }
        root.addView(progress, LinearLayout.LayoutParams(-1, dp(7)).apply { topMargin = dp(10) })
        progressLabel = TextView(this).apply { text = "Очікування"; textSize = 11f; setTextColor(0xFF9CB9CA.toInt()) }
        root.addView(progressLabel)
        status = TextView(this).apply {
            text = "Стандартна модель (~55 МБ) та окрема гітарна модель (~110 МБ) завантажуються один раз. Після цього обробка працює офлайн."
            textSize = 11f; setTextColor(0xFF83E9F2.toInt()); setPadding(0, dp(5), 0, dp(8))
        }
        root.addView(status)

        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(section("ШВИДКІ РЕЖИМИ"))
        val modes1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        modes1.addView(makeButton("Лише вокал") { setMode(3) }, LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(7); topMargin = dp(3); bottomMargin = dp(3) })
        modes1.addView(makeButton("Лише гітара") { setMode(4) }, LinearLayout.LayoutParams(0, dp(42), 1f).apply { leftMargin = dp(7); topMargin = dp(3); bottomMargin = dp(3) })
        content.addView(modes1)
        val modes2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        modes2.addView(makeButton("Лише ударні") { setMode(0) }, LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(7); topMargin = dp(3); bottomMargin = dp(3) })
        modes2.addView(makeButton("Без вокалу") { setInstrumental() }, LinearLayout.LayoutParams(0, dp(42), 1f).apply { leftMargin = dp(7); topMargin = dp(3); bottomMargin = dp(3) })
        content.addView(modes2)
        content.addView(makeButton("ГІТАРА СПЕЦ. + МІКШ БЕЗ ВОКАЛУ") { setSpecialistGuitarMix() },
            LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(4); bottomMargin = dp(4) })
        content.addView(section("ГУЧНІСТЬ ДОРІЖОК"))
        LABELS.forEachIndexed { index, labelText ->
            val labelRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val label = TextView(this).apply {
                text = labelText + ": 100%"
                textSize = 12f
                setTextColor(0xFFEAF7FF.toInt())
            }
            labelRow.addView(label, LinearLayout.LayoutParams(0, dp(38), 1f))
            labelRow.addView(makeButton("▶ ОКРЕМО") { previewStem(index) },
                LinearLayout.LayoutParams(dp(92), dp(34)).apply { rightMargin = dp(4) })
            if (index == 4) {
                labelRow.addView(makeButton("▶ СПЕЦ. МОДЕЛЬ") { previewGuitarCandidate() },
                    LinearLayout.LayoutParams(dp(104), dp(34)))
            }
            content.addView(labelRow)
            val bar = SeekBar(this).apply {
                max = 100; progress = 100
                progressTintList = android.content.res.ColorStateList.valueOf(0xFF20D5E8.toInt())
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, value: Int, fromUser: Boolean) {
                        levels[index] = value
                        label.text = labelText + ": " + value + "%"
                        val solo = soloPreviewIndex
                        if (solo == null) mixer?.setVolume(index, value)
                        else if (solo == index) mixer?.setVolume(index, value)
                    }
                    override fun onStartTrackingTouch(s: SeekBar?) = Unit
                    override fun onStopTrackingTouch(s: SeekBar?) = Unit
                })
            }
            bars.add(bar)
            content.addView(bar)
        }
        content.addView(section("ПРОСЛУХОВУВАННЯ МІКШУ"))
        playButton = makeButton("▶  СЛУХАТИ") { togglePlayback() }.apply { isEnabled = false }
        content.addView(playButton, LinearLayout.LayoutParams(-1, dp(44)))
        positionBar = SeekBar(this).apply {
            max = 1000
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, value: Int, fromUser: Boolean) = Unit
                override fun onStartTrackingTouch(s: SeekBar?) = Unit
                override fun onStopTrackingTouch(s: SeekBar?) {
                    val d = mixer?.duration ?: 0L
                    if (d > 0) mixer?.seekTo(d * (s?.progress ?: 0) / 1000L)
                }
            })
        }
        content.addView(positionBar)
        content.addView(TextView(this).apply {
            text = "Режим «Без вокалу» вимикає голос і залишає всі інструментальні доріжки."
            textSize = 10f; setTextColor(0xFF9CB9CA.toInt()); setPadding(0, dp(6), 0, dp(12))
        })
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    private fun section(textValue: String) = TextView(this).apply {
        text = textValue; textSize = 11f; typeface = android.graphics.Typeface.DEFAULT_BOLD
        setTextColor(0xFF83E9F2.toInt()); setPadding(0, dp(12), 0, dp(5))
    }
    private fun makeButton(title: String, action: () -> Unit) = Button(this).apply {
        text = title; textSize = 11f; isAllCaps = false; minHeight = dp(40)
        setPadding(dp(6), 0, dp(6), 0); setTextColor(0xFFEAF7FF.toInt())
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(12).toFloat(); setColor(0xFF142638.toInt()); setStroke(dp(1), 0xFF397C8F.toInt())
        }
        setOnTouchListener { view, event ->
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> view.animate().scaleX(0.96f).scaleY(0.96f).alpha(0.82f).setDuration(75L).start()
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> view.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(110L).start()
            }
            false
        }
        setOnClickListener { action() }
    }

    private fun chooseAudio() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "audio/*"
        }, PICK_AUDIO)
    }
    @Deprecated("Uses Android document picker for compatibility.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == PICK_OUTPUT_TREE && resultCode == Activity.RESULT_OK) {
            val tree = data?.data ?: return
            try {
                contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                exportPrefs.edit().putString("last_export_tree_uri", tree.toString()).apply()
                copySessionToTree(tree)
            } catch (e: Exception) {
                Toast.makeText(this, "Не вдалося відкрити вибрану папку: ${e.message}", Toast.LENGTH_LONG).show()
            }
            return
        }
        if (requestCode == SAVE_STEM && resultCode == Activity.RESULT_OK) {
            data?.data?.let { exportStem(it) }
            return
        }
        if (requestCode == PICK_AUDIO && resultCode == Activity.RESULT_OK) {
            val uri = data?.data ?: return
            sourceUri = uri
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
            sourceName = try {
                contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else "Обрана пісня"
                } ?: "Обрана пісня"
            } catch (_: Exception) { "Обрана пісня" }
            fileLabel?.text = sourceName
        }
    }

    private fun startSeparation() {
        val uri = sourceUri ?: run { Toast.makeText(this, "Спочатку оберіть пісню", Toast.LENGTH_SHORT).show(); return }
        if (Build.VERSION.SDK_INT < 29 || Build.SUPPORTED_ABIS.none { it == "arm64-v8a" }) return
        startButton?.isEnabled = false
        progressStartedAt = android.os.SystemClock.elapsedRealtime()
        lastProgressFraction = 0f
        setProgress(0.01f, "Підготовка…")
        worker.execute {
            try {
                val model = File(File(filesDir, "models"), "5c90dfd2.safetensors")
                model.parentFile?.mkdirs()
                if (!model.exists() || !verifyModel(model, MODEL_SHA, 50_000_000L)) downloadModel(model, MODEL_URL, MODEL_SHA, 50_000_000L) {
                    setProgress(0.02f + it * 0.18f, "Завантаження моделі: " + (it * 100).toInt() + "%")
                }
                setProgress(0.22f, "Завантаження нейромережі…")
                nativeEngineTouched = true
                NativeEngine.loadModel(model.absolutePath)
                val engineInfo = NativeEngine.computeInfo(true)
                val safeName = sourceName.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9А-Яа-я_-]"), "_").take(36)
                val output = File(File(filesDir, "separated"), safeName + "_" + System.currentTimeMillis())
                output.mkdirs()
                lastOutputDir = output
                val raw = File(cacheDir, "stem_input.f32")
                val prepared = File(cacheDir, "stem_prepared.f32")
                val format = decodeAudio(uri, raw) { setProgress(0.25f + it * 0.20f, "Декодування: " + (it * 100).toInt() + "%") }
                NativeEngine.prepareInput(raw.absolutePath, format.first, format.second, prepared.absolutePath,
                    NativeEngine.ProgressListener { f, stage -> setProgress(0.46f + f * 0.16f, "Підготовка: " + stage); true })
                raw.delete()
                NativeEngine.separate(prepared.absolutePath, output.absolutePath, STEMS.toSet(), 1, 0, true,
                    NativeEngine.ProgressListener { f, stage -> setProgress(0.63f + f * 0.16f, "Основне розділення: " + stage); true })

                // Experimental A/B pass: preserve the stock guitar.wav as A,
                // then run only the guitar stem through the specialist checkpoint.
                var candidateMessage = "Спеціалізований варіант гітари B не створено."
                val specialistModel = File(model.parentFile, "guitar_htdemucs_6s.safetensors")
                try {
                    if (!verifyModel(specialistModel, SPECIALIST_MODEL_SHA, 100_000_000L)) {
                        downloadModel(specialistModel, SPECIALIST_MODEL_URL, SPECIALIST_MODEL_SHA, 100_000_000L) {
                            setProgress(0.80f + it * 0.04f, "Завантаження спеціалізованої моделі: " + (it * 100).toInt() + "%")
                        }
                    }
                    setProgress(0.845f, "Заміна моделі для тесту гітари…")
                    NativeEngine.loadModel(specialistModel.absolutePath)
                    val candidateDir = File(cacheDir, "guitar_specialist_" + System.currentTimeMillis())
                    candidateDir.mkdirs()
                    NativeEngine.separate(prepared.absolutePath, candidateDir.absolutePath, setOf("guitar"), 1, 0, true,
                        NativeEngine.ProgressListener { f, stage -> setProgress(0.85f + f * 0.14f, "Спеціалізована гітара: " + stage); true })
                    val candidate = File(candidateDir, "guitar.wav")
                    if (!candidate.isFile || candidate.length() <= 44L) throw IOException("Спеціалізована модель не створила гітарну доріжку.")
                    candidate.copyTo(File(output, "guitar_alt.wav"), overwrite = true)
                    candidateMessage = "Створено варіант B окремою гітарною HTDemucs 6s моделлю."
                    candidateDir.deleteRecursively()
                } catch (candidateError: Exception) {
                    candidateMessage = "Варіант B не створено: " + (candidateError.message ?: "помилка")
                } finally {
                    // Restore the stock model for all subsequent operations and as a safe fallback.
                    try {
                        NativeEngine.loadModel(model.absolutePath)
                    } catch (restoreError: Exception) {
                        candidateMessage += " Не вдалося відновити стандартну модель: " +
                            (restoreError.message ?: "помилка")
                    }
                }
                prepared.delete()
                if (STEMS.any { !File(output, it + ".wav").exists() }) throw IOException("Створено не всі доріжки.")
                val stemDiagnostics = try {
                    analyzeSeparatedStems(output)
                } catch (diagnosticError: Exception) {
                    "Діагностика WAV не завершилась: ${diagnosticError.message ?: "невідома помилка"}"
                }
                handler.post {
                    try {
                        createPlayers(output)
                        setProgress(1f, "Готово • " + engineInfo)
                        status?.text = "Доріжки створені Demucs. " + candidateMessage +
                            "\nПіковий рівень / RMS / кліпінг основних WAV-доріжок:\n" + stemDiagnostics +
                            "\n\nПорівняйте гітару A («ОКРЕМО») зі стандартної моделі та B («СПЕЦ. МОДЕЛЬ») з окремої guitar-specialist HTDemucs 6s. Результати не змішуються."
                    } catch (e: Exception) {
                        status?.text = "Доріжки збережено, але мікшер не запустився: " + (e.message ?: "помилка")
                    }
                    startButton?.isEnabled = true
                }
            } catch (e: Throwable) {
                handler.post {
                    status?.text = "Помилка: " + (e.message ?: "не вдалося обробити файл")
                    startButton?.isEnabled = true
                    Toast.makeText(this, "Не вдалося розділити пісню", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun setProgress(value: Float, label: String) {
        val requested = value.coerceIn(0f, 1f)
        handler.post {
            // Native callbacks and decoding callbacks may arrive close together.
            // Keep the visible progress monotonic so it never jumps backwards.
            val fraction = maxOf(lastProgressFraction, requested)
            lastProgressFraction = fraction
            progress?.progress = (fraction * 1000).toInt()
            val percent = (fraction * 100).toInt()
            val elapsed = if (progressStartedAt > 0L)
                (android.os.SystemClock.elapsedRealtime() - progressStartedAt).coerceAtLeast(0L) else 0L

            progressLabel?.text = if (fraction >= 0.999f) {
                "Виконано 100% • загальний час: ${formatDuration(elapsed)}"
            } else {
                // ETA is based on total weighted progress, not the duration of
                // the current phase. It is intentionally hidden until the estimate
                // has enough elapsed data to be useful.
                val remaining = if (fraction >= 0.05f && elapsed >= 1500L)
                    (elapsed.toDouble() * (1.0 - fraction) / fraction).toLong().coerceAtLeast(0L)
                else -1L
                val eta = if (remaining >= 0L)
                    " • залишилося приблизно ${formatDuration(remaining)}"
                else
                    " • обчислюємо час…"
                "$label • виконано $percent%$eta"
            }
        }
    }

    private fun formatDuration(milliseconds: Long): String {
        val totalSeconds = (milliseconds / 1000L).coerceAtLeast(0L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L)
            String.format(java.util.Locale.getDefault(), "%d:%02d:%02d", hours, minutes, seconds)
        else
            String.format(java.util.Locale.getDefault(), "%02d:%02d", minutes, seconds)
    }

    private data class QuickExportMode(
        val title: String,
        val fileName: String,
        val gains: IntArray,
    )

    private fun quickExportModes() = listOf(
        QuickExportMode("Лише вокал", "Vocal", intArrayOf(0, 0, 0, 100, 0, 0)),
        QuickExportMode("Лише гітара", "Guitar", intArrayOf(0, 0, 0, 0, 100, 0)),
        QuickExportMode("Лише ударні", "Drums", intArrayOf(100, 0, 0, 0, 0, 0)),
        QuickExportMode("Без вокалу", "Instrumental", intArrayOf(100, 100, 100, 0, 100, 100))
    )

    private var pendingQuickExportTemp: File? = null

    private fun chooseStemToExport() {
        val session = lastOutputDir?.takeIf { it.isDirectory }
        val stems = session?.let { dir -> STEMS.map { File(dir, "$it.wav") } }
        if (session == null || stems == null || stems.any { !it.isFile }) {
            Toast.makeText(this, "Спочатку розділіть пісню — готові доріжки з’являться тут.", Toast.LENGTH_LONG).show()
            return
        }
        val modes = quickExportModes()
        AlertDialog.Builder(this).setTitle("Оберіть швидкий варіант")
            .setItems(modes.map { it.title }.toTypedArray()) { _, which ->
                val mode = modes[which]
                worker.execute {
                    val mixed = File(cacheDir, "quick_" + mode.fileName + "_" + System.currentTimeMillis() + ".wav")
                    try {
                        mixStemsToWav(stems, mode.gains, mixed)
                        handler.post {
                            pendingQuickExportTemp = mixed
                            chooseExportFormat(mixed)
                        }
                    } catch (e: Exception) {
                        mixed.delete()
                        handler.post {
                            Toast.makeText(this, "Не вдалося підготувати мікс: " + (e.message ?: "помилка"), Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }.setNegativeButton("Скасувати", null).show()
    }

    // Mixes aligned six-stem PCM files without modifying the original stems.
    private fun mixStemsToWav(files: List<File>, gains: IntArray, output: File) {
        if (files.size != 6 || gains.size != 6) throw IOException("Неповний набір доріжок.")
        val inputs = files.map { RandomAccessFile(it, "r") }
        try {
            val dataSizes = LongArray(6)
            var sampleRate = 0
            inputs.forEachIndexed { index, input ->
                val header = ByteArray(44)
                input.seek(0)
                input.readFully(header)
                val h = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
                if (String(header, 0, 4, Charsets.US_ASCII) != "RIFF" ||
                    String(header, 8, 4, Charsets.US_ASCII) != "WAVE" ||
                    h.getShort(20).toInt() != 1 || h.getShort(22).toInt() != 2 ||
                    h.getShort(34).toInt() != 16 || String(header, 36, 4, Charsets.US_ASCII) != "data") {
                    throw IOException("Підтримується лише стерео WAV PCM 16-bit.")
                }
                val rate = h.getInt(24)
                if (index == 0) sampleRate = rate
                if (rate != sampleRate) throw IOException("Частоти дискретизації доріжок не збігаються.")
                dataSizes[index] = h.getInt(40).toLong() and 0xffffffffL
                input.seek(44)
            }
            val bytes = dataSizes.minOrNull() ?: throw IOException("Немає аудіоданих.")
            val alignedBytes = bytes - bytes % 4L
            if (alignedBytes <= 0L || alignedBytes > 0xffffffffL - 36L)
                throw IOException("Некоректна тривалість аудіо.")
            // Scan the selected mix first. If summed stems exceed PCM16 range,
            // attenuate the complete mix uniformly instead of hard-clipping peaks.
            val scanBuffers = Array(6) { ByteArray(16 * 1024) }
            var scanRemaining = alignedBytes
            var peak = 0f
            while (scanRemaining > 0L) {
                val count = minOf(scanBuffers[0].size.toLong(), scanRemaining).toInt().let { it - it % 4 }
                for (i in inputs.indices) inputs[i].readFully(scanBuffers[i], 0, count)
                var p = 0
                while (p < count) {
                    var value = 0f
                    for (i in inputs.indices) {
                        if (gains[i] == 0) continue
                        val sample = ((scanBuffers[i][p].toInt() and 255) or
                            (scanBuffers[i][p + 1].toInt() shl 8)).toShort().toInt()
                        value += sample * gains[i] / 100f
                    }
                    peak = maxOf(peak, kotlin.math.abs(value))
                    p += 2
                }
                scanRemaining -= count
            }
            inputs.forEach { it.seek(44L) }
            val mixGain = if (peak > 32700f) 32700f / peak else 1f

            output.outputStream().buffered().use { out ->
                val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
                header.put("RIFF".toByteArray(Charsets.US_ASCII))
                header.putInt((36L + alignedBytes).toInt())
                header.put("WAVEfmt ".toByteArray(Charsets.US_ASCII))
                header.putInt(16); header.putShort(1); header.putShort(2)
                header.putInt(sampleRate); header.putInt(sampleRate * 4)
                header.putShort(4); header.putShort(16)
                header.put("data".toByteArray(Charsets.US_ASCII)); header.putInt(alignedBytes.toInt())
                out.write(header.array())
                val chunkBytes = 16 * 1024
                val buffers = Array(6) { ByteArray(chunkBytes) }
                val result = ByteArray(chunkBytes)
                var remaining = alignedBytes
                while (remaining > 0L) {
                    val count = minOf(chunkBytes.toLong(), remaining).toInt().let { it - it % 4 }
                    for (i in inputs.indices) inputs[i].readFully(buffers[i], 0, count)
                    var p = 0
                    while (p < count) {
                        var value = 0f
                        for (i in inputs.indices) {
                            if (gains[i] == 0) continue
                            val sample = ((buffers[i][p].toInt() and 255) or (buffers[i][p + 1].toInt() shl 8)).toShort().toInt()
                            value += sample * gains[i] / 100f
                        }
                        val clipped = (value * mixGain).coerceIn(-32768f, 32767f).toInt().toShort().toInt()
                        result[p] = clipped.toByte()
                        result[p + 1] = (clipped shr 8).toByte()
                        p += 2
                    }
                    out.write(result, 0, count)
                    remaining -= count
                }
            }
        } finally {
            inputs.forEach { try { it.close() } catch (_: Exception) { } }
        }
    }

    private fun chooseExportFormat(file: File) {
        AlertDialog.Builder(this).setTitle("Формат збереження")
            .setItems(arrayOf(
                "WAV — без втрати якості",
                "M4A (AAC) — із вибором бітрейту",
                "MP3 — 320 кбіт/с (найвища якість)"
            )) { _, which ->
                when (which) {
                    0 -> {
                        pendingExportFormat = "wav"
                        chooseExportSampleRate(file)
                    }
                    1 -> {
                        val rates = intArrayOf(128_000, 192_000, 256_000, 320_000)
                        AlertDialog.Builder(this).setTitle("Бітрейт AAC")
                            .setItems(arrayOf("128 кбіт/с", "192 кбіт/с", "256 кбіт/с", "320 кбіт/с")) { _, rateIndex ->
                                pendingAacBitrate = rates[rateIndex]
                                pendingExportFormat = "aac"
                                chooseExportSampleRate(file)
                            }.setNegativeButton("Назад", null).show()
                    }
                    2 -> {
                        pendingExportFormat = "mp3"
                        chooseExportSampleRate(file)
                    }
                }
            }.setNegativeButton("Скасувати", null).show()
    }

    private fun chooseExportSampleRate(file: File) {
        AlertDialog.Builder(this).setTitle("Частота дискретизації")
            .setItems(arrayOf("44,1 кГц — стандартна якість", "48 кГц — висока частота")) { _, index ->
                pendingSampleRate = if (index == 0) 44100 else 48000
                when (pendingExportFormat) {
                    "aac" -> startStemExport(file, "audio/mp4", ".m4a")
                    "mp3" -> startStemExport(file, "audio/mpeg", ".mp3")
                    else -> startStemExport(file, "audio/wav", ".wav")
                }
            }.setNegativeButton("Скасувати", null).show()
    }

    private fun showOutputFolder() {
        val sessions = File(filesDir, "separated").listFiles()
            ?.filter { it.isDirectory && (it.listFiles()?.any { f -> f.extension.equals("wav", true) } == true) }
            ?.sortedByDescending { it.lastModified() } ?: emptyList()
        if (sessions.isEmpty()) {
            Toast.makeText(this, "Папка поки порожня. Спочатку розділіть пісню.", Toast.LENGTH_LONG).show()
            return
        }
        val latest = lastOutputDir?.takeIf { it.exists() } ?: sessions.first()
        AlertDialog.Builder(this)
            .setTitle("Експорт папки з доріжками")
            .setMessage("Оберіть папку на телефоні. Усі WAV-доріжки буде скопійовано туди без стиснення.")
            .setPositiveButton("Обрати папку") { _, _ ->
                pendingFolderExportDir = latest
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                    savedExportTree()?.let { putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, it) }
                }, PICK_OUTPUT_TREE)
            }
            .setNeutralButton("Показати доріжки") { _, _ ->
                val stems = latest.listFiles()?.filter { it.isFile && it.extension.equals("wav", true) }?.sortedBy { it.name } ?: emptyList()
                AlertDialog.Builder(this).setTitle(latest.name)
                    .setItems(stems.map { it.name }.toTypedArray()) { _, index -> chooseExportFormat(stems[index]) }
                    .setNegativeButton("Закрити", null).show()
            }
            .setNegativeButton("Скасувати", null).show()
    }

    private fun copySessionToTree(treeUri: Uri) {
        val session = (pendingFolderExportDir ?: lastOutputDir)?.takeIf { it.exists() }
            ?: throw IOException("Немає готової папки з результатами.")
        val files = session.listFiles()?.filter { it.isFile && it.extension.equals("wav", true) } ?: emptyList()
        if (files.isEmpty()) throw IOException("У папці немає WAV-доріжок.")
        val parent = androidx.documentfile.provider.DocumentFile.fromTreeUri(this, treeUri)
            ?: throw IOException("Не вдалося отримати доступ до папки.")
        var copied = 0
        files.forEach { source ->
            val target = parent.findFile(source.name) ?: parent.createFile("audio/wav", source.name)
                ?: throw IOException("Не вдалося створити ${source.name}")
            contentResolver.openOutputStream(target.uri, "w")?.use { output ->
                source.inputStream().buffered().use { input -> input.copyTo(output) }
            } ?: throw IOException("Не вдалося записати ${source.name}")
            copied++
        }
        Toast.makeText(this, "Скопійовано доріжок: $copied", Toast.LENGTH_LONG).show()
        status?.text = "Результати скопійовано до вибраної папки телефону."
        pendingFolderExportDir = null
    }

    private fun startStemExport(file: File, mime: String, extension: String) {
        pendingExportFile = file
        val title = file.nameWithoutExtension + extension
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mime
            putExtra(Intent.EXTRA_TITLE, title)
            savedExportTree()?.let { putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, it) }
        }, SAVE_STEM)
    }

    private fun exportStem(destination: Uri) {
        val source = pendingExportFile?.takeIf { it.isFile && it.length() > 44L } ?: run {
            Toast.makeText(this, "Немає готового файлу для збереження.", Toast.LENGTH_LONG).show()
            return
        }
        val format = pendingExportFormat
        val bitrate = pendingAacBitrate
        val targetRate = pendingSampleRate
        // Detach the temporary quick-mix file from shared UI state before the worker starts.
        val quickTemp = pendingQuickExportTemp
        pendingQuickExportTemp = null

        worker.execute {
            val converted = File.createTempFile("stem-rate-", ".wav", cacheDir).apply { delete() }
            val encoded = File.createTempFile("stem-aac-", ".m4a", cacheDir).apply { delete() }
            val encodedMp3 = File.createTempFile("stem-mp3-", ".mp3", cacheDir).apply { delete() }
            var stage = "підготовка аудіо"
            try {
                val sourceRate = readWavSampleRate(source)
                val exportSource = if (sourceRate != targetRate) {
                    stage = "перетворення частоти $sourceRate → $targetRate Гц"
                    resampleWavPcm16Stereo(source, converted, targetRate)
                    converted
                } else source

                when (format) {
                    "aac" -> {
                        stage = "кодування M4A/AAC"
                        encodeWavToAac(exportSource, encoded, bitrate)
                        stage = "запис M4A у вибране місце"
                        copyFileToDocument(encoded, destination)
                    }
                    "mp3" -> {
                        stage = "кодування MP3 LAME 320 кбіт/с"
                        LameMp3Encoder.encodeWavToMp3(exportSource, encodedMp3, 320)
                        stage = "запис MP3 у вибране місце"
                        copyFileToDocument(encodedMp3, destination)
                    }
                    else -> {
                        stage = "запис WAV у вибране місце"
                        copyFileToDocument(exportSource, destination)
                    }
                }

                handler.post {
                    val rateLabel = if (targetRate == 48000) "48 кГц" else "44,1 кГц"
                    val formatLabel = when (format) {
                        "aac" -> "M4A/AAC"
                        "mp3" -> "MP3 320 кбіт/с"
                        else -> "WAV"
                    }
                    Toast.makeText(this, "Збережено • $rateLabel • $formatLabel", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                val reason = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
                handler.post {
                    Toast.makeText(this, "Збій на етапі «$stage»: $reason", Toast.LENGTH_LONG).show()
                }
            } finally {
                converted.delete()
                encoded.delete()
                encodedMp3.delete()
                quickTemp?.delete()
                pendingExportFile = null
            }
        }
    }

    private fun copyFileToDocument(source: File, destination: Uri) {
        if (!source.isFile || source.length() <= 0L)
            throw IOException("Вихідний аудіофайл порожній або відсутній.")
        var copied = 0L
        val output = contentResolver.openOutputStream(destination, "wt")
            ?: throw IOException("Android не відкрив вибраний файл. Спробуйте іншу папку.")
        output.buffered().use { target ->
            source.inputStream().buffered().use { input ->
                copied = input.copyTo(target, 64 * 1024)
            }
            target.flush()
        }
        if (copied != source.length())
            throw IOException("Записано $copied із ${source.length()} байтів. Файл збережено не повністю.")
    }

    private fun readWavSampleRate(file: File): Int {
        RandomAccessFile(file, "r").use { input ->
            val header = ByteArray(44)
            input.readFully(header)
            val h = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            if (String(header, 0, 4, Charsets.US_ASCII) != "RIFF" ||
                String(header, 8, 4, Charsets.US_ASCII) != "WAVE" ||
                h.getShort(20).toInt() != 1 || h.getShort(22).toInt() != 2 ||
                h.getShort(34).toInt() != 16 || String(header, 36, 4, Charsets.US_ASCII) != "data")
                throw IOException("Підтримується лише стерео WAV PCM 16-bit.")
            return h.getInt(24).also { if (it <= 0) throw IOException("Некоректна частота дискретизації.") }
        }
    }

    // Streaming 8-tap windowed-sinc resampler. It keeps only a small PCM ring
    // buffer in memory and writes a valid WAV header for the new sample rate.
    private fun resampleWavPcm16Stereo(source: File, destination: File, targetRate: Int) {
        if (targetRate != 44100 && targetRate != 48000) throw IOException("Непідтримувана частота дискретизації.")
        RandomAccessFile(source, "r").use { input ->
            val header = ByteArray(44)
            input.readFully(header)
            val h = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            if (String(header, 0, 4, Charsets.US_ASCII) != "RIFF" ||
                String(header, 8, 4, Charsets.US_ASCII) != "WAVE" ||
                h.getShort(20).toInt() != 1 || h.getShort(22).toInt() != 2 ||
                h.getShort(34).toInt() != 16 || String(header, 36, 4, Charsets.US_ASCII) != "data")
                throw IOException("Підтримується лише стерео WAV PCM 16-bit.")
            val sourceRate = h.getInt(24)
            val dataBytes = h.getInt(40).toLong() and 0xffffffffL
            val sourceFrames = dataBytes / 4L
            if (sourceRate <= 0 || sourceFrames <= 0L) throw IOException("WAV не містить аудіоданих.")
            val outputFrames = kotlin.math.round(sourceFrames.toDouble() * targetRate / sourceRate).toLong()
            val outputBytes = outputFrames * 4L
            if (outputBytes > 0xffffffffL - 36L) throw IOException("Файл завеликий для WAV.")
            val outHeader = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray(Charsets.US_ASCII)); putInt((36L + outputBytes).toInt())
                put("WAVEfmt ".toByteArray(Charsets.US_ASCII)); putInt(16); putShort(1); putShort(2)
                putInt(targetRate); putInt(targetRate * 4); putShort(4); putShort(16)
                put("data".toByteArray(Charsets.US_ASCII)); putInt(outputBytes.toInt())
            }.array()
            val cutoff = minOf(1.0, targetRate.toDouble() / sourceRate) * 0.94
            val phases = 256
            val coefficients = Array(phases) { phase ->
                val fraction = phase.toDouble() / phases
                DoubleArray(8).also { coeff ->
                    var sum = 0.0
                    for (tap in 0 until 8) {
                        val x = tap - 3.0 - fraction
                        val ax = kotlin.math.abs(x)
                        val window = if (ax >= 4.0) 0.0 else
                            0.42 + 0.5 * kotlin.math.cos(Math.PI * x / 4.0) +
                                0.08 * kotlin.math.cos(2.0 * Math.PI * x / 4.0)
                        val z = cutoff * x
                        val sinc = if (kotlin.math.abs(z) < 1e-9) 1.0 else kotlin.math.sin(Math.PI * z) / (Math.PI * z)
                        coeff[tap] = cutoff * sinc * window
                        sum += coeff[tap]
                    }
                    if (kotlin.math.abs(sum) > 1e-12) for (i in coeff.indices) coeff[i] /= sum
                }
            }
            val left = ShortArray(16)
            val right = ShortArray(16)
            var loadedThrough = -1L
            val outputBuffer = ByteArray(32 * 1024)
            var outputPosition = 0
            FileOutputStream(destination).buffered().use { out ->
                out.write(outHeader)
                fun loadUntil(frame: Long) {
                    while (loadedThrough < frame && loadedThrough + 1L < sourceFrames) {
                        val next = loadedThrough + 1L
                        val lo = input.readUnsignedByte() or (input.readUnsignedByte() shl 8)
                        val ro = input.readUnsignedByte() or (input.readUnsignedByte() shl 8)
                        left[(next % 16L).toInt()] = lo.toShort()
                        right[(next % 16L).toInt()] = ro.toShort()
                        loadedThrough = next
                    }
                }
                fun writeSample(value: Int) {
                    outputBuffer[outputPosition++] = value.toByte()
                    outputBuffer[outputPosition++] = (value shr 8).toByte()
                    if (outputPosition >= outputBuffer.size - 4) { out.write(outputBuffer, 0, outputPosition); outputPosition = 0 }
                }
                for (frame in 0 until outputFrames) {
                    val position = frame.toDouble() * sourceRate / targetRate
                    val center = kotlin.math.floor(position).toLong()
                    loadUntil(center + 4L)
                    val phase = (((position - center) * phases).toInt()).coerceIn(0, phases - 1)
                    var l = 0.0
                    var r = 0.0
                    for (tap in 0 until 8) {
                        val index = center + tap - 3L
                        if (index < 0L || index >= sourceFrames || loadedThrough - index >= 16L) continue
                        val slot = (index % 16L).toInt()
                        val weight = coefficients[phase][tap]
                        l += left[slot].toInt() * weight
                        r += right[slot].toInt() * weight
                    }
                    writeSample(l.toInt().coerceIn(-32768, 32767))
                    writeSample(r.toInt().coerceIn(-32768, 32767))
                }
                if (outputPosition > 0) out.write(outputBuffer, 0, outputPosition)
            }
        }
    }

    // Encode the WAV PCM payload to AAC; the original WAV remains untouched.
    private fun encodeWavToAac(wav: File, output: File, bitrate: Int) {
        val input = RandomAccessFile(wav, "r")
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        try {
            val header = ByteArray(44)
            input.readFully(header)
            val h = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            if (String(header, 0, 4, Charsets.US_ASCII) != "RIFF" ||
                String(header, 8, 4, Charsets.US_ASCII) != "WAVE" ||
                h.getShort(20).toInt() != 1 || h.getShort(22).toInt() != 2 ||
                h.getShort(34).toInt() != 16) {
                throw IOException("Очікувався WAV PCM 16-bit stereo.")
            }
            val sampleRate = h.getInt(24)
            if (sampleRate != 44100 && sampleRate != 48000) throw IOException("AAC підтримує 44,1 або 48 кГц.")
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 2).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            }
            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
            muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var track = -1
            var muxerStarted = false
            var inputDone = false
            var outputDone = false
            var queuedBytes = 0L
            val info = MediaCodec.BufferInfo()
            val pcm = ByteArray(8192)
            while (!outputDone) {
                if (!inputDone) {
                    val ix = encoder.dequeueInputBuffer(10_000)
                    if (ix >= 0) {
                        val buffer = encoder.getInputBuffer(ix) ?: throw IOException("Немає вхідного буфера AAC.")
                        buffer.clear()
                        val count = input.read(pcm, 0, minOf(buffer.remaining(), pcm.size))
                        if (count <= 0) {
                            val pts = queuedBytes * 1_000_000L / (sampleRate.toLong() * 2L * 2L)
                            encoder.queueInputBuffer(ix, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            buffer.put(pcm, 0, count)
                            val pts = queuedBytes * 1_000_000L / (sampleRate.toLong() * 2L * 2L)
                            encoder.queueInputBuffer(ix, 0, count, pts, 0)
                            queuedBytes += count
                        }
                    }
                }
                val ox = encoder.dequeueOutputBuffer(info, 10_000)
                when {
                    ox == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        if (muxerStarted) throw IOException("Неочікувано змінився формат AAC.")
                        track = muxer.addTrack(encoder.outputFormat)
                        muxer.start()
                        muxerStarted = true
                    }
                    ox >= 0 -> {
                        val encoded = encoder.getOutputBuffer(ox) ?: throw IOException("Порожній AAC-буфер.")
                        if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                            if (!muxerStarted) throw IOException("AAC-muxer не готовий.")
                            encoded.position(info.offset)
                            encoded.limit(info.offset + info.size)
                            muxer.writeSampleData(track, encoded, info)
                        }
                        encoder.releaseOutputBuffer(ox, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
            if (!muxerStarted || output.length() == 0L) throw IOException("Не вдалося створити AAC-файл.")
        } finally {
            try { encoder?.stop() } catch (_: Exception) { }
            try { encoder?.release() } catch (_: Exception) { }
            try { muxer?.stop() } catch (_: Exception) { }
            try { muxer?.release() } catch (_: Exception) { }
            input.close()
        }
    }

    private fun verifyModel(file: File, expectedSha: String, minimumBytes: Long): Boolean {
        if (!file.exists() || file.length() < minimumBytes) return false
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val b = ByteArray(65536)
            while (true) { val n = input.read(b); if (n < 0) break; md.update(b, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) } == expectedSha
    }
    private fun downloadModel(
        file: File,
        url: String,
        expectedSha: String,
        minimumBytes: Long,
        onProgress: (Float) -> Unit,
    ) {
        val temp = File(file.parentFile, file.name + ".part")
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 20000; conn.readTimeout = 60000; conn.instanceFollowRedirects = true
        try {
            conn.connect()
            if (conn.responseCode !in 200..299) throw IOException("Сервер моделі відповів кодом ${conn.responseCode}.")
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: minimumBytes
            val md = MessageDigest.getInstance("SHA-256")
            var received = 0L
            BufferedInputStream(conn.inputStream).use { input ->
                FileOutputStream(temp).use { output ->
                    val b = ByteArray(65536)
                    while (true) {
                        val n = input.read(b); if (n < 0) break
                        output.write(b, 0, n); md.update(b, 0, n); received += n
                        onProgress((received.toFloat() / total).coerceIn(0f, 1f))
                    }
                    output.fd.sync()
                }
            }
            if (received < minimumBytes) throw IOException("Файл моделі неповний.")
            if (md.digest().joinToString("") { "%02x".format(it) } != expectedSha)
                throw IOException("Перевірку SHA-256 моделі не пройдено.")
            if (file.exists()) file.delete()
            if (!temp.renameTo(file)) throw IOException("Не вдалося зберегти модель.")
        } catch (e: Exception) {
            temp.delete()
            throw e
        } finally { conn.disconnect() }
    }

    private fun decodeAudio(uri: Uri, output: File, onProgress: (Float) -> Unit): Pair<Int, Int> {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        val stream = FileOutputStream(output)
        val floats = ByteBuffer.allocate(65536).order(ByteOrder.LITTLE_ENDIAN)
        fun flush() { val n = floats.position(); if (n > 0) { stream.write(floats.array(), 0, n); floats.clear() } }
        fun put(v: Float) { if (floats.remaining() < 4) flush(); floats.putFloat(if (v.isFinite()) v else 0f) }
        try {
            extractor.setDataSource(this, uri, null)
            var track = -1
            var fmt: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                if ((f.getString(MediaFormat.KEY_MIME) ?: "").startsWith("audio/")) { track = i; fmt = f; break }
            }
            if (track < 0 || fmt == null) throw IOException("Аудіодоріжку не знайдено.")
            extractor.selectTrack(track)
            val duration = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L
            val activeDecoder = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            decoder = activeDecoder
            activeDecoder.configure(fmt, null, null, 0); activeDecoder.start()
            var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var encoding = AudioFormat.ENCODING_PCM_16BIT
            var inputDone = false; var outputDone = false
            val info = MediaCodec.BufferInfo()
            while (!outputDone) {
                if (!inputDone) {
                    val ix = activeDecoder.dequeueInputBuffer(10000)
                    if (ix >= 0) {
                        val ib = activeDecoder.getInputBuffer(ix) ?: throw IOException("Немає вхідного буфера.")
                        ib.clear()
                        val size = extractor.readSampleData(ib, 0)
                        if (size < 0) { activeDecoder.queueInputBuffer(ix, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                        else {
                            val time = extractor.sampleTime
                            activeDecoder.queueInputBuffer(ix, 0, size, time, 0); extractor.advance()
                            if (duration > 0) onProgress((time.toFloat() / duration).coerceIn(0f, 1f))
                        }
                    }
                }
                val ox = activeDecoder.dequeueOutputBuffer(info, 10000)
                if (ox == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = activeDecoder.outputFormat
                    rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    encoding = if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) f.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                } else if (ox >= 0) {
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        val data = activeDecoder.getOutputBuffer(ox) ?: throw IOException("Порожній PCM-буфер.")
                        val pcm = data.duplicate().order(ByteOrder.LITTLE_ENDIAN)
                        pcm.position(info.offset); pcm.limit(info.offset + info.size)
                        when (encoding) {
                            AudioFormat.ENCODING_PCM_FLOAT -> while (pcm.remaining() >= 4) put(pcm.float)
                            AudioFormat.ENCODING_PCM_16BIT -> while (pcm.remaining() >= 2) put(pcm.short / 32768f)
                            AudioFormat.ENCODING_PCM_8BIT -> while (pcm.hasRemaining()) put(((pcm.get().toInt() and 255) - 128) / 128f)
                            else -> throw IOException("Формат PCM не підтримується: " + encoding)
                        }
                    }
                    activeDecoder.releaseOutputBuffer(ox, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                }
            }
            flush(); stream.fd.sync(); onProgress(1f)
            return Pair(rate, channels)
        } finally {
            try { decoder?.stop() } catch (_: Exception) { }
            try { decoder?.release() } catch (_: Exception) { }
            extractor.release(); stream.close()
        }
    }

    // Writes a 44.1 kHz stereo float32 prepared file with known leading silence.
    private fun createShiftedPreparedInput(source: File, destination: File, shiftSamples: Int) {
        if (shiftSamples <= 0) throw IOException("Некоректне зміщення гітари.")
        val zeroBytes = ByteArray(64 * 1024)
        val silenceBytes = shiftSamples.toLong() * 2L * 4L
        source.inputStream().buffered().use { input ->
            FileOutputStream(destination).buffered().use { output ->
                var remaining = silenceBytes
                while (remaining > 0L) {
                    val count = minOf(zeroBytes.size.toLong(), remaining).toInt()
                    output.write(zeroBytes, 0, count)
                    remaining -= count
                }
                val buffer = ByteArray(256 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                }
            }
        }
    }

    // Trim the known leading silence from the shifted inference without mixing predictions.
    private fun trimWavPrefix(source: File, destination: File, shiftSamples: Int) {
        if (!source.isFile || shiftSamples <= 0) throw IOException("Некоректна тестова гітарна доріжка.")
        RandomAccessFile(source, "r").use { input ->
            val header = ByteArray(44)
            input.readFully(header)
            val h = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            if (String(header, 0, 4, Charsets.US_ASCII) != "RIFF" ||
                String(header, 8, 4, Charsets.US_ASCII) != "WAVE" ||
                h.getShort(20).toInt() != 1 || h.getShort(22).toInt() != 2 ||
                h.getShort(34).toInt() != 16 || h.getInt(24) != 44100 ||
                String(header, 36, 4, Charsets.US_ASCII) != "data") {
                throw IOException("Непідтримуваний формат тестової гітари.")
            }
            val dataBytes = minOf(h.getInt(40).toLong() and 0xffffffffL, input.length() - 44L)
            val trimBytes = shiftSamples.toLong() * 4L
            val remaining = dataBytes - trimBytes
            val aligned = remaining - remaining % 4L
            if (aligned <= 0L || aligned > 0xffffffffL - 36L) throw IOException("Некоректна довжина тестової гітари.")
            h.putInt(4, (36L + aligned).toInt())
            h.putInt(40, aligned.toInt())
            input.seek(44L + trimBytes)
            destination.outputStream().buffered().use { output ->
                output.write(header)
                val buffer = ByteArray(64 * 1024)
                var left = aligned
                while (left > 0L) {
                    val count = minOf(buffer.size.toLong(), left).toInt().let { it - it % 4 }
                    input.readFully(buffer, 0, count)
                    output.write(buffer, 0, count)
                    left -= count
                }
            }
        }
    }

    private fun analyzeSeparatedStems(directory: File): String {
        return STEMS.mapIndexed { index, stem ->
            val file = File(directory, "$stem.wav")
            RandomAccessFile(file, "r").use { input ->
                val header = ByteArray(44)
                input.readFully(header)
                val h = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
                if (String(header, 0, 4, Charsets.US_ASCII) != "RIFF" ||
                    String(header, 8, 4, Charsets.US_ASCII) != "WAVE" ||
                    h.getShort(20).toInt() != 1 || h.getShort(22).toInt() != 2 ||
                    h.getShort(34).toInt() != 16 || String(header, 36, 4, Charsets.US_ASCII) != "data") {
                    throw IOException("Непідтримуваний WAV: ${file.name}")
                }
                val dataBytes = (h.getInt(40).toLong() and 0xffffffffL)
                    .coerceAtMost((input.length() - 44L).coerceAtLeast(0L))
                val samples = dataBytes / 2L
                if (samples <= 0L) throw IOException("Порожня доріжка: ${file.name}")
                input.seek(44L)
                val buffer = ByteArray(16 * 1024)
                var remaining = samples * 2L
                var peak = 0L
                var clipped = 0L
                var sumSquares = 0.0
                while (remaining >= 2L) {
                    val count = minOf(buffer.size.toLong(), remaining).toInt().let { it - it % 2 }
                    input.readFully(buffer, 0, count)
                    var p = 0
                    while (p < count) {
                        val sample = ((buffer[p].toInt() and 255) or (buffer[p + 1].toInt() shl 8)).toShort().toInt()
                        val magnitude = kotlin.math.abs(sample.toLong())
                        if (magnitude > peak) peak = magnitude
                        if (magnitude >= 32760L) clipped++
                        val normalized = sample / 32768.0
                        sumSquares += normalized * normalized
                        p += 2
                    }
                    remaining -= count
                }
                val rms = kotlin.math.sqrt(sumSquares / samples.toDouble()).coerceAtLeast(1e-12)
                val peakDb = 20.0 * kotlin.math.log10((peak / 32768.0).coerceAtLeast(1e-12))
                val rmsDb = 20.0 * kotlin.math.log10(rms)
                val clipPercent = clipped * 100.0 / samples.toDouble()
                "${LABELS[index]}: peak ${String.format(java.util.Locale.US, "%.1f", peakDb)} dBFS, " +
                    "RMS ${String.format(java.util.Locale.US, "%.1f", rmsDb)} dBFS, " +
                    "біля межі PCM16: ${String.format(java.util.Locale.US, "%.3f", clipPercent)}%"
            }
        }.joinToString("\n")
    }

    private fun createPlayers(directory: File, useSpecialistGuitar: Boolean = false) {
        releasePlayers()
        soloPreviewIndex = null
        val files = STEMS.map { stem ->
            if (stem == "guitar" && useSpecialistGuitar) {
                File(directory, "guitar_alt.wav").takeIf { it.isFile && it.length() > 44L }
                    ?: throw IOException("Спеціалізована гітарна доріжка відсутня.")
            } else File(directory, "$stem.wav")
        }
        mixer = StemPcmMixer(files).also { m ->
            levels.forEachIndexed { index, value -> m.setVolume(index, value) }
        }
        playButton?.isEnabled = true
        positionBar?.progress = 0
        handler.removeCallbacks(ticker); handler.post(ticker)
    }
    private fun setMode(source: Int) {
        soloPreviewIndex = null
        for (i in levels.indices) {
            levels[i] = if (i == source) 100 else 0
            bars[i].progress = levels[i]
            mixer?.setVolume(i, levels[i])
        }
        pausePlayers()
    }
    private fun setInstrumental() {
        soloPreviewIndex = null
        for (i in levels.indices) {
            levels[i] = if (i == 3) 0 else 100
            bars[i].progress = levels[i]
            mixer?.setVolume(i, levels[i])
        }
        pausePlayers()
    }
    private fun setSpecialistGuitarMix() {
        val directory = lastOutputDir ?: run {
            Toast.makeText(this, "Спочатку розділіть пісню.", Toast.LENGTH_SHORT).show()
            return
        }
        val specialist = File(directory, "guitar_alt.wav")
        if (!specialist.isFile || specialist.length() <= 44L) {
            Toast.makeText(this, "Спеціалізована гітарна доріжка не створена. Перевірте результат розділення.", Toast.LENGTH_LONG).show()
            return
        }
        try {
            createPlayers(directory, useSpecialistGuitar = true)
            for (i in levels.indices) {
                levels[i] = if (i == 3) 0 else 100
                bars[i].progress = levels[i]
                mixer?.setVolume(i, levels[i])
            }
            pausePlayers()
            status?.text = "Мікш зі спеціалізованою гітарою B. Вокал вимкнений; ударні, бас, інші інструменти та клавішні залишені в мікші."
            Toast.makeText(this, "Спецгітара в мікші • вокал вимкнений", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            status?.text = "Не вдалося створити мікш зі спецгітарою: " + (e.message ?: "помилка")
            Toast.makeText(this, "Помилка мікшування спецгітари", Toast.LENGTH_LONG).show()
        }
    }
    private fun previewGuitarCandidate() {
        val candidate = lastOutputDir?.let { File(it, "guitar_alt.wav") }
        if (candidate == null || !candidate.isFile) {
            Toast.makeText(this, "Тестовий варіант B відсутній.", Toast.LENGTH_SHORT).show()
            return
        }
        pausePlayers()
        try {
            try { guitarCandidatePlayer?.stop() } catch (_: Exception) { }
            try { guitarCandidatePlayer?.release() } catch (_: Exception) { }
            val player = MediaPlayer()
            guitarCandidatePlayer = player
            player.setDataSource(candidate.absolutePath)
            player.setOnPreparedListener {
                it.start()
                status?.text = "Прослуховується гітара B — окрема спеціалізована HTDemucs 6s модель."
            }
            player.setOnCompletionListener {
                try { it.release() } catch (_: Exception) { }
                if (guitarCandidatePlayer === it) guitarCandidatePlayer = null
            }
            player.setOnErrorListener { mp, _, _ ->
                try { mp.release() } catch (_: Exception) { }
                if (guitarCandidatePlayer === mp) guitarCandidatePlayer = null
                status?.text = "Не вдалося відтворити тестову гітару B."
                true
            }
            player.prepareAsync()
        } catch (e: Exception) {
            try { guitarCandidatePlayer?.release() } catch (_: Exception) { }
            guitarCandidatePlayer = null
            status?.text = "Помилка відтворення гітари B: " + (e.message ?: "невідома помилка")
        }
    }

    private fun previewStem(index: Int) {
        try { guitarCandidatePlayer?.stop() } catch (_: Exception) { }
        try { guitarCandidatePlayer?.release() } catch (_: Exception) { }
        guitarCandidatePlayer = null
        val m = mixer ?: run {
            Toast.makeText(this, "Спочатку розділіть пісню.", Toast.LENGTH_SHORT).show()
            return
        }
        pausePlayers()
        soloPreviewIndex = index
        for (i in levels.indices) m.setVolume(i, if (i == index) levels[i] else 0)
        m.play()
        playButton?.text = "Ⅱ  ПАУЗА • " + LABELS[index].uppercase()
        status?.text = "Окремо відтворюється доріжка «${LABELS[index]}». Інші доріжки тимчасово вимкнені."
    }

    private fun togglePlayback() {
        try { guitarCandidatePlayer?.stop() } catch (_: Exception) { }
        try { guitarCandidatePlayer?.release() } catch (_: Exception) { }
        guitarCandidatePlayer = null
        val m = mixer ?: return
        if (m.isPlaying) {
            pausePlayers()
        } else {
            // The main playback button always returns to the complete user-configured mix.
            soloPreviewIndex = null
            levels.forEachIndexed { index, value -> m.setVolume(index, value) }
            m.play()
            playButton?.text = "Ⅱ  ПАУЗА • МІКШ"
            status?.text = "Відтворюється спільний мікш усіх доріжок."
        }
    }
    private fun pausePlayers() {
        mixer?.pause()
        try { guitarCandidatePlayer?.pause() } catch (_: Exception) { }
        try { guitarCandidatePlayer?.release() } catch (_: Exception) { }
        guitarCandidatePlayer = null
        playButton?.text = "▶  СЛУХАТИ МІКШ"
    }
    private fun releasePlayers() {
        try { mixer?.close() } catch (_: Exception) { }
        mixer = null
        try { guitarCandidatePlayer?.stop() } catch (_: Exception) { }
        try { guitarCandidatePlayer?.release() } catch (_: Exception) { }
        guitarCandidatePlayer = null
    }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    override fun onResume() { super.onResume(); handler.removeCallbacks(ticker); handler.post(ticker) }
    override fun onPause() { pausePlayers(); handler.removeCallbacks(ticker); super.onPause() }
    override fun onDestroy() {
        if (nativeEngineTouched) try { NativeEngine.cancel() } catch (_: Throwable) { }
        releasePlayers(); worker.shutdownNow(); handler.removeCallbacksAndMessages(null); super.onDestroy()
    }
}
