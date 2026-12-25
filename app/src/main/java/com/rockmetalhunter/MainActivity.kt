package com.rockmetalhunter

import android.os.Bundle
import android.view.Gravity
import android.widget.*
import android.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URLEncoder
import java.net.URL
import java.util.LinkedHashMap
import java.util.concurrent.Executors

private data class Track(val id: String, val name: String, val artist: String, val preview: String)

class MainActivity : AppCompatActivity() {
    private val genres = listOf("Hard Rock", "Heavy Metal", "Death Metal", "Black Metal", "Power Metal", "Nu Metal", "Metalcore", "Alternative Rock")
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var results: LinearLayout
    private lateinit var status: TextView
    private lateinit var favoritesButton: Button
    private lateinit var nowPlaying: TextView
    private lateinit var playPauseButton: Button
    private lateinit var shuffleButton: Button
    private lateinit var repeatButton: Button
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var selectedGenre = "Heavy Metal"
    private var showingFavorites = false
    private var currentTracks = emptyList<Track>()
    private var playbackQueue = emptyList<Track>()
    private val favorites = LinkedHashMap<String, Track>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        loadFavorites()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 20, 24, 12); setBackgroundColor(0xFF101010.toInt()) }
        val title = TextView(this).apply { text = "ROCK\nMETAL HUNTER"; textSize = 27f; setTextColor(0xFFFF5722.toInt()); gravity = Gravity.CENTER; setPadding(0, 8, 0, 16) }
        root.addView(title)
        status = TextView(this).apply { text = "Выбери жанр и ищи музыку"; setTextColor(0xFFE0E0E0.toInt()); textSize = 14f }
        root.addView(status)
        val genreScroll = HorizontalScrollView(this)
        val genreRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        genres.forEach { genre ->
            val b = Button(this).apply { text = genre; isAllCaps = false; setOnClickListener { selectedGenre = genre; showingFavorites = false; search(genre) } }
            genreRow.addView(b)
        }
        genreScroll.addView(genreRow); root.addView(genreScroll)
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val searchButton = Button(this).apply { text = "ИСКАТЬ"; isAllCaps = false; setOnClickListener { showingFavorites = false; search(selectedGenre) } }
        favoritesButton = Button(this).apply { text = "★ ИЗБРАННОЕ (" + favorites.size + ")"; isAllCaps = false; setOnClickListener { showingFavorites = true; renderFavorites() } }
        actions.addView(searchButton, LinearLayout.LayoutParams(0, -2, 1f))
        actions.addView(favoritesButton, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(actions)
        root.addView(Button(this).apply { text = "ЭКВАЛАЙЗЕР"; isAllCaps = false; setOnClickListener { showEqualizerDialog() } })
        nowPlaying = TextView(this).apply {
            text = "Сейчас играет: ничего не выбрано"
            setTextColor(0xFFFFB74D.toInt()); textSize = 14f; setPadding(4, 10, 4, 4)
        }
        root.addView(nowPlaying)
        val playerControls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        val previousButton = Button(this).apply {
            text = "⏮"; isAllCaps = false
            setOnClickListener { controller?.let { if (it.hasPreviousMediaItem()) it.seekToPreviousMediaItem() } }
        }
        playPauseButton = Button(this).apply {
            text = "▶"; isAllCaps = false
            setOnClickListener {
                controller?.let { p ->
                    if (p.isPlaying) p.pause() else if (p.mediaItemCount > 0) p.play()
                }
            }
        }
        val nextButton = Button(this).apply {
            text = "⏭"; isAllCaps = false
            setOnClickListener { controller?.let { if (it.hasNextMediaItem()) it.seekToNextMediaItem() } }
        }
        playerControls.addView(previousButton, LinearLayout.LayoutParams(0, -2, 1f))
        playerControls.addView(playPauseButton, LinearLayout.LayoutParams(0, -2, 1f))
        playerControls.addView(nextButton, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(playerControls)
        shuffleButton = Button(this).apply {
            isAllCaps = false
            text = "🔀 ПЕРЕМЕШИВАНИЕ: ВЫКЛ"
            setOnClickListener {
                controller?.let { p ->
                    p.shuffleModeEnabled = !p.shuffleModeEnabled
                    updateShuffleButton(p.shuffleModeEnabled)
                } ?: run { status.text = "Плеер ещё подключается" }
            }
        }
        root.addView(shuffleButton)
        repeatButton = Button(this).apply {
            isAllCaps = false
            text = "🔁 ПОВТОР: ВЫКЛ"
            setOnClickListener {
                controller?.let { p ->
                    p.repeatMode = when (p.repeatMode) {
                        Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                        Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                        else -> Player.REPEAT_MODE_OFF
                    }
                    updateRepeatButton(p.repeatMode)
                } ?: run { status.text = "Плеер ещё подключается" }
            }
        }
        root.addView(repeatButton)
        root.addView(Button(this).apply {
            text = "☷ ОЧЕРЕДЬ ВОСПРОИЗВЕДЕНИЯ"; isAllCaps = false
            setOnClickListener { showPlaybackQueue() }
        })
        val note = TextView(this).apply { text = "Короткие превью из каталога Apple. Полные треки и офлайн-загрузка требуют легальных музыкальных источников."; setTextColor(0xFFAAAAAA.toInt()); textSize = 12f; setPadding(0, 8, 0, 12) }
        root.addView(note)
        val scroll = ScrollView(this)
        results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(results); root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        val token = SessionToken(this, android.content.ComponentName(this, MusicService::class.java))
        controllerFuture = MediaController.Builder(this, token).buildAsync()
        controllerFuture?.addListener({
            try {
                controller = controllerFuture?.get()
                updateShuffleButton(controller?.shuffleModeEnabled == true)
                updateRepeatButton(controller?.repeatMode ?: Player.REPEAT_MODE_OFF)
                controller?.addListener(object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        status.text = "Ошибка аудио: " + (error.localizedMessage ?: "не удалось воспроизвести трек")
                        Toast.makeText(this@MainActivity, "Не удалось запустить аудио", Toast.LENGTH_LONG).show()
                    }
                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        val title = mediaItem?.mediaMetadata?.title?.toString() ?: "неизвестный трек"
                        val artist = mediaItem?.mediaMetadata?.artist?.toString() ?: ""
                        nowPlaying.text = "Сейчас играет: $title\n$artist"
                    }
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        playPauseButton.text = if (isPlaying) "⏸" else "▶"
                    }
                    override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                        updateShuffleButton(shuffleModeEnabled)
                    }
                    override fun onRepeatModeChanged(repeatMode: Int) {
                        updateRepeatButton(repeatMode)
                    }
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_ENDED) playPauseButton.text = "▶"
                    }
                })
            } catch (e: Exception) {
                status.text = "Не удалось подключить плеер: " + (e.localizedMessage ?: "ошибка")
            }
        }, ContextCompat.getMainExecutor(this))
        root.post { search(selectedGenre) }
    }

    private fun search(genre: String) {
        showingFavorites = false
        status.text = "Ищу: " + genre + "…"
        results.removeAllViews()
        executor.execute {
            try {
                val term = URLEncoder.encode(genre, "UTF-8")
                val connection = (URL("https://itunes.apple.com/search?term=" + term + "&entity=song&limit=30").openConnection() as HttpURLConnection).apply { connectTimeout = 12000; readTimeout = 12000; requestMethod = "GET" }
                val body = connection.inputStream.bufferedReader().use { it.readText() }
                connection.disconnect()
                val array = JSONObject(body).getJSONArray("results")
                val tracks = ArrayList<Track>()
                for (i in 0 until array.length()) {
                    val item = array.getJSONObject(i)
                    if (!item.has("previewUrl")) continue
                    tracks.add(Track(item.optString("trackId", item.optString("previewUrl")), item.optString("trackName", "Unknown track"), item.optString("artistName", "Unknown artist"), item.optString("previewUrl")))
                }
                runOnUiThread {
                    currentTracks = tracks
                    status.text = "Найдено превью: " + tracks.size
                    renderTracks(tracks)
                    if (tracks.isEmpty()) status.text = "Превью не найдены. Попробуй другой жанр."
                }
            } catch (e: Exception) { runOnUiThread { status.text = "Ошибка поиска. Проверь интернет и попробуй снова." } }
        }
    }

    private fun updateShuffleButton(enabled: Boolean) {
        if (!::shuffleButton.isInitialized) return
        shuffleButton.text = if (enabled) "🔀 ПЕРЕМЕШИВАНИЕ: ВКЛ" else "🔀 ПЕРЕМЕШИВАНИЕ: ВЫКЛ"
    }

    private fun updateRepeatButton(mode: Int) {
        if (!::repeatButton.isInitialized) return
        repeatButton.text = when (mode) {
            Player.REPEAT_MODE_ALL -> "🔁 ПОВТОР: ВСЕ ТРЕКИ"
            Player.REPEAT_MODE_ONE -> "🔂 ПОВТОР: ОДИН ТРЕК"
            else -> "🔁 ПОВТОР: ВЫКЛ"
        }
    }

    private fun showPlaybackQueue() {
        val p = controller
        if (p == null || playbackQueue.isEmpty()) {
            Toast.makeText(this, "Сначала запусти трек из списка", Toast.LENGTH_SHORT).show()
            return
        }
        val currentIndex = p.currentMediaItemIndex
        val labels = playbackQueue.mapIndexed { index, track ->
            (if (index == currentIndex) "▶ " else "") + track.name + " — " + track.artist
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Очередь воспроизведения")
            .setItems(labels) { _, which ->
                try {
                    p.seekTo(which, 0L)
                    p.play()
                } catch (_: Exception) {
                    status.text = "Не удалось переключить трек"
                }
            }
            .setPositiveButton("Закрыть", null)
            .show()
    }

    private fun renderFavorites() {
        val tracks = favorites.values.toList()
        status.text = "Избранное: " + tracks.size + " треков"
        renderTracks(tracks)
        if (tracks.isEmpty()) status.text = "Пока пусто. Добавляй треки кнопкой ☆ В избранное."
    }

    private fun renderTracks(tracks: List<Track>) {
        results.removeAllViews()
        tracks.forEach { track ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(8, 10, 8, 10) }
            val label = TextView(this).apply { text = track.name + "\n" + track.artist; textSize = 16f; setTextColor(0xFFFFFFFF.toInt()) }
            val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val play = Button(this).apply {
                text = "▶ Слушать"; isAllCaps = false
                setOnClickListener {
                    val p = controller
                    if (p == null) { status.text = "Плеер подключается, попробуй ещё раз"; return@setOnClickListener }
                    try {
                        status.text = "Подключаю аудио…"
                        playbackQueue = tracks.toList()
                        val queue = playbackQueue.map { item ->
                            MediaItem.Builder()
                                .setUri(item.preview)
                                .setMediaMetadata(MediaMetadata.Builder().setTitle(item.name).setArtist(item.artist).build())
                                .build()
                        }
                        val startIndex = tracks.indexOf(track).coerceAtLeast(0)
                        p.setMediaItems(queue, startIndex, 0L)
                        p.prepare()
                        p.play()
                        status.text = "Загружаю: " + track.name + " — " + track.artist
                        nowPlaying.text = "Сейчас играет: " + track.name + "\\n" + track.artist
                        playPauseButton.text = "⏸"
                    } catch (e: Exception) {
                        status.text = "Не удалось запустить трек: " + (e.localizedMessage ?: "ошибка плеера")
                        Toast.makeText(this@MainActivity, "Ошибка запуска воспроизведения", Toast.LENGTH_LONG).show()
                    }
                }
            }
            val favorite = Button(this).apply {
                isAllCaps = false
                fun refreshLabel() { text = if (favorites.containsKey(track.id)) "★ В избранном" else "☆ В избранное" }
                refreshLabel()
                setOnClickListener {
                    if (favorites.containsKey(track.id)) favorites.remove(track.id) else favorites[track.id] = track
                    saveFavorites()
                    favoritesButton.text = "★ ИЗБРАННОЕ (" + favorites.size + ")"
                    refreshLabel()
                    if (showingFavorites) renderFavorites()
                }
            }
            buttons.addView(play, LinearLayout.LayoutParams(0, -2, 1f))
            buttons.addView(favorite, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(label); row.addView(buttons); results.addView(row)
        }
    }

    private fun sendEqualizerCommand(action: String, band: Int = -1, level: Int = 0, preset: Int = -1) {
        val intent = android.content.Intent(this, MusicService::class.java).apply {
            this.action = action
            putExtra("band", band); putExtra("level", level); putExtra("preset", preset)
        }
        try { startService(intent) } catch (e: Exception) { status.text = "Ошибка эквалайзера" }
    }

    private fun showEqualizerDialog() {
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 12, 24, 8) }
        val presets = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("Рок", "Метал", "Басы", "Ровно").forEachIndexed { index, name ->
            val b = Button(this).apply { text = name; isAllCaps = false; setOnClickListener { sendEqualizerCommand(MusicService.ACTION_EQ_PRESET, preset = index) } }
            presets.addView(b, LinearLayout.LayoutParams(0, -2, 1f))
        }
        layout.addView(presets)
        val names = listOf("Низкие", "Нижняя середина", "Середина", "Верхняя середина", "Высокие")
        names.forEachIndexed { index, name ->
            val label = TextView(this).apply { text = name + ": 0 dB" }
            val seek = SeekBar(this).apply {
                max = 30; progress = 15
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                        label.text = name + ": " + (progress - 15) + " dB"
                        if (fromUser) sendEqualizerCommand(MusicService.ACTION_EQ_BAND, band = index, level = (progress - 15) * 100)
                    }
                    override fun onStartTrackingTouch(bar: SeekBar?) {}
                    override fun onStopTrackingTouch(bar: SeekBar?) {}
                })
            }
            layout.addView(label); layout.addView(seek)
        }
        AlertDialog.Builder(this).setTitle("Эквалайзер").setView(layout).setPositiveButton("Готово", null)
            .setNeutralButton("Выключить") { _, _ -> sendEqualizerCommand(MusicService.ACTION_EQ_DISABLE) }.show()
    }
    private fun loadFavorites() {
        try {
            val array = JSONArray(getSharedPreferences("rockmetal", MODE_PRIVATE).getString("favorites", "[]"))
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                val track = Track(item.getString("id"), item.getString("name"), item.getString("artist"), item.getString("preview"))
                favorites[track.id] = track
            }
        } catch (_: Exception) { favorites.clear() }
    }

    private fun saveFavorites() {
        val array = JSONArray()
        favorites.values.forEach { track ->
            array.put(JSONObject().put("id", track.id).put("name", track.name).put("artist", track.artist).put("preview", track.preview))
        }
        getSharedPreferences("rockmetal", MODE_PRIVATE).edit().putString("favorites", array.toString()).apply()
    }

    override fun onDestroy() {
        controllerFuture?.let { MediaController.releaseFuture(it) }
        executor.shutdownNow()
        super.onDestroy()
    }
}
