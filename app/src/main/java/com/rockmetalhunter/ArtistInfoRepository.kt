package com.rockmetalhunter

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/**
 * Artist-only metadata lookup. Kept separate from track search and playback.
 * MusicBrainz is used to identify the artist and retrieve its relationships
 * and release groups; Wikipedia supplies an optional biography.
 */
internal class ArtistInfoRepository(context: Context) {
    data class ArtistInfo(
        val name: String,
        val disambiguation: String,
        val country: String,
        val founded: String,
        val ended: String,
        val genres: List<String>,
        val members: List<String>,
        val albums: List<String>,
        val biography: String,
        val biographyLanguage: String
    )

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("artist_info_cache", Context.MODE_PRIVATE)

    companion object {
        @Volatile private var lastMusicBrainzRequestAt = 0L
    }

    fun load(artistName: String): ArtistInfo {
        val requested = artistName.trim()
        require(requested.isNotBlank()) { "Не вказано назву виконавця" }
        val cacheKey = "artist_" + requested.lowercase(Locale.ROOT).hashCode()
        prefs.getString(cacheKey, null)?.let {
            try { return fromJson(JSONObject(it)) } catch (_: Exception) { }
        }

        val query = URLEncoder.encode("artist:\"$requested\"", "UTF-8")
        val search = getJson("https://musicbrainz.org/ws/2/artist/?query=$query&fmt=json&limit=10")
        val candidates = search.optJSONArray("artists") ?: throw IllegalStateException("MusicBrainz не повернув виконавця")
        val normalizedRequest = normalize(requested)
        var chosen: JSONObject? = null
        var best = -1
        for (i in 0 until candidates.length()) {
            val item = candidates.optJSONObject(i) ?: continue
            val name = item.optString("name")
            val score = when {
                normalize(name) == normalizedRequest -> 100
                normalize(name).contains(normalizedRequest) || normalizedRequest.contains(normalize(name)) -> 75
                else -> tokenScore(normalizedRequest, normalize(name))
            }
            if (score > best) { best = score; chosen = item }
        }
        val selected = chosen ?: throw IllegalStateException("Гурт не знайдено")
        if (best < 65) throw IllegalStateException("Не вдалося надійно визначити гурт. Уточни назву.")
        val id = selected.optString("id")
        if (id.isBlank()) throw IllegalStateException("Немає ідентифікатора виконавця")

        val detail = getJson("https://musicbrainz.org/ws/2/artist/$id?fmt=json&inc=artist-rels+release-groups+url-rels")
        val life = detail.optJSONObject("life-span") ?: JSONObject()
        val area = detail.optJSONObject("area") ?: detail.optJSONObject("begin-area") ?: JSONObject()
        val tags = detail.optJSONArray("tags")
        val genres = mutableListOf<String>()
        if (tags != null) for (i in 0 until tags.length()) {
            val tag = tags.optJSONObject(i) ?: continue
            val name = tag.optString("name").trim()
            if (name.isNotBlank() && !genres.contains(name)) genres.add(name)
        }
        val members = mutableListOf<String>()
        val relations = detail.optJSONArray("relations")
        if (relations != null) for (i in 0 until relations.length()) {
            val relation = relations.optJSONObject(i) ?: continue
            val type = relation.optString("type").lowercase(Locale.ROOT)
            if (!type.contains("member") && !type.contains("band")) continue
            val target = relation.optJSONObject("artist") ?: continue
            val targetName = target.optString("name").trim()
            if (targetName.isBlank()) continue
            val attributes = relation.optJSONArray("attributes")
            val translatedAttributes = mutableListOf<String>()
            if (attributes != null) for (attributeIndex in 0 until attributes.length()) {
                val raw = attributes.optString(attributeIndex)
                val translated = when (raw.lowercase(Locale.ROOT)) {
                    "vocals", "lead vocals", "screaming", "growling" -> "вокал"
                    "guitar", "electric guitar", "acoustic guitar" -> "гітара"
                    "bass", "bass guitar" -> "бас-гітара"
                    "drums", "percussion" -> "ударні"
                    "keyboards", "piano", "synthesizer" -> "клавішні"
                    else -> raw
                }
                if (translated.isNotBlank()) translatedAttributes.add(translated)
            }
            val role = translatedAttributes.distinct().joinToString(", ").ifBlank { "учасник гурту" }
            val begin = relation.optString("begin").take(4)
            val end = relation.optString("end").take(4)
            val period = when {
                begin.isNotBlank() && end.isNotBlank() -> " ($begin–$end)"
                begin.isNotBlank() -> " (з $begin)"
                end.isNotBlank() -> " (до $end)"
                else -> ""
            }
            val line = "$targetName — $role$period"
            if (!members.contains(line)) members.add(line)
        }
        val albums = mutableListOf<Pair<String, String>>()
        val groups = detail.optJSONArray("release-groups")
        if (groups != null) for (i in 0 until groups.length()) {
            val group = groups.optJSONObject(i) ?: continue
            val primaryType = group.optString("primary-type")
            if (primaryType != "Album" && primaryType != "EP") continue
            val title = group.optString("title").trim()
            if (title.isBlank()) continue
            val date = group.optString("first-release-date").take(4)
            albums.add((if (date.isNotBlank()) date else "рік невідомий") to title)
        }
        val sortedAlbums = albums.distinct().sortedWith(compareBy({ it.first }, { it.second }))
            .map { "${it.first} — ${it.second}" }

        val biography = loadUkrainianWikipedia(requested, detail)
        val info = ArtistInfo(
            name = detail.optString("name", selected.optString("name", requested)),
            disambiguation = detail.optString("disambiguation"),
            country = area.optString("name"),
            founded = life.optString("begin"),
            ended = life.optString("end"),
            genres = genres.take(12),
            members = members.take(30),
            albums = sortedAlbums.takeLast(60),
            biography = biography.first,
            biographyLanguage = biography.second
        )
        prefs.edit().putString(cacheKey, toJson(info).toString()).apply()
        return info
    }

    private fun loadUkrainianWikipedia(name: String, detail: JSONObject): Pair<String, String> {
        val relations = detail.optJSONArray("relations") ?: return "" to ""
        var wikiTitle = ""
        for (i in 0 until relations.length()) {
            val relation = relations.optJSONObject(i) ?: continue
            if (!relation.optString("type").contains("wikipedia", true)) continue
            val target = relation.optJSONObject("url")?.optString("resource").orEmpty()
            if (target.isNotBlank()) {
                wikiTitle = target.substringAfterLast('/').replace('_', ' ')
                break
            }
        }
        // Search the Ukrainian Wikipedia independently; do not assume that the
        // English article has a matching Ukrainian title.
        val searchTerm = if (wikiTitle.isNotBlank()) wikiTitle else name
        return try {
            val q = URLEncoder.encode(searchTerm, "UTF-8")
            val search = getJson("https://uk.wikipedia.org/w/api.php?action=query&list=search&srsearch=$q&format=json&srlimit=1")
            val hits = search.optJSONObject("query")?.optJSONArray("search")
            val title = hits?.optJSONObject(0)?.optString("title").orEmpty()
            if (title.isBlank()) "" to ""
            else {
                val page = URLEncoder.encode(title, "UTF-8")
                val summary = getJson("https://uk.wikipedia.org/api/rest_v1/page/summary/$page")
                summary.optString("extract").trim() to "uk"
            }
        } catch (_: Exception) { "" to "" }
    }

    private fun getJson(address: String): JSONObject {
        if (address.contains("musicbrainz.org")) {
            synchronized(ArtistInfoRepository::class.java) {
                val now = System.currentTimeMillis()
                val wait = 1100L - (now - lastMusicBrainzRequestAt)
                if (wait > 0L) Thread.sleep(wait)
                lastMusicBrainzRequestAt = System.currentTimeMillis()
            }
        }
        val connection = (URL(address).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 9000
            readTimeout = 9000
            setRequestProperty("User-Agent", "RockMetalHunter/1.6 (Android; artist information)")
            setRequestProperty("Accept", "application/json")
            instanceFollowRedirects = true
        }
        return try {
            val stream = if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (connection.responseCode !in 200..299) throw IllegalStateException("Помилка джерела даних: HTTP ${connection.responseCode}")
            JSONObject(body)
        } finally { connection.disconnect() }
    }

    private fun normalize(value: String): String = value.lowercase(Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim().replace(Regex("\\s+"), " ")

    private fun tokenScore(a: String, b: String): Int {
        val left = a.split(" ").filter { it.isNotBlank() }.toSet()
        val right = b.split(" ").filter { it.isNotBlank() }.toSet()
        if (left.isEmpty() || right.isEmpty()) return 0
        return (left.intersect(right).size * 100 / maxOf(left.size, right.size))
    }

    private fun toJson(info: ArtistInfo) = JSONObject()
        .put("name", info.name).put("disambiguation", info.disambiguation)
        .put("country", info.country).put("founded", info.founded).put("ended", info.ended)
        .put("genres", org.json.JSONArray(info.genres)).put("members", org.json.JSONArray(info.members))
        .put("albums", org.json.JSONArray(info.albums)).put("biography", info.biography)
        .put("biographyLanguage", info.biographyLanguage)

    private fun fromJson(json: JSONObject): ArtistInfo {
        fun list(key: String): List<String> {
            val array = json.optJSONArray(key) ?: return emptyList()
            return (0 until array.length()).map { array.optString(it) }.filter { it.isNotBlank() }
        }
        return ArtistInfo(
            json.optString("name"), json.optString("disambiguation"), json.optString("country"),
            json.optString("founded"), json.optString("ended"), list("genres"), list("members"),
            list("albums"), json.optString("biography"), json.optString("biographyLanguage")
        )
    }
}
