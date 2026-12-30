package com.rockmetalhunter

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.Normalizer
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
    private val prefs = appContext.getSharedPreferences("artist_info_cache_v4", Context.MODE_PRIVATE)

    companion object {
        @Volatile private var lastMusicBrainzRequestAt = 0L
    }

    fun load(artistName: String): ArtistInfo {
        val requested = artistName.trim()
        require(requested.isNotBlank()) { "Не вказано назву виконавця" }
        val cacheKey = "artist_v3_" + requested.lowercase(Locale.ROOT).hashCode()
        prefs.getString(cacheKey, null)?.let {
            try { return fromJson(JSONObject(it)) } catch (_: Exception) { }
        }

        val normalizedRequest = normalize(requested)
        fun bestCandidate(response: JSONObject): Pair<JSONObject?, Int> {
            val candidates = response.optJSONArray("artists") ?: return null to -1
            var candidate: JSONObject? = null
            var candidateScore = -1
            for (i in 0 until candidates.length()) {
                val item = candidates.optJSONObject(i) ?: continue
                val normalizedName = normalize(item.optString("name"))
                var score = when {
                    normalizedName == normalizedRequest -> 100
                    normalizedName.contains(normalizedRequest) || normalizedRequest.contains(normalizedName) -> 76
                    else -> tokenScore(normalizedRequest, normalizedName)
                }
                // When names are close, prefer a band/group over an unrelated solo artist.
                if (item.optString("type").equals("Group", true)) score += 5
                if (score > candidateScore) { candidateScore = score; candidate = item }
            }
            return candidate to candidateScore
        }
        val exactQuery = URLEncoder.encode("artist:\"${foldDiacritics(requested)}\"", "UTF-8")
        var lookupFailure: Exception? = null
        var selectedPair: Pair<JSONObject?, Int> = null to -1
        try {
            selectedPair = bestCandidate(
                getJson("https://musicbrainz.org/ws/2/artist/?query=$exactQuery&fmt=json&limit=10")
            )
            if (selectedPair.second < 65) {
                val broadQuery = URLEncoder.encode(foldDiacritics(requested), "UTF-8")
                val broadPair = bestCandidate(
                    getJson("https://musicbrainz.org/ws/2/artist/?query=$broadQuery&fmt=json&limit=20")
                )
                if (broadPair.second > selectedPair.second) selectedPair = broadPair
            }
        } catch (error: Exception) {
            lookupFailure = error
        }
        val selected = selectedPair.first
        if (selected == null || selectedPair.second < 65) {
            val wikipedia = try { loadWikipediaByName(requested) } catch (_: Exception) { "" to "" }
            if (wikipedia.first.isNotBlank()) {
                val fallback = ArtistInfo(
                    name = requested, disambiguation = "", country = "", founded = "", ended = "",
                    genres = emptyList(), members = emptyList(), albums = emptyList(),
                    biography = wikipedia.first, biographyLanguage = wikipedia.second
                )
                prefs.edit().putString(cacheKey, toJson(fallback).toString()).apply()
                return fallback
            }
            if (lookupFailure != null) {
                throw IllegalStateException("Джерело MusicBrainz тимчасово недоступне: ${lookupFailure.message}", lookupFailure)
            }
            throw IllegalStateException("Гурт «$requested» не знайдено у доступних музичних базах.")
        }
        val id = selected.optString("id")
        if (id.isBlank()) throw IllegalStateException("Немає ідентифікатора виконавця")

        // Detail endpoint is a separate request and may be rate-limited even
        // when artist search succeeded. Keep the result useful instead of
        // failing the entire artist panel.
        val detail = try {
            getJson("https://musicbrainz.org/ws/2/artist/$id?fmt=json&inc=artist-rels+release-groups+url-rels+aliases+tags")
        } catch (_: Exception) {
            JSONObject().put("name", selected.optString("name", requested))
        }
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

    private fun loadWikipediaByName(name: String): Pair<String, String> {
        val terms = listOf(name, "$name band", "$name гурт").distinct()
        for (language in listOf("uk", "en")) {
            try {
                val found = findWikipediaExtract(language, name, terms)
                if (found.isNotBlank()) return found to language
            } catch (_: Exception) { }
        }
        return "" to ""
    }

    private fun loadUkrainianWikipedia(name: String, detail: JSONObject): Pair<String, String> {
        val relations = detail.optJSONArray("relations")
        val linkedTitles = mutableListOf<String>()
        if (relations != null) for (i in 0 until relations.length()) {
            val relation = relations.optJSONObject(i) ?: continue
            if (!relation.optString("type").contains("wikipedia", true)) continue
            val resource = relation.optJSONObject("url")?.optString("resource").orEmpty()
            if (resource.isNotBlank()) linkedTitles.add(resource.substringAfterLast('/').replace('_', ' '))
        }
        val aliases = mutableListOf<String>()
        val aliasArray = detail.optJSONArray("aliases")
        if (aliasArray != null) for (i in 0 until aliasArray.length()) {
            val alias = aliasArray.optJSONObject(i)?.optString("name").orEmpty().trim()
            if (alias.isNotBlank() && !aliases.contains(alias)) aliases.add(alias)
        }
        val disambiguation = detail.optString("disambiguation").trim()
        val terms = (linkedTitles + name + aliases + listOf("$name гурт", "$name band") +
            disambiguation.takeIf { it.isNotBlank() }.orEmpty())
            .map { it.trim() }.filter { it.isNotBlank() }.distinct().take(7)

        // Prefer a Ukrainian article, but fall back to an English biography so
        // that the in-player Ukrainian translation action can translate it.
        for (language in listOf("uk", "en")) {
            try {
                val found = findWikipediaExtract(language, name, terms)
                if (found.isNotBlank()) return found to language
            } catch (_: Exception) { }
        }
        return "" to ""
    }

    private fun findWikipediaExtract(language: String, artistName: String, terms: List<String>): String {
        var bestTitle = ""
        var bestScore = -1
        val normalizedArtist = normalize(artistName)
        for (term in terms) {
            val query = URLEncoder.encode(term, "UTF-8")
            val search = getJson("https://$language.wikipedia.org/w/api.php?action=query&list=search&srsearch=$query&format=json&srlimit=5")
            val hits = search.optJSONObject("query")?.optJSONArray("search") ?: continue
            for (i in 0 until hits.length()) {
                val hit = hits.optJSONObject(i) ?: continue
                val title = hit.optString("title").trim()
                if (title.isBlank()) continue
                val normalizedTitle = normalize(title)
                val snippet = android.text.Html.fromHtml(
                    hit.optString("snippet"), android.text.Html.FROM_HTML_MODE_LEGACY
                ).toString().lowercase(Locale.ROOT)
                // Biography titles must identify the requested artist explicitly.
                // Token overlap and snippets are not identity evidence: e.g.
                // "Bleed From Within" must never match "Within Temptation".
                val score = when {
                    normalizedTitle == normalizedArtist -> 120
                    normalizedTitle.startsWith("$normalizedArtist ") -> 105
                    else -> -1
                }
                if (score > bestScore) { bestScore = score; bestTitle = title }
            }
            if (bestScore >= 120) break
        }
        if (bestTitle.isBlank() || bestScore < 100) return ""
        val page = URLEncoder.encode(bestTitle, "UTF-8")
        val response = getJson(
            "https://$language.wikipedia.org/w/api.php?action=query&prop=extracts|pageprops|categories&cllimit=100&clshow=!hidden&explaintext=1&exsectionformat=plain&redirects=1&format=json&titles=$page"
        )
        val pages = response.optJSONObject("query")?.optJSONObject("pages") ?: return ""
        val keys = pages.keys()
        if (!keys.hasNext()) return ""
        val article = pages.optJSONObject(keys.next()) ?: return ""
        // Exact title matching alone is not enough: common phrases such as
        // "Demon Hunter" can resolve to a definition/disambiguation article.
        // Only accept a real music-related article, never a generic concept page.
        if (article.optJSONObject("pageprops")?.has("disambiguation") == true) return ""
        val categories = article.optJSONArray("categories") ?: return ""
        var isMusicArticle = false
        for (i in 0 until categories.length()) {
            val category = categories.optJSONObject(i)?.optString("title").orEmpty()
                .lowercase(Locale.ROOT)
            if (category.contains("music") || category.contains("band") ||
                category.contains("metal") || category.contains("rock") ||
                category.contains("musician") || category.contains("музич") ||
                category.contains("гурт") || category.contains("метал") ||
                category.contains("рок") || category.contains("музикант")) {
                isMusicArticle = true
                break
            }
        }
        if (!isMusicArticle) return ""
        return article.optString("extract").trim().take(7000)
    }

    private fun getJson(address: String): JSONObject {
        var lastError: Exception? = null
        for (attempt in 0..2) {
            if (address.contains("musicbrainz.org")) {
                synchronized(ArtistInfoRepository::class.java) {
                    val now = System.currentTimeMillis()
                    val wait = 1150L - (now - lastMusicBrainzRequestAt)
                    if (wait > 0L) Thread.sleep(wait)
                    lastMusicBrainzRequestAt = System.currentTimeMillis()
                }
            }
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(address).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 12000
                    readTimeout = 12000
                    setRequestProperty("User-Agent", "RockMetalHunter/1.6 (https://github.com/slavaforestersg5-lang/RockMetalHunter)")
                    setRequestProperty("Accept", "application/json")
                    instanceFollowRedirects = true
                }
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                if (status in 200..299) return JSONObject(body)
                val failure = IllegalStateException("Помилка джерела даних: HTTP $status")
                if (status != 429 && status != 502 && status != 503 && status != 504) throw failure
                lastError = failure
            } catch (error: Exception) {
                lastError = error
                val retryable = error.message.orEmpty().let { it.contains("HTTP 429") || it.contains("HTTP 502") || it.contains("HTTP 503") || it.contains("HTTP 504") }
                if (error is IllegalStateException && !retryable) throw error
            } finally {
                connection?.disconnect()
            }
            if (attempt < 2) Thread.sleep(900L * (attempt + 1))
        }
        throw IllegalStateException("Не вдалося отримати відповідь від музичної бази після повторних спроб: ${lastError?.message}", lastError)
    }

    private fun foldDiacritics(value: String): String =
        Normalizer.normalize(value, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    private fun normalize(value: String): String = foldDiacritics(value.lowercase(Locale.ROOT))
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
