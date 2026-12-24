/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.headers
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/** Sent with every lookup, so Wikipedia and MusicBrainz know which app is asking. */
internal const val SPOTTYFLY_AGENT =
    "SpottyFly/$SPOTTYFLY_BUILD (https://github.com/durkimat/spottyfly-builds)"

data class SpottyFlyCredit(val role: String, val names: List<String>)

/**
 * What Wikipedia and MusicBrainz say about an artist or a song. Every answer is optional: where the
 * match isn't certain, nothing is shown rather than something about somebody else.
 */
class SpottyFlyAbout(private val http: HttpClient) {
    private val articles = mutableMapOf<String, String?>()
    private val creditCache = mutableMapOf<String, List<SpottyFlyCredit>>()
    private val pace = Mutex()
    private var lastAsked: TimeSource.Monotonic.ValueTimeMark? = null

    suspend fun artist(name: String): String? =
        article("band|$name", "$name band") { spottyFlyArtistArticle(it, name) }
            ?: article("singer|$name", "$name singer musician") { spottyFlyArtistArticle(it, name) }

    suspend fun song(title: String, artist: String): String? =
        article("song|$title|$artist", "${spottyFlyPlainTitle(title)} $artist song") {
            spottyFlySongArticle(it, title, artist)
        }

    private suspend fun article(key: String, search: String, pick: (JsonElement) -> String?): String? {
        if (key in articles) return articles[key]
        val json = fetch("https://en.wikipedia.org/w/api.php") {
            listOf(
                "action" to "query", "format" to "json", "generator" to "search", "gsrsearch" to search,
                "gsrlimit" to "10", "prop" to "extracts", "exintro" to "1", "explaintext" to "1",
                "exlimit" to "max",
            )
        } ?: return null
        return pick(json).also { articles[key] = it }
    }

    suspend fun credits(isrc: String?, title: String, artist: String): List<SpottyFlyCredit> {
        val key = isrc?.ifBlank { null } ?: "$title|$artist"
        creditCache[key]?.let { return it }
        val found = if (!isrc.isNullOrBlank()) {
            val byCode = fetchPaced("https://musicbrainz.org/ws/2/isrc/$isrc") { listOf("fmt" to "json") }
            byCode?.let(::spottyFlyRecordingId)
        } else null
        val id = found ?: fetchPaced("https://musicbrainz.org/ws/2/recording") {
            listOf(
                "fmt" to "json", "limit" to "5",
                "query" to "recording:${quoted(spottyFlyPlainTitle(title))} AND artist:${quoted(artist)}",
            )
        }?.let { spottyFlySearchedId(it, title) } ?: return emptyList()
        val recording = fetchPaced("https://musicbrainz.org/ws/2/recording/$id") {
            listOf("fmt" to "json", "inc" to "artist-rels+work-rels+work-level-rels+recording-rels")
        } ?: return emptyList()
        return spottyFlyCredits(recording).also { creditCache[key] = it }
    }

    private fun quoted(text: String) = "\"" + text.replace("\\", " ").replace("\"", " ") + "\""

    /** MusicBrainz allows one request a second. */
    private suspend fun fetchPaced(url: String, query: () -> List<Pair<String, String>>): JsonElement? =
        pace.withLock {
            val wait: Duration = 1100.milliseconds - (lastAsked?.elapsedNow() ?: Duration.INFINITE)
            if (wait.isPositive()) delay(wait)
            var answer = fetch(url, query)
            // It is often busy for a moment; ask twice more before giving up.
            var tries = 0
            while (answer == null && tries++ < 2) {
                delay(2000.milliseconds * tries)
                answer = fetch(url, query)
            }
            answer.also { lastAsked = TimeSource.Monotonic.markNow() }
        }

    private suspend fun fetch(url: String, query: () -> List<Pair<String, String>>): JsonElement? = try {
        val response = http.get(url) {
            query().forEach { (name, value) -> parameter(name, value) }
            headers { set(HttpHeaders.UserAgent, SPOTTYFLY_AGENT) }
        }
        if (response.status.isSuccess()) Json.parseToJsonElement(response.bodyAsText()) else null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}

private val JsonElement?.obj get() = this as? JsonObject
private val JsonElement?.list: List<JsonElement> get() = (this as? JsonArray).orEmpty()
private val JsonElement?.text get() = (this as? JsonPrimitive)?.contentOrNull

/** "Song - Remastered 2011" and "Song (feat. Someone)" are both "Song". */
internal fun spottyFlyPlainTitle(title: String): String = title
    .replace(Regex("""\s*[(\[](feat|ft|with)\b[^)\]]*[)\]]""", RegexOption.IGNORE_CASE), "")
    .replace(Regex("""\s*[(\[][^)\]]*(remaster|version|edit|mix|live|mono|stereo)[^)\]]*[)\]]""", RegexOption.IGNORE_CASE), "")
    .replace(Regex("""\s+-\s+.*(remaster|version|edit|mix|live|mono|stereo).*$""", RegexOption.IGNORE_CASE), "")
    .trim()

private fun plain(text: String) = text.lowercase().replace("&", "and").filter(Char::isLetterOrDigit)

private val musicWords = Regex(
    """\b(singer|band|rapper|musician|dj|composer|producer|duo|trio|group|songwriter|orchestra|vocalist|pianist|guitarist)\b""",
    RegexOption.IGNORE_CASE,
)

/** Search results as (title, introduction), best match first. */
private fun pages(json: JsonElement): List<Pair<String, String>> =
    json.obj?.get("query").obj?.get("pages").obj?.values.orEmpty()
        .sortedBy { it.obj?.get("index").text?.toIntOrNull() ?: Int.MAX_VALUE }
        .mapNotNull { page ->
            val title = page.obj?.get("title").text ?: return@mapNotNull null
            val extract = page.obj?.get("extract").text?.trim().orEmpty()
            if (extract.isEmpty()) null else title to extract
        }

private fun baseTitle(title: String) = plain(title.substringBefore(" ("))

internal fun spottyFlyArtistArticle(json: JsonElement, name: String): String? =
    pages(json).firstOrNull { (title, extract) ->
        baseTitle(title) == plain(name) && musicWords.containsMatchIn(extract.take(300))
    }?.second

internal fun spottyFlySongArticle(json: JsonElement, song: String, artist: String): String? =
    pages(json).firstOrNull { (title, extract) ->
        baseTitle(title) == plain(spottyFlyPlainTitle(song)) &&
            plain(extract).contains(plain(artist)) &&
            Regex("""\b(song|single)\b""", RegexOption.IGNORE_CASE).containsMatchIn(extract.take(300))
    }?.second

internal fun spottyFlyRecordingId(json: JsonElement): String? =
    json.obj?.get("recordings").list.firstOrNull().obj?.get("id").text

internal fun spottyFlySearchedId(json: JsonElement, title: String): String? =
    json.obj?.get("recordings").list.firstOrNull {
        (it.obj?.get("score").text?.toIntOrNull() ?: 0) >= 95 &&
            plain(spottyFlyPlainTitle(it.obj?.get("title").text.orEmpty())) == plain(spottyFlyPlainTitle(title))
    }.obj?.get("id").text

/** Who did what, and what the song borrows from, out of one MusicBrainz recording. */
internal fun spottyFlyCredits(recording: JsonElement): List<SpottyFlyCredit> {
    val roles = linkedMapOf<String, LinkedHashSet<String>>()
    fun add(role: String, name: String?) {
        if (!name.isNullOrBlank()) roles.getOrPut(role.replaceFirstChar(Char::uppercase)) { linkedSetOf() }.add(name)
    }

    fun read(relation: JsonObject) {
        val type = relation["type"].text ?: return
        val attributes = relation["attributes"].list.mapNotNull { it.text }
        val person = relation["artist"].obj?.get("name").text
        if (person != null) {
            val role = when (type) {
                "instrument", "vocal" -> attributes.joinToString().ifBlank { if (type == "vocal") "vocals" else "instruments" }
                else -> type
            }
            add(role, person)
            return
        }
        val other = relation["recording"].obj
        if (other != null) {
            val backward = relation["direction"].text == "backward"
            val label = when (type) {
                "samples material" -> if (backward) "Sampled in" else "Samples"
                "remix" -> if (backward) "Remix of" else "Remixed as"
                else -> return
            }
            val by = other["artist-credit"].list.joinToString { it.obj?.get("name").text.orEmpty() }
            add(label, listOfNotNull(other["title"].text, by.ifBlank { null }).joinToString(" – "))
        }
    }

    val relations = recording.obj?.get("relations").list.mapNotNull { it.obj }
    // Writers belong to the work (the composition), so they come first.
    relations.forEach { relation ->
        val work = relation["work"].obj ?: return@forEach
        if (relation["attributes"].list.any { it.text == "cover" }) add("Cover of", work["title"].text)
        work["relations"].list.mapNotNull { it.obj }.filter { it["artist"] != null }.forEach(::read)
    }
    relations.forEach(::read)
    return roles.map { (role, names) -> SpottyFlyCredit(role, names.toList()) }
}
