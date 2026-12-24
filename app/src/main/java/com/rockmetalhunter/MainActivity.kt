package com.rockmetalhunter

import android.os.Bundle
import android.view.Gravity
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URLEncoder
import java.net.URL
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {
    private val genres = listOf("Hard Rock", "Heavy Metal", "Death Metal", "Black Metal", "Power Metal", "Nu Metal", "Metalcore", "Alternative Rock")
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var results: LinearLayout
    private lateinit var status: TextView
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var selectedGenre = "Heavy Metal"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ContextCompat.startForegroundService(this, android.content.Intent(this, MusicService::class.java))
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 20, 24, 12); setBackgroundColor(0xFF101010.toInt()) }
        val title = TextView(this).apply { text = "ROCK\nMETAL HUNTER"; textSize = 27f; setTextColor(0xFFFF5722.toInt()); gravity = Gravity.CENTER; setPadding(0, 8, 0, 16) }
        root.addView(title)
        status = TextView(this).apply { text = "Выбери жанр и ищи музыку"; setTextColor(0xFFE0E0E0.toInt()); textSize = 14f }
        root.addView(status)
        val genreScroll = HorizontalScrollView(this)
        val genreRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        genres.forEach { genre ->
            val b = Button(this).apply { text = genre; isAllCaps = false; setOnClickListener { selectedGenre = genre; search(genre) } }
            genreRow.addView(b)
        }
        genreScroll.addView(genreRow); root.addView(genreScroll)
        val searchButton = Button(this).apply { text = "ИСКАТЬ НОВУЮ МУЗЫКУ"; setOnClickListener { search(selectedGenre) } }
        root.addView(searchButton)
        val note = TextView(this).apply { text = "Доступны короткие превью из каталога Apple. Полные треки и офлайн-загрузка появятся только через легальные музыкальные сервисы."; setTextColor(0xFFAAAAAA.toInt()); textSize = 12f; setPadding(0, 8, 0, 12) }
        root.addView(note)
        val scroll = ScrollView(this)
        results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(results); root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        val token = SessionToken(this, android.content.ComponentName(this, MusicService::class.java))
        controllerFuture = MediaController.Builder(this, token).buildAsync()
        controllerFuture?.addListener({ try { controller = controllerFuture?.get() } catch (_: Exception) { status.text = "Не удалось подключить плеер" } }, ContextCompat.getMainExecutor(this))
        search(selectedGenre)
    }

    private fun search(genre: String) {
        status.text = "Ищу: $genre…"
        results.removeAllViews()
        executor.execute {
            try {
                val term = URLEncoder.encode(genre, "UTF-8")
                val connection = (URL("https://itunes.apple.com/search?term=$term&entity=song&limit=30").openConnection() as HttpURLConnection).apply { connectTimeout = 12000; readTimeout = 12000; requestMethod = "GET" }
                val body = connection.inputStream.bufferedReader().use { it.readText() }
                connection.disconnect()
                val array = JSONObject(body).getJSONArray("results")
                runOnUiThread {
                    status.text = "Найдено результатов: ${array.length()} (если есть превью — можно слушать)"
                    for (i in 0 until array.length()) {
                        val item = array.getJSONObject(i)
                        if (!item.has("previewUrl")) continue
                        val name = item.optString("trackName", "Unknown track")
                        val artist = item.optString("artistName", "Unknown artist")
                        val preview = item.optString("previewUrl")
                        val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(8, 10, 8, 10) }
                        val label = TextView(this).apply { text = "$name\n$artist"; textSize = 16f; setTextColor(0xFFFFFFFF.toInt()) }
                        val play = Button(this).apply { text = "▶ Слушать превью"; isAllCaps = false; setOnClickListener {
                            val p = controller
                            if (p == null) { status.text = "Плеер подключается, попробуй ещё раз"; return@setOnClickListener }
                            p.setMediaItem(MediaItem.fromUri(preview)); p.prepare(); p.play(); status.text = "Играет: $name — $artist"
                        } }
                        row.addView(label); row.addView(play); results.addView(row)
                    }
                    if (results.childCount == 0) status.text = "Превью для этого поиска не найдены. Попробуй другой жанр."
                }
            } catch (e: Exception) { runOnUiThread { status.text = "Ошибка поиска. Проверь интернет и попробуй снова." } }
        }
    }

    override fun onDestroy() {
        controllerFuture?.let { MediaController.releaseFuture(it) }
        executor.shutdownNow()
        super.onDestroy()
    }
}
