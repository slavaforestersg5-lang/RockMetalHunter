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
import java.net.URLEncoder
import java.util.Locale

class MusicLinkDownloadActivity : AppCompatActivity() {
    private lateinit var linkInput: EditText
    private lateinit var status: TextView
    private lateinit var downloadButton: Button
    private lateinit var metadataButton: Button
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
            text = "Встав пряме посилання на аудіофайл (MP3, M4A, FLAC, WAV або OGG)."
            textSize = 14f
            setTextColor(0xFFE0E8F0.toInt())
        })
        linkInput = EditText(this).apply {
            hint = "https://сайт/назва-пісні.mp3"
            setSingleLine(true)
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFF91A4B8.toInt())
            setSelectAllOnFocus(false)
            setPadding(14, 12, 14, 12)
            setBackgroundColor(0xFF172638.toInt())
        }
        root.addView(linkInput, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 18 })
        downloadButton = Button(this).apply {
            text = "ЗАВАНТАЖИТИ"
            isAllCaps = false
            setOnClickListener { startDownload() }
        }
        root.addView(downloadButton, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 14 })
        metadataButton = Button(this).apply {
            text = "РОЗПІЗНАТИ SPOTIFY-ТРЕК"
            isAllCaps = false
            setOnClickListener { resolveSpotifyMetadata() }
        }
        root.addView(metadataButton, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 8 })
        status = TextView(this).apply {
            text = "Файл буде збережено в папку Music/Download mp3 та додано до «Моя музика»."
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
        if (isSpotifyHost(uri.host!!)) {
            status.text = "Це посилання Spotify, а не прямий аудіофайл. Натисни «Розпізнати Spotify-трек», щоб отримати назву й виконавця."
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


    private fun isSpotifyHost(host: String): Boolean {
        val value = host.lowercase(Locale.ROOT)
        return value == "spotify.com" || value.endsWith(".spotify.com")
    }

    // Uses public embed metadata and a strict iTunes title match; never fetches Spotify audio.
    private fun resolveSpotifyMetadata() {
        val raw = linkInput.text.toString().trim()
        val uri = try { Uri.parse(raw) } catch (_: Exception) { null }
        val host = uri?.host.orEmpty()
        val trackId = Regex("""(?:open\.)?spotify\.com/(?:intl-[a-z]{2}/)?track/([A-Za-z0-9]+)""", RegexOption.IGNORE_CASE)
            .find(raw)?.groupValues?.getOrNull(1)
        if (uri == null || !isSpotifyHost(host) || trackId.isNullOrBlank()) {
            status.text = "Встав повне посилання на трек Spotify (open.spotify.com/track/…)."
            return
        }
        metadataButton.isEnabled = false
        status.text = "Отримую назву треку та виконавця…"
        Thread {
            try {
                val embedUrl = "https://open.spotify.com/oembed?url=" +
                    URLEncoder.encode("https://open.spotify.com/track/$trackId", "UTF-8")
                val embed = readJson(embedUrl)
                val spotifyTitle = embed.optString("title").trim()
                if (spotifyTitle.isBlank()) throw IllegalStateException("Spotify не повернув назву треку.")
                var trackName = spotifyTitle
                var artistName = ""
                var albumName = ""
                try {
                    val query = URLEncoder.encode(spotifyTitle, "UTF-8")
                    val lookup = readJson("https://itunes.apple.com/search?term=$query&entity=song&limit=15")
                    val results = lookup.optJSONArray("results")
                    var bestScore = -1
                    if (results != null) {
                        for (i in 0 until results.length()) {
                            val item = results.optJSONObject(i) ?: continue
                            val candidate = item.optString("trackName").trim()
                            val artist = item.optString("artistName").trim()
                            if (candidate.isBlank() || artist.isBlank()) continue
                            val normalizedTitle = candidate.lowercase(Locale.ROOT)
                            val normalizedEmbed = spotifyTitle.lowercase(Locale.ROOT)
                            var score = 0
                            if (normalizedEmbed.contains(normalizedTitle) || normalizedTitle.contains(normalizedEmbed)) score += 5
                            if (normalizedEmbed.contains(artist.lowercase(Locale.ROOT))) score += 3
                            if (score >= 5 && score > bestScore) {
                                bestScore = score
                                trackName = candidate
                                artistName = artist
                                albumName = item.optString("collectionName")
                            }
                        }
                    }
                } catch (_: Exception) { }
                if (artistName.isBlank()) {
                    val parts = spotifyTitle.split(" - ", " – ", " — ", limit = 2)
                    if (parts.size == 2) {
                        artistName = parts[0].trim()
                        trackName = parts[1].trim()
                    }
                }
                val resultText = buildString {
                    append("Знайдено трек Spotify")
                    append("\nНазва: $trackName")
                    if (artistName.isNotBlank()) append("\nВиконавець: $artistName")
                    if (albumName.isNotBlank()) append("\nАльбом: $albumName")
                    append("\nID: $trackId")
                    append("\n\nЦе лише метадані. Для відтворення потрібне дозволене аудіоджерело.")
                }
                mainHandler.post {
                    status.text = resultText
                    metadataButton.isEnabled = true
                }
            } catch (error: Exception) {
                mainHandler.post {
                    status.text = "Не вдалося отримати метадані: " + (error.localizedMessage ?: "невідома помилка") + ". Спробуй ще раз пізніше."
                    metadataButton.isEnabled = true
                }
            }
        }.start()
    }

    private fun readJson(address: String): org.json.JSONObject {
        val connection = (URL(address).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12000
            readTimeout = 15000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "RockMetalHunter/1.0 (Android)")
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            return org.json.JSONObject(body)
        } finally {
            connection.disconnect()
        }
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
