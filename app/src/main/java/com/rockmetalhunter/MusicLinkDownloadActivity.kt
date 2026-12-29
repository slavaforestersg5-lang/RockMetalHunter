package com.rockmetalhunter

import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import java.io.BufferedInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.util.Locale

class MusicLinkDownloadActivity : AppCompatActivity() {
    private lateinit var linkInput: EditText
    private lateinit var status: TextView
    private lateinit var downloadButton: Button
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.TOP
            setPadding(22, 28, 22, 22)
            setBackgroundColor(0xFF080D18.toInt())
        }
        root.addView(TextView(this).apply {
            text = "ЗАВАНТАЖЕННЯ МУЗИКИ"
            textSize = 20f
            setTextColor(0xFF83E9F2.toInt())
            setPadding(0, 0, 0, 18)
        })
        root.addView(TextView(this).apply {
            text = "Встав посилання Spotify, щоб знайти трек у доступних джерелах, або пряме посилання на аудіофайл (MP3, M4A, FLAC, WAV, OGG)."
            textSize = 14f
            setTextColor(0xFFE0E8F0.toInt())
        })
        linkInput = EditText(this).apply {
            hint = "Spotify або пряме посилання на MP3"
            setSingleLine(true)
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFF91A4B8.toInt())
            setSelectAllOnFocus(false)
            setPadding(14, 12, 14, 12)
            setBackgroundColor(0xFF172638.toInt())
        }
        root.addView(linkInput, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 18 })
        downloadButton = Button(this).apply {
            text = "ЗНАЙТИ / ЗАВАНТАЖИТИ"
            isAllCaps = false
            setOnClickListener { startDownload() }
        }
        root.addView(downloadButton, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 14 })
        status = TextView(this).apply {
            text = "Spotify: пошук композиції в доступних джерелах. Прямі аудіофайли: збереження в Music/Download mp3 та «Моя музика»."
            textSize = 13f
            setTextColor(0xFFB8C8D8.toInt())
            setPadding(0, 18, 0, 0)
        }
        root.addView(status)
        root.addView(Button(this).apply {
            text = "НАЗАД"
            isAllCaps = false
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 22 })
        setContentView(root)
    }

    private fun startDownload() {
        val raw = linkInput.text.toString().trim()
        val uri = try { Uri.parse(raw) } catch (_: Exception) { null }
        if (uri == null || uri.scheme !in listOf("http", "https") || uri.host.isNullOrBlank()) {
            status.text = "Введи коректне посилання HTTPS або HTTP."
            return
        }
        if (isSpotifyTrackLink(uri)) {
            resolveSpotifyTrack(raw)
            return
        }
        if (isYouTubeHost(uri.host!!)) {
            status.text = "YouTube не дозволяє завантажувати MP3 через сторонній додаток. Відкрий офіційне джерело або встав пряме посилання на аудіофайл, для якого дозволено завантаження."
            return
        }
        downloadButton.isEnabled = false
        status.text = "Перевірка посилання та завантаження…"
        Thread {
            var connection: HttpURLConnection? = null
            var savedUri: Uri? = null
            try {
                connection = (URL(raw).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 30000
                    instanceFollowRedirects = true
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "RockMetalHunter/1.0")
                }
                connection.connect()
                val finalHost = connection.url.host.orEmpty()
                if (isYouTubeHost(finalHost)) throw IllegalArgumentException("Завантаження з YouTube недоступне.")
                if (connection.responseCode !in 200..299) throw IllegalStateException("Сервер відповів: HTTP ${connection.responseCode}")
                val mime = connection.contentType?.substringBefore(';')?.lowercase(Locale.ROOT).orEmpty()
                val suggested = fileNameFrom(connection.getHeaderField("Content-Disposition"), connection.url.path)
                val extension = suggested.substringAfterLast('.', "").lowercase(Locale.ROOT)
                val audioExtensions = setOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "oga")
                if (!mime.startsWith("audio/") && extension !in audioExtensions) {
                    throw IllegalArgumentException("Посилання не веде безпосередньо до аудіофайлу.")
                }
                val safeName = sanitizeName(if (extension in audioExtensions) suggested else suggested.substringBeforeLast('.') + ".mp3")
                val actualMime = when (extension) {
                    "mp3" -> "audio/mpeg"; "m4a" -> "audio/mp4"; "aac" -> "audio/aac"
                    "flac" -> "audio/flac"; "wav" -> "audio/wav"; "ogg", "oga", "opus" -> "audio/ogg"
                    else -> mime.ifBlank { "audio/mpeg" }
                }
                val values = ContentValues().apply {
                    put(MediaStore.Audio.Media.DISPLAY_NAME, safeName)
                    put(MediaStore.Audio.Media.MIME_TYPE, actualMime)
                    put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/Download mp3")
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }
                val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                savedUri = contentResolver.insert(collection, values) ?: throw IllegalStateException("Не вдалося створити файл у пам’яті телефона.")
                contentResolver.openOutputStream(savedUri!!)?.use { output ->
                    BufferedInputStream(connection.inputStream).use { input ->
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        var count: Int
                        while (input.read(buffer).also { count = it } != -1) {
                            output.write(buffer, 0, count)
                            total += count
                            if (total > 250L * 1024L * 1024L) throw IllegalStateException("Файл завеликий (ліміт 250 МБ).")
                        }
                        if (total == 0L) throw IllegalStateException("Отримано порожній файл.")
                    }
                } ?: throw IllegalStateException("Не вдалося записати аудіофайл.")
                contentResolver.update(savedUri!!, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
                mainHandler.post {
                    status.text = "Збережено: $safeName"
                    setResult(Activity.RESULT_OK, Intent().setData(savedUri))
                    finish()
                }
            } catch (error: Exception) {
                if (savedUri != null) try { contentResolver.delete(savedUri!!, null, null) } catch (_: Exception) {}
                mainHandler.post {
                    status.text = error.localizedMessage ?: "Не вдалося завантажити файл."
                    downloadButton.isEnabled = true
                }
            } finally {
                connection?.disconnect()
            }
        }.start()
    }

    private fun isSpotifyTrackLink(uri: Uri): Boolean {
        val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
        return (host == "open.spotify.com" || host.endsWith(".spotify.com")) &&
            uri.pathSegments.firstOrNull() == "track" &&
            uri.pathSegments.getOrNull(1)?.isNotBlank() == true
    }

    private fun resolveSpotifyTrack(raw: String) {
        downloadButton.isEnabled = false
        status.text = "Отримую назву, виконавця та обкладинку Spotify…"
        Thread {
            try {
                val apiUrl = "https://api.song.link/v1-alpha.1/links?url=" +
                    java.net.URLEncoder.encode(raw.substringBefore('?'), "UTF-8")
                val connection = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 12000
                    readTimeout = 18000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "RockMetalHunter/1.0")
                    setRequestProperty("Accept", "application/json")
                }
                val payload = try {
                    if (connection.responseCode !in 200..299) {
                        throw IllegalStateException("Сервіс метаданих відповів: HTTP ${connection.responseCode}")
                    }
                    connection.inputStream.bufferedReader().use { it.readText() }
                } finally {
                    connection.disconnect()
                }
                val root = org.json.JSONObject(payload)
                val entities = root.optJSONObject("entitiesByUniqueId")
                    ?: throw IllegalStateException("Spotify не повернув дані про композицію.")
                var title = ""
                var artist = ""
                var artwork = ""
                val keys = entities.keys()
                while (keys.hasNext()) {
                    val entity = entities.optJSONObject(keys.next()) ?: continue
                    if (entity.optString("type") != "song") continue
                    title = entity.optString("title").trim()
                    artist = entity.optString("artistName").trim()
                    artwork = entity.optString("thumbnailUrl").trim()
                    if (title.isNotBlank() && artist.isNotBlank()) break
                }
                if (title.isBlank() || artist.isBlank()) {
                    throw IllegalStateException("Не вдалося визначити виконавця Spotify. Спробуй посилання на окремий трек.")
                }
                val result = Intent()
                    .putExtra("spotify_title", title)
                    .putExtra("spotify_artist", artist)
                    .putExtra("spotify_artwork", artwork)
                mainHandler.post {
                    setResult(Activity.RESULT_OK, result)
                    finish()
                }
            } catch (error: Exception) {
                mainHandler.post {
                    status.text = error.localizedMessage ?: "Не вдалося отримати дані Spotify."
                    downloadButton.isEnabled = true
                }
            }
        }.start()
    }

    private fun isYouTubeHost(host: String): Boolean {
        val value = host.lowercase(Locale.ROOT)
        return value == "youtube.com" || value.endsWith(".youtube.com") ||
            value == "youtu.be" || value.endsWith(".youtu.be") ||
            value == "youtube-nocookie.com" || value.endsWith(".youtube-nocookie.com")
    }

    private fun fileNameFrom(disposition: String?, path: String): String {
        val encoded = Regex("filename\\*=UTF-8''([^;]+)", RegexOption.IGNORE_CASE).find(disposition.orEmpty())?.groupValues?.get(1)
        val plain = Regex("filename=\"?([^\";]+)", RegexOption.IGNORE_CASE).find(disposition.orEmpty())?.groupValues?.get(1)
        val name = try { URLDecoder.decode(encoded ?: plain ?: path.substringAfterLast('/').ifBlank { "audio.mp3" }, "UTF-8") } catch (_: Exception) { "audio.mp3" }
        return name.substringAfterLast('/').substringAfterLast('\\')
    }

    private fun sanitizeName(value: String): String {
        val cleaned = value.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().take(120)
        return cleaned.ifBlank { "audio.mp3" }
    }
}
