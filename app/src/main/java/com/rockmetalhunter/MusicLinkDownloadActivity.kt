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
import org.json.JSONObject
import java.io.BufferedInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.net.URLDecoder
import java.util.Locale

class MusicLinkDownloadActivity : AppCompatActivity() {
    private lateinit var linkInput: EditText
    private lateinit var status: TextView
    private lateinit var downloadButton: Button
    private lateinit var resultsContainer: LinearLayout
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private data class AudioCandidate(val title: String, val creator: String, val url: String, val fileName: String)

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
            setPadding(0, 0, 0, 14)
        })
        root.addView(TextView(this).apply {
            text = "Встав пряме аудіопосилання або посилання на трек Spotify. Spotify буде використано лише для визначення назви й виконавця."
            textSize = 14f
            setTextColor(0xFFE0E8F0.toInt())
        })
        linkInput = EditText(this).apply {
            hint = "Spotify або https://сайт/пісня.mp3"
            setSingleLine(true)
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFF91A4B8.toInt())
            setSelectAllOnFocus(false)
            setPadding(14, 12, 14, 12)
            setBackgroundColor(0xFF172638.toInt())
        }
        root.addView(linkInput, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 16 })
        downloadButton = Button(this).apply {
            text = "ЗНАЙТИ / ЗАВАНТАЖИТИ"
            isAllCaps = false
            setOnClickListener { startDownload() }
        }
        root.addView(downloadButton, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 12 })
        status = TextView(this).apply {
            text = "Файл буде збережено в Music/Download mp3 та додано до «Моя музика»."
            textSize = 13f
            setTextColor(0xFFB8C8D8.toInt())
            setPadding(0, 14, 0, 8)
        }
        root.addView(status)
        val resultsScroll = ScrollView(this).apply {
            isFillViewport = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        resultsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        resultsScroll.addView(resultsContainer)
        root.addView(resultsScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(Button(this).apply {
            text = "НАЗАД"
            isAllCaps = false
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 12 })
        setContentView(root)
    }

    private fun startDownload() {
        val raw = linkInput.text.toString().trim()
        val uri = try { Uri.parse(raw) } catch (_: Exception) { null }
        if (uri == null || uri.scheme !in listOf("http", "https") || uri.host.isNullOrBlank()) {
            status.text = "Введи коректне посилання HTTPS або HTTP."
            return
        }
        if (isYouTubeHost(uri.host!!)) {
            status.text = "YouTube не підтримується. Встав пряме посилання на аудіофайл, завантаження якого дозволено."
            return
        }
        downloadButton.isEnabled = false
        resultsContainer.removeAllViews()
        if (isSpotifyHost(uri.host!!)) {
            status.text = "Отримую назву треку Spotify та шукаю відкриті аудіоджерела…"
            Thread {
                try {
                    val track = resolveSpotifyTrack(raw)
                    val candidates = searchOpenArchive(track.first, track.second)
                    mainHandler.post {
                        status.text = "Spotify: ${track.first} — ${track.second}. Знайдено відкритих аудіоваріантів: ${candidates.size}. Обери потрібний."
                        showCandidates(candidates)
                        downloadButton.isEnabled = true
                        if (candidates.isEmpty()) status.append("\nНе знайдено відповідного файлу з підтвердженою відкритою ліцензією.")
                    }
                } catch (error: Exception) {
                    mainHandler.post {
                        status.text = error.localizedMessage ?: "Не вдалося розпізнати посилання Spotify."
                        downloadButton.isEnabled = true
                    }
                }
            }.start()
        } else {
            status.text = "Перевірка посилання та завантаження…"
            downloadDirect(raw, null)
        }
    }

    private fun resolveSpotifyTrack(raw: String): Pair<String, String> {
        val uri = Uri.parse(raw)
        val segments = uri.pathSegments
        val trackIndex = segments.indexOf("track")
        if (trackIndex < 0 || trackIndex + 1 >= segments.size) {
            throw IllegalArgumentException("Потрібне посилання саме на трек Spotify, а не на плейлист чи альбом.")
        }
        val trackId = segments[trackIndex + 1].substringBefore('?')
        if (!trackId.matches(Regex("[A-Za-z0-9]{22}"))) {
            throw IllegalArgumentException("Не вдалося визначити ID треку Spotify.")
        }
        val oembedUrl = "https://open.spotify.com/oembed?url=" + URLEncoder.encode("https://open.spotify.com/track/$trackId", "UTF-8")
        val json = JSONObject(httpGetText(oembedUrl))
        val title = json.optString("title").trim()
        val artist = json.optString("author_name").trim()
        if (title.isBlank() || artist.isBlank()) throw IllegalStateException("Spotify не повернув назву треку або виконавця.")
        return title to artist
    }

    private fun searchOpenArchive(title: String, artist: String): List<AudioCandidate> {
        val safeTitle = title.replace("\"", " ").take(100)
        val safeArtist = artist.replace("\"", " ").take(100)
        val query = "mediatype:audio AND (title:\"${safeTitle}\" OR creator:\"${safeArtist}\")"
        val api = "https://archive.org/advancedsearch.php?q=" + URLEncoder.encode(query, "UTF-8") +
            "&fl[]=identifier,title,creator,mediatype&rows=12&page=1&output=json"
        val docs = JSONObject(httpGetText(api)).optJSONObject("response")?.optJSONArray("docs")
            ?: throw IllegalStateException("Сервіс відкритих аудіоархівів не повернув результати.")
        val found = ArrayList<AudioCandidate>()
        for (i in 0 until docs.length()) {
            val doc = docs.optJSONObject(i) ?: continue
            val identifier = doc.optString("identifier")
            if (identifier.isBlank()) continue
            try {
                val metadata = JSONObject(httpGetText("https://archive.org/metadata/" + Uri.encode(identifier)))
                val meta = metadata.optJSONObject("metadata") ?: continue
                val license = meta.optString("licenseurl").lowercase(Locale.ROOT)
                if (!isOpenLicense(license)) continue
                val files = metadata.optJSONArray("files") ?: continue
                for (j in 0 until files.length()) {
                    val file = files.optJSONObject(j) ?: continue
                    val name = file.optString("name")
                    val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                    if (ext !in AUDIO_EXTENSIONS || file.optString("source") == "metadata") continue
                    if (file.optString("private") == "true") continue
                    val size = file.optString("size").toLongOrNull() ?: 0L
                    if (size > 250L * 1024L * 1024L) continue
                    val downloadUrl = "https://archive.org/download/${Uri.encode(identifier)}/${Uri.encode(name)}"
                    val displayTitle = doc.optString("title").ifBlank { title }
                    val displayCreator = doc.optString("creator").ifBlank { artist }
                    found.add(AudioCandidate(displayTitle, displayCreator, downloadUrl, name.substringAfterLast('/')))
                    break
                }
            } catch (_: Exception) {
                // Ignore an individual archive item that cannot be inspected.
            }
            if (found.size >= 8) break
        }
        return found
    }

    private fun isOpenLicense(value: String): Boolean {
        if (value.isBlank()) return false
        return value.contains("creativecommons.org/licenses/by/") ||
            value.contains("creativecommons.org/licenses/by-sa/") ||
            value.contains("creativecommons.org/licenses/by-nc/") ||
            value.contains("creativecommons.org/licenses/by-nd/") ||
            value.contains("creativecommons.org/publicdomain/") ||
            value.contains("creativecommons.org/zero/")
    }

    private fun showCandidates(candidates: List<AudioCandidate>) {
        resultsContainer.removeAllViews()
        candidates.forEachIndexed { index, candidate ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(12, 10, 12, 10)
                setBackgroundColor(0xFF142638.toInt())
            }
            card.addView(TextView(this).apply {
                text = "${index + 1}. ${candidate.title}\n${candidate.creator}\nФайл: ${candidate.fileName}"
                textSize = 13f
                setTextColor(0xFFEAF7FF.toInt())
            })
            card.addView(Button(this).apply {
                text = "ЗАВАНТАЖИТИ ЦЕЙ ВАРІАНТ"
                isAllCaps = false
                setOnClickListener {
                    downloadButton.isEnabled = false
                    resultsContainer.isEnabled = false
                    status.text = "Завантажую відкритий аудіофайл…"
                    downloadDirect(candidate.url, candidate.fileName)
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 6 })
            resultsContainer.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 10 })
        }
    }

    private fun downloadDirect(raw: String, preferredName: String?) {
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
                if (isYouTubeHost(finalHost) || isSpotifyHost(finalHost)) {
                    throw IllegalArgumentException("Це сторінка потокового сервісу, а не прямий аудіофайл.")
                }
                if (connection.responseCode !in 200..299) throw IllegalStateException("Сервер відповів: HTTP ${connection.responseCode}")
                val mime = connection.contentType?.substringBefore(';')?.lowercase(Locale.ROOT).orEmpty()
                val suggested = preferredName ?: fileNameFrom(connection.getHeaderField("Content-Disposition"), connection.url.path)
                var extension = suggested.substringAfterLast('.', "").lowercase(Locale.ROOT)
                if (extension !in AUDIO_EXTENSIONS) extension = extensionFromMime(mime)
                if (!mime.startsWith("audio/") && extension !in AUDIO_EXTENSIONS) {
                    throw IllegalArgumentException("Посилання не веде безпосередньо до аудіофайлу.")
                }
                if (extension !in AUDIO_EXTENSIONS) extension = "mp3"
                val baseName = suggested.substringBeforeLast('.', suggested).ifBlank { "audio" }
                val safeName = sanitizeName(if (suggested.substringAfterLast('.', "").lowercase(Locale.ROOT) in AUDIO_EXTENSIONS) suggested else "$baseName.$extension")
                val actualMime = mimeFromExtension(extension).ifBlank { mime }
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
                    resultsContainer.isEnabled = true
                }
            } finally {
                connection?.disconnect()
            }
        }.start()
    }

    private fun httpGetText(address: String): String {
        val connection = (URL(address).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12000
            readTimeout = 18000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "RockMetalHunter/1.0 (open audio search)")
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IllegalStateException("Сервіс повернув HTTP $code")
            return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun extensionFromMime(mime: String): String = when (mime) {
        "audio/mpeg", "audio/mp3" -> "mp3"
        "audio/mp4", "audio/x-m4a" -> "m4a"
        "audio/aac" -> "aac"
        "audio/flac", "audio/x-flac" -> "flac"
        "audio/wav", "audio/x-wav" -> "wav"
        "audio/ogg" -> "ogg"
        "audio/opus" -> "opus"
        else -> ""
    }

    private fun mimeFromExtension(extension: String): String = when (extension) {
        "mp3" -> "audio/mpeg"; "m4a" -> "audio/mp4"; "aac" -> "audio/aac"
        "flac" -> "audio/flac"; "wav" -> "audio/wav"; "ogg", "oga" -> "audio/ogg"; "opus" -> "audio/opus"
        else -> "audio/mpeg"
    }

    private fun isSpotifyHost(host: String): Boolean {
        val value = host.lowercase(Locale.ROOT)
        return value == "spotify.com" || value.endsWith(".spotify.com")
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

    companion object {
        private val AUDIO_EXTENSIONS = setOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "oga")
    }
}
