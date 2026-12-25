/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 *
 * Station lookup adapted from the same author's PhoneGuard.
 */

package org.spotube.spotube.spottyfly

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okio.FileSystem
import okio.Path

/** A live station. */
@Serializable
internal data class Station(val name: String, val about: String, val url: String)

/** A podcast, by the address of its feed. */
@Serializable
internal data class Show(val title: String, val author: String, val feed: String)

/** One thing to listen to: a podcast episode or a chapter of a book. */
internal data class Episode(val title: String, val url: String, val seconds: Long, val date: String = "")

internal data class Book(val id: String, val title: String, val author: String, val length: String)

@Serializable
internal data class Saved(val stations: List<Station> = emptyList(), val shows: List<Show> = emptyList())

private const val AGENT = "SpottyFly/1.0"
private const val MAX_EPISODES = 100
private val json = Json { ignoreUnknownKeys = true }

/**
 * Live radio from radio-browser.info, podcasts found through Apple's directory and read from their own
 * feeds, and public-domain audiobooks from LibriVox. Each is only asked when the user opens or searches it.
 */
internal class SpottyFlyBroadcast(
    private val client: HttpClient,
    private val file: Path,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
) {
    private val _saved = MutableStateFlow(
        runCatching { json.decodeFromString<Saved>(fileSystem.read(file) { readUtf8() }) }.getOrDefault(Saved())
    )
    val saved: StateFlow<Saved> = _saved.asStateFlow()

    fun toggle(station: Station) = keep(
        _saved.value.let { s ->
            s.copy(stations = if (s.stations.any { it.url == station.url }) s.stations.filter { it.url != station.url } else s.stations + station)
        }
    )

    fun toggle(show: Show) = keep(
        _saved.value.let { s ->
            s.copy(shows = if (s.shows.any { it.feed == show.feed }) s.shows.filter { it.feed != show.feed } else s.shows + show)
        }
    )

    private fun keep(next: Saved) {
        _saved.value = next
        runCatching {
            file.parent?.let(fileSystem::createDirectories)
            fileSystem.write(file) { writeUtf8(json.encodeToString(Saved.serializer(), next)) }
        }
    }

    // The directory has several mirrors; a failed one is swapped for the next.
    private val mirrors = listOf("de1", "de2", "fi1", "nl1", "at1").shuffled()

    /** The most listened-to stations matching; null when the directory can't be reached. Only https streams play. */
    suspend fun stations(name: String = "", tag: String = "", country: String = ""): List<Station>? {
        for (mirror in mirrors.take(3)) {
            val text = ask("https://$mirror.api.radio-browser.info/json/stations/search") {
                if (name.isNotBlank()) parameter("name", name)
                if (tag.isNotBlank()) { parameter("tag", tag); parameter("tagExact", "true") }
                if (country.isNotBlank()) parameter("countrycode", country)
                parameter("order", "clickcount")
                parameter("reverse", "true")
                parameter("limit", "80")
                parameter("hidebroken", "true")
                parameter("is_https", "true")
            } ?: continue
            return parseStations(text)
        }
        return null
    }

    suspend fun shows(term: String): List<Show>? = ask("https://itunes.apple.com/search") {
        parameter("media", "podcast")
        parameter("term", term)
        parameter("limit", "25")
        parameter("country", "GB")
    }?.let(::parseShows)

    suspend fun episodes(show: Show): List<Episode>? =
        ask(show.feed) {}?.let { parseFeed(it, MAX_EPISODES) }

    suspend fun books(title: String): List<Book>? = ask("https://librivox.org/api/feed/audiobooks/") {
        // The ^ makes LibriVox match the start of the title.
        parameter("title", "^$title")
        parameter("format", "json")
        parameter("limit", "30")
    }?.let(::parseBooks)

    suspend fun chapters(book: Book): List<Episode>? = ask("https://librivox.org/api/feed/audiobooks/") {
        parameter("id", book.id)
        parameter("format", "json")
        parameter("extended", "1")
        parameter("fields", "{sections}")
    }?.let(::parseChapters)

    private suspend fun ask(url: String, query: io.ktor.client.request.HttpRequestBuilder.() -> Unit): String? = try {
        val response: HttpResponse = client.get(url) {
            header(HttpHeaders.UserAgent, AGENT)
            query()
        }
        // LibriVox answers 404 when nothing matches.
        if (response.status.value == 404) "{}" else if (response.status.isSuccess()) response.bodyAsText() else null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}

private fun JsonObject.text(name: String): String = (get(name) as? JsonPrimitive)?.content?.trim().orEmpty()

internal fun parseStations(text: String): List<Station> {
    val list = runCatching { json.parseToJsonElement(text) as JsonArray }.getOrNull() ?: return emptyList()
    return list.mapNotNull { element ->
        val o = element as? JsonObject ?: return@mapNotNull null
        val url = o.text("url_resolved").ifEmpty { o.text("url") }
        val name = o.text("name")
        if (name.isEmpty() || !url.startsWith("https://")) return@mapNotNull null
        val about = listOf(
            o.text("countrycode"),
            o.text("codec").takeIf { it != "UNKNOWN" }.orEmpty(),
            o.text("bitrate").takeIf { it != "0" && it.isNotEmpty() }?.let { "${it}k" }.orEmpty(),
        ).filter { it.isNotEmpty() }.joinToString("  ")
        Station(name, about, url)
    }.distinctBy { it.name.lowercase() }
}

internal fun parseShows(text: String): List<Show> {
    val results = runCatching { (json.parseToJsonElement(text) as JsonObject)["results"] as JsonArray }.getOrNull()
        ?: return emptyList()
    return results.mapNotNull { element ->
        val o = element as? JsonObject ?: return@mapNotNull null
        val feed = o.text("feedUrl")
        if (!feed.startsWith("http")) null else Show(o.text("collectionName"), o.text("artistName"), feed)
    }
}

internal fun parseBooks(text: String): List<Book> {
    val books = runCatching { (json.parseToJsonElement(text) as JsonObject)["books"] as JsonArray }.getOrNull()
        ?: return emptyList()
    return books.mapNotNull { element ->
        val o = element as? JsonObject ?: return@mapNotNull null
        val author = ((o["authors"] as? JsonArray)?.firstOrNull() as? JsonObject)
            ?.let { "${it.text("first_name")} ${it.text("last_name")}".trim() }.orEmpty()
        Book(o.text("id"), o.text("title"), author, o.text("totaltime"))
    }
}

internal fun parseChapters(text: String): List<Episode> {
    val book = runCatching { ((json.parseToJsonElement(text) as JsonObject)["books"] as JsonArray).first() as JsonObject }
        .getOrNull() ?: return emptyList()
    return (book["sections"] as? JsonArray).orEmpty().mapNotNull { element ->
        val o = element as? JsonObject ?: return@mapNotNull null
        val url = o.text("listen_url").replaceFirst("http://", "https://")
        if (url.isEmpty()) null else Episode(o.text("title"), url, o.text("playtime").toLongOrNull() ?: 0)
    }
}

/**
 * The episodes in a podcast's RSS feed, newest first as the feed has them. A small reader of its own:
 * only four fields are wanted, and nothing in the feed is expanded or followed.
 */
internal fun parseFeed(xml: String, limit: Int): List<Episode> {
    val out = mutableListOf<Episode>()
    var from = 0
    while (out.size < limit) {
        val start = xml.indexOf("<item", from).takeIf { it >= 0 } ?: break
        val end = xml.indexOf("</item>", start).takeIf { it >= 0 } ?: break
        from = end + 7
        val item = xml.substring(start, end)
        val enclosure = Regex("<enclosure\\b[^>]*>").find(item)?.value ?: continue
        val url = Regex("\\burl\\s*=\\s*[\"']([^\"']+)[\"']").find(enclosure)?.groupValues?.get(1)
            ?.let(::unescape)?.trim()?.takeIf { it.startsWith("http") } ?: continue
        out += Episode(
            title = element(item, "title"),
            url = url,
            seconds = duration(element(item, "itunes:duration")),
            date = element(item, "pubDate").substringAfter(", ").split(' ').take(3).joinToString(" "),
        )
    }
    return out
}

/** "1:02:03", "62:03" or "3723" as seconds. */
private fun duration(text: String): Long =
    text.substringBefore('.').split(':').fold(0L) { total, part -> total * 60 + (part.toLongOrNull() ?: return 0) }

private fun element(xml: String, name: String): String {
    val open = Regex("<$name(\\s[^>]*)?>").find(xml) ?: return ""
    val end = xml.indexOf("</$name>", open.range.last).takeIf { it >= 0 } ?: return ""
    val body = xml.substring(open.range.last + 1, end).trim()
    return if (body.startsWith("<![CDATA[")) body.removePrefix("<![CDATA[").substringBefore("]]>").trim()
    else unescape(body)
}

private fun unescape(text: String): String = Regex("&(#x?[0-9a-fA-F]+|amp|lt|gt|quot|apos);").replace(text) {
    when (val name = it.groupValues[1]) {
        "amp" -> "&"
        "lt" -> "<"
        "gt" -> ">"
        "quot" -> "\""
        "apos" -> "'"
        else -> {
            val code = if (name.startsWith("#x")) name.drop(2).toIntOrNull(16) else name.drop(1).toIntOrNull()
            code?.takeIf { c -> c in 1..0xFFFF }?.toChar()?.toString() ?: it.value
        }
    }
}
