/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 *
 * Station lookup adapted from the same author's PhoneGuard.
 */

package org.spotube.spotube.spottyfly

import io.ktor.http.encodeURLPathPart
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.time.Clock
import okio.FileSystem
import okio.Path

/** New episodes of a followed podcast to be downloaded by themselves. */
@Serializable
internal data class AutoKeep(
    /** How many of the newest. */
    val latest: Int,
    /** Removes the ones downloaded this way once newer ones have taken their place. */
    val tidy: Boolean = true,
    /** Removed by the listener, so not to be brought back. */
    val skipped: Set<String> = emptySet(),
)

/** A live station. */
@Serializable
internal data class Station(val name: String, val about: String, val url: String, val art: String = "")

/** A podcast, by the address of its feed. */
@Serializable
internal data class Show(
    val title: String, val author: String, val feed: String, val art: String = "",
    /** Added by the listener from its address, not found in the directory. */
    val byAddress: Boolean = false,
)

/** What came of adding a feed by its address. */
internal enum class FeedAdd { Added, NotAFeed, Unreachable }

/** One thing to listen to: a podcast episode or a chapter of a book. */
internal data class Episode(
    val title: String, val url: String, val seconds: Long, val date: String = "",
    /** The chapters inside it, where it holds more than the one its name says. */
    val marks: List<Mark> = emptyList(),
    /** What the feed says about it, as plain text. */
    val about: String = "",
    /** Its series and number in that, where the feed says; 0 otherwise. */
    val season: Int = 0,
    val number: Int = 0,
    /** Of its file, as the feed gives it; 0 when it doesn't. */
    val bytes: Long = 0,
)

/** A chapter inside one file. */
@Serializable
internal data class Mark(val title: String, val startMs: Long, val endMs: Long)

/** How the listener likes books and podcasts played. */
@Serializable
internal data class Listening(
    val rewind: Boolean = true,
    val backSeconds: Int = 15,
    val forwardSeconds: Int = 30,
    val fade: Boolean = true,
    /** By book or podcast; one that isn't here plays at normal speed. */
    val speeds: Map<String, Float> = emptyMap(),
)

internal data class Book(val id: String, val title: String, val author: String, val length: String, val art: String = "")

/** A podcast or book something has been played from: what "Continue listening" goes back to. */
@Serializable
internal data class Origin(
    val book: Boolean,
    /** The podcast's feed, or the book's id. */
    val id: String,
    val title: String,
    val by: String,
    val art: String = "",
    /** The addresses of its episodes or chapters, in the order listed. */
    val urls: List<String> = emptyList(),
    /** The chapters inside each file that has them, by its address. */
    val marks: Map<String, List<Mark>> = emptyMap(),
)

/** How far into one episode or chapter the listening got. */
@Serializable
internal data class Place(
    val url: String,
    val name: String,
    val positionMs: Long,
    val durationMs: Long,
    /** When it was noted; none for places noted before this was kept. */
    val at: Long = 0,
) {
    /** Near enough the end that it isn't worth going back to. */
    val finished get() = durationMs > 0 && positionMs >= durationMs - FINISHED_WITHIN_MS
}

/** An [Origin] with the latest place in it. */
internal data class Resume(val origin: Origin, val place: Place)

private const val FINISHED_WITHIN_MS = 30_000L
private const val MAX_PLACES = 300
private const val MAX_ORIGINS = 20

@Serializable
internal data class Saved(
    val stations: List<Station> = emptyList(),
    val shows: List<Show> = emptyList(),
    /** Both newest first. */
    val origins: List<Origin> = emptyList(),
    val places: List<Place> = emptyList(),
    val listening: Listening = Listening(),
    /** Which podcast directories are searched. Podcast Index also needs its key. */
    val apple: Boolean = true,
    val podcastIndex: Boolean = true,
    /** The feeds listed oldest episode first. */
    val oldestFirst: Set<String> = emptySet(),
    /** By the feed of a followed podcast. */
    val auto: Map<String, AutoKeep> = emptyMap(),
)

private const val AGENT = "SpottyFly/1.0"
/** More than any real podcast has; only there so that a broken feed can't go on for ever. */
private const val MAX_EPISODES = 10_000
private val json = Json { ignoreUnknownKeys = true }

/**
 * Live radio from radio-browser.info, podcasts found through Apple's directory and read from their own
 * feeds, and public-domain audiobooks from LibriVox. Each is only asked when the user opens or searches it.
 */
internal class SpottyFlyBroadcast(
    private val client: HttpClient,
    private val file: Path,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
    /** A saved episode is played from its file, but remembered by its address. */
    private val webAddress: (String) -> String = { it },
    private val index: SpottyFlyPodcastIndex? = null,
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

    /** Gives your own stations the pictures the directory has for them, which older saves lack. */
    fun learnArt(found: List<Station>) {
        val art = found.filter { it.art.isNotEmpty() }.associate { it.url to it.art }
        val now = _saved.value
        val stations = now.stations.map { if (it.art.isEmpty()) it.copy(art = art[it.url].orEmpty()) else it }
        if (stations != now.stations) keep(now.copy(stations = stations))
    }

    fun toggle(show: Show) = keep(
        _saved.value.let { s ->
            if (s.shows.none { it.feed == show.feed }) s.copy(shows = s.shows + show)
            else s.copy(shows = s.shows.filter { it.feed != show.feed }, auto = s.auto - show.feed)
        }
    )

    /** How many of [feed]'s newest to download by themselves; none switches it off. */
    fun autoKeep(feed: String, latest: Int, tidy: Boolean) = keep(
        _saved.value.let { s ->
            s.copy(auto = if (latest <= 0) s.auto - feed else s.auto + (feed to AutoKeep(latest, tidy, s.auto[feed]?.skipped.orEmpty())))
        }
    )

    /** The listener has removed these, or told their downloading to stop. */
    fun skip(feed: String, urls: Set<String>) {
        val held = _saved.value
        val auto = held.auto[feed] ?: return
        keep(held.copy(auto = held.auto + (feed to auto.copy(skipped = auto.skipped + urls))))
    }

    /** Something from [origin] is about to be played. */
    fun playing(origin: Origin) = keep(
        _saved.value.let { s ->
            // One played from the phone's own copy doesn't say what chapters are in it.
            val marks = origin.marks.ifEmpty { s.origins.firstOrNull { it.id == origin.id }?.marks.orEmpty() }
            s.copy(origins = (listOf(origin.copy(marks = marks)) + s.origins.filter { it.id != origin.id }).take(MAX_ORIGINS))
        }
    )

    /** The book or podcast [address] is part of, or null for anything else. */
    fun originOf(address: String): Origin? = webAddress(address).let { url -> _saved.value.origins.firstOrNull { url in it.urls } }

    fun address(of: String): String = webAddress(of)

    fun listening(change: (Listening) -> Listening) = keep(_saved.value.copy(listening = change(_saved.value.listening)))

    // Where the next file to start should start from, when the listener chose a spot in it.
    private var aim: Pair<String, Long>? = null

    fun aim(address: String, positionMs: Long) {
        aim = webAddress(address) to positionMs
    }

    fun takeAim(address: String): Long? = aim?.takeIf { it.first == webAddress(address) }?.second?.also { aim = null }

    /** The listener says they are done with the file at [address], which is [durationMs] long. */
    fun finished(address: String, name: String, durationMs: Long) =
        reached(address, name, durationMs.coerceAtLeast(1), durationMs.coerceAtLeast(1))

    /** Forgets how far into these the listening got. */
    fun startOver(addresses: List<String>) {
        val urls = addresses.map(webAddress).toSet()
        keep(_saved.value.copy(places = _saved.value.places.filter { it.url !in urls }))
    }

    /** The player has reached [positionMs] of the episode or chapter at [url]. Anything else is ignored. */
    fun reached(address: String, name: String, positionMs: Long, durationMs: Long, at: Long = Clock.System.now().toEpochMilliseconds()) {
        val url = webAddress(address)
        val held = _saved.value
        val origin = held.origins.firstOrNull { url in it.urls } ?: return
        keep(
            held.copy(
                // Most recently heard first, so that it leads "Continue listening".
                origins = listOf(origin) + held.origins.filter { it.id != origin.id },
                places = (listOf(Place(url, name, positionMs, durationMs, at)) + held.places.filter { it.url != url }).take(MAX_PLACES),
            )
        )
    }

    fun place(address: String): Place? = webAddress(address).let { url -> _saved.value.places.firstOrNull { it.url == url } }

    private fun keep(next: Saved) {
        _saved.value = next
        runCatching {
            file.parent?.let(fileSystem::createDirectories)
            fileSystem.write(file) { writeUtf8(json.encodeToString(Saved.serializer(), next)) }
        }
    }

    // The directory has several mirrors; a failed one is swapped for the next.
    private val mirrors = listOf("de1", "de2", "fi1", "nl1", "at1").shuffled()

    /**
     * The most listened-to stations matching; null when the directory can't be reached.
     * A name with a number in it is asked for both ways, as "Radio 2" and as "Radio Two".
     */
    suspend fun stations(name: String = "", tag: String = "", country: String = ""): List<Station>? {
        val found = numberSpellings(name).map { directory(it, tag, country) }
        if (found.all { it == null }) return null
        return mergeStations(found.filterNotNull())
    }

    // Plain http is taken too: the directory lists many large stations, BBC Radio 2 and 3 among them, only that way.
    private suspend fun directory(name: String, tag: String, country: String): String? {
        for (mirror in mirrors.take(3)) {
            return ask("https://$mirror.api.radio-browser.info/json/stations/search") {
                if (name.isNotBlank()) parameter("name", name)
                if (tag.isNotBlank()) { parameter("tag", tag); parameter("tagExact", "true") }
                if (country.isNotBlank()) parameter("countrycode", country)
                parameter("order", "clickcount")
                parameter("reverse", "true")
                parameter("limit", "100")
                parameter("hidebroken", "true")
            } ?: continue
        }
        return null
    }

    fun searchApple(on: Boolean) = keep(_saved.value.copy(apple = on))

    fun searchPodcastIndex(on: Boolean) = keep(_saved.value.copy(podcastIndex = on))

    /** Every directory that is switched on; null when none of them can be reached. */
    suspend fun shows(term: String): List<Show>? = coroutineScope {
        val on = _saved.value
        val asked = listOfNotNull(
            if (on.apple) async { appleShows(term) } else null,
            index?.takeIf { on.podcastIndex && it.account.value.ready }?.let { async { it.search(term) } },
        ).awaitAll()
        if (asked.isNotEmpty() && asked.all { it == null }) null else mergeShows(asked.filterNotNull())
    }

    /**
     * Episodes mentioning [term], one list for each directory switched on that answered; null when none
     * of them can be reached.
     */
    suspend fun episodesAbout(term: String): List<List<EpisodeFind>>? = coroutineScope {
        val on = _saved.value
        val asked = listOfNotNull(
            if (on.apple) async { appleEpisodes(term) } else null,
            index?.takeIf { on.podcastIndex && it.account.value.ready }?.let { async { it.episodes(term) } },
        ).awaitAll()
        if (asked.isNotEmpty() && asked.all { it == null }) null else asked.filterNotNull()
    }

    private suspend fun appleEpisodes(term: String): List<EpisodeFind>? {
        val found = ask("https://itunes.apple.com/search") {
            parameter("media", "podcast")
            parameter("entity", "podcastEpisode")
            parameter("term", term)
            parameter("limit", "200")
            parameter("country", "GB")
        } ?: return null
        return withContext(Dispatchers.Default) { parseAppleEpisodes(found) }
    }

    private suspend fun appleShows(term: String): List<Show>? = ask("https://itunes.apple.com/search") {
        parameter("media", "podcast")
        parameter("term", term)
        parameter("limit", "25")
        parameter("country", "GB")
    }?.let(::parseShows)

    /**
     * Popular podcasts on the topic with Apple's number [genre] or overall, from every directory switched on: Apple's
     * UK chart and what is trending in Podcast Index. Null when none of them can be reached.
     */
    suspend fun popularShows(genre: Int?): List<Show>? = coroutineScope {
        val on = _saved.value
        val asked = listOfNotNull(
            if (on.apple) async { appleChart(genre) } else null,
            index?.takeIf { on.podcastIndex && it.account.value.ready }
                ?.let { async { it.trending(genre?.let(indexCategories::get)) } },
        ).awaitAll()
        if (asked.isNotEmpty() && asked.all { it == null }) null else mergeShows(asked.filterNotNull())
    }

    private suspend fun appleChart(genre: Int?): List<Show>? {
        val topic = genre?.let { "/genre=$it" }.orEmpty()
        // 200 is as long as Apple's chart goes.
        val chart = ask("https://itunes.apple.com/gb/rss/toppodcasts/limit=200$topic/json") {} ?: return null
        val ids = parseChart(chart)
        if (ids.isEmpty()) return emptyList()
        // The chart doesn't carry the feeds; a second request gets them all.
        val found = ask("https://itunes.apple.com/lookup") {
            parameter("id", ids.joinToString(","))
            parameter("entity", "podcast")
            parameter("country", "GB")
        } ?: return null
        return parseShows(found)
    }

    /** The most downloaded LibriVox books, on [subject] or overall, from the Internet Archive's copies. */
    suspend fun popularBooks(subject: String?): List<Book>? =
        archiveBooks(subject?.let { " AND subject:\"$it\"" }.orEmpty())

    /** What a podcast's own feed says about it; null when the feed can't be had. */
    suspend fun about(show: Show): ShowAbout? {
        val feed = ask(show.feed) {} ?: return null
        return withContext(Dispatchers.Default) { parseAbout(feed) }
    }

    suspend fun episodes(show: Show): List<Episode>? {
        val feed = ask(show.feed) {} ?: return null
        // A long archive takes a moment to read.
        return withContext(Dispatchers.Default) { parseFeed(feed, MAX_EPISODES) }
    }

    fun oldestFirst(feed: String, on: Boolean) =
        keep(_saved.value.let { it.copy(oldestFirst = if (on) it.oldestFirst + feed else it.oldestFirst - feed) })

    /** Follows the podcast whose feed is at [typed], if there is one there. */
    suspend fun addFeed(typed: String): FeedAdd {
        val address = feedAddress(typed) ?: return FeedAdd.NotAFeed
        val text = ask(address) {} ?: return FeedAdd.Unreachable
        val show = parseShow(text, address) ?: return FeedAdd.NotAFeed
        keep(_saved.value.copy(shows = _saved.value.shows.filter { it.feed != show.feed } + show))
        return FeedAdd.Added
    }

    /**
     * Free books with each of the words typed somewhere in the title or the author, most downloaded first.
     * The Archive is asked because LibriVox's own search only matches the start of a title.
     */
    suspend fun books(typed: String): List<Book>? {
        val words = archiveWords(typed) ?: return emptyList()
        return archiveBooks(" AND $words")
    }

    private suspend fun archiveBooks(about: String): List<Book>? = ask("https://archive.org/advancedsearch.php") {
        parameter("q", "collection:librivoxaudio AND language:(eng OR English)$about")
        parameter("fl[]", "identifier,title,creator,runtime")
        parameter("sort[]", "downloads desc")
        parameter("rows", MOST_BOOKS)
        parameter("output", "json")
    }?.let(::parseArchiveBooks)

    suspend fun chapters(book: Book): List<Episode>? =
        if (book.id.startsWith(ARCHIVE)) {
            val item = book.id.removePrefix(ARCHIVE)
            ask("https://archive.org/metadata/$item") {}?.let { parseArchiveChapters(it, item) }
        } else librivoxChapters(book)

    private suspend fun librivoxChapters(book: Book): List<Episode>? = ask("https://librivox.org/api/feed/audiobooks/") {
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

private const val ARCHIVE = "ia:"

/** How many free books one list asks for; the screen shows them a page at a time. */
private const val MOST_BOOKS = "500"

/** Apple's topic numbers, with the Podcast Index category numbers that cover the same. */
private val indexCategories = mapOf(
    1303 to "16", 1489 to "55", 1488 to "103", 1487 to "28", 1533 to "67", 1324 to "77,78", 1545 to "86",
    1309 to "104,105", 1321 to "9", 1301 to "1", 1305 to "36", 1310 to "53",
)

/** The podcast numbers in one of Apple's charts, best first. */
internal fun parseChart(text: String): List<String> {
    val entries = runCatching {
        ((json.parseToJsonElement(text) as JsonObject)["feed"] as JsonObject)["entry"] as JsonArray
    }.getOrNull() ?: return emptyList()
    return entries.mapNotNull { entry ->
        (((entry as? JsonObject)?.get("id") as? JsonObject)?.get("attributes") as? JsonObject)?.text("im:id")
            ?.takeIf { it.isNotEmpty() }
    }
}

/** A field the Archive gives as one string or a list of them. */
private fun JsonObject.first(name: String): String =
    ((get(name) as? JsonArray)?.firstOrNull() as? JsonPrimitive)?.content?.trim() ?: text(name)

internal fun parseArchiveBooks(text: String): List<Book> {
    val docs = runCatching {
        ((json.parseToJsonElement(text) as JsonObject)["response"] as JsonObject)["docs"] as JsonArray
    }.getOrNull() ?: return emptyList()
    return docs.mapNotNull { element ->
        val o = element as? JsonObject ?: return@mapNotNull null
        val id = o.text("identifier")
        if (id.isEmpty()) null
        else Book(ARCHIVE + id, o.first("title"), o.first("creator"), o.first("runtime"), "https://archive.org/services/img/$id")
    }
}

/**
 * What was typed, as the Archive's query. Only letters and digits are passed on, so nothing typed can be
 * read as part of the query; each word also finds longer ones that start with it. Null if there is no word.
 */
internal fun archiveWords(typed: String): String? = typed.lowercase().split(Regex("[^\\p{L}\\p{N}]+"))
    .filter { it.isNotEmpty() }
    .takeIf { it.isNotEmpty() }
    ?.joinToString(" AND ") { "(title:$it* OR creator:$it*)" }

/** The chapters among an Archive item's files, in reading order. */
internal fun parseArchiveChapters(text: String, item: String): List<Episode> {
    val files = runCatching { (json.parseToJsonElement(text) as JsonObject)["files"] as JsonArray }.getOrNull()
        ?.mapNotNull { it as? JsonObject }?.filter { "MP3" in it.text("format") } ?: return emptyList()
    // Each chapter is there at more than one quality; take the best.
    val best = files.filter { it.text("format") != "64Kbps MP3" }.ifEmpty { files }
    return best.sortedWith(compareBy({ it.text("track").substringBefore('/').toIntOrNull() ?: 0 }, { it.text("name") }))
        .map { file ->
            val name = file.text("name")
            val length = file.text("length")
            val seconds = if (':' in length) length.split(':').fold(0L) { total, part -> total * 60 + (part.toLongOrNull() ?: 0) }
            else length.substringBefore('.').toLongOrNull() ?: 0
            Episode(file.text("title").ifEmpty { name }, "https://archive.org/download/$item/${name.encodeURLPathPart()}", seconds)
        }
}

private fun JsonObject.text(name: String): String = (get(name) as? JsonPrimitive)?.content?.trim().orEmpty()

internal fun parseStations(text: String): List<Station> = mergeStations(listOf(text))

private val NUMBER_WORDS = listOf(
    "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
    "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen", "twenty",
)
private val NUMBER_WORD = Regex("\\b(${NUMBER_WORDS.joinToString("|")})\\b", RegexOption.IGNORE_CASE)
private val NUMBER = Regex("\\b\\d{1,2}\\b")

private fun inDigits(name: String) = NUMBER_WORD.replace(name) { NUMBER_WORDS.indexOf(it.value.lowercase()).toString() }

private fun inWords(name: String) = NUMBER.replace(name) { NUMBER_WORDS.getOrNull(it.value.toInt()) ?: it.value }

/** [name] as typed, then with its numbers as digits and as words, where either differs. */
internal fun numberSpellings(name: String): List<String> = listOf(name, inDigits(name), inWords(name)).distinct()

/**
 * The stations of one or more directory answers, most listened-to first. Of those sharing a name,
 * however its numbers are spelt, one is kept: a secure address if there is one.
 */
internal fun mergeStations(answers: List<String>): List<Station> {
    val found = answers.flatMap { text ->
        runCatching { json.parseToJsonElement(text) as JsonArray }.getOrNull().orEmpty()
    }.mapNotNull { element ->
        val o = element as? JsonObject ?: return@mapNotNull null
        val url = o.text("url_resolved").ifEmpty { o.text("url") }
        val name = o.text("name")
        if (name.isEmpty() || !(url.startsWith("https://") || url.startsWith("http://"))) return@mapNotNull null
        val about = listOf(
            o.text("countrycode"),
            o.text("codec").takeIf { it != "UNKNOWN" }.orEmpty(),
            o.text("bitrate").takeIf { it != "0" && it.isNotEmpty() }?.let { "${it}k" }.orEmpty(),
        ).filter { it.isNotEmpty() }.joinToString("  ")
        val art = o.text("favicon").takeIf { it.startsWith("https://") || it.startsWith("http://") }.orEmpty()
        (o.text("clickcount").toIntOrNull() ?: 0) to Station(name, about, url, art)
    }
    // Sorting is stable, so an answer already in order stays so.
    return found.sortedByDescending { it.first }.map { it.second }
        .groupBy { inDigits(it.name).lowercase() }.values
        .map { same ->
            val kept = same.firstOrNull { it.url.startsWith("https://") } ?: same.first()
            // Another listing of the same station may have the picture this one lacks.
            kept.copy(art = kept.art.ifEmpty { same.firstOrNull { it.art.isNotEmpty() }?.art.orEmpty() })
        }
}

internal fun parseShows(text: String): List<Show> {
    val results = runCatching { (json.parseToJsonElement(text) as JsonObject)["results"] as JsonArray }.getOrNull()
        ?: return emptyList()
    return results.mapNotNull { element ->
        val o = element as? JsonObject ?: return@mapNotNull null
        val feed = o.text("feedUrl")
        if (!feed.startsWith("http")) null
        else Show(o.text("collectionName"), o.text("artistName"), feed, o.text("artworkUrl600").ifEmpty { o.text("artworkUrl100") })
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
 * only a few fields are wanted, and nothing in the feed is expanded or followed.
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
            about = plainText(
                element(item, "description").ifEmpty { element(item, "itunes:summary") }.ifEmpty { element(item, "content:encoded") },
            ),
            season = element(item, "itunes:season").toIntOrNull()?.coerceAtLeast(0) ?: 0,
            number = element(item, "itunes:episode").toIntOrNull()?.coerceAtLeast(0) ?: 0,
            bytes = Regex("\\blength\\s*=\\s*[\"'](\\d+)[\"']").find(enclosure)?.groupValues?.get(1)?.toLongOrNull()
                // Some feeds put a token figure here.
                ?.takeIf { it > 100_000 } ?: 0,
        )
    }
    return out
}

/** A feed's address as typed or pasted, made whole; null if it can't be one. */
internal fun feedAddress(typed: String): String? {
    val text = typed.trim().replaceFirst(Regex("^(feed|pcast|podcast):(//)?", RegexOption.IGNORE_CASE), "")
    if (text.isEmpty() || text.any { it.isWhitespace() }) return null
    val whole = if ("://" in text) text else "https://$text"
    val scheme = whole.substringBefore("://").lowercase()
    if (scheme != "http" && scheme != "https" || feedHost(whole).isEmpty()) return null
    return whole
}

/** Who a feed is from, for showing: the rest of an address can hold a subscriber's key. */
internal fun feedHost(address: String): String =
    address.substringAfter("://").takeWhile { it != '/' && it != '?' && it != '#' }.substringAfterLast('@')

/** The podcast a feed describes, or null if it has nothing that can be played. */
internal fun parseShow(xml: String, address: String): Show? {
    if (parseFeed(xml, 1).isEmpty()) return null
    val about = xml.substringBefore("<item")
    val art = Regex("<itunes:image\\b[^>]*\\bhref\\s*=\\s*[\"']([^\"']+)[\"']").find(about)?.groupValues?.get(1)
        ?.let(::unescape) ?: element(element(about, "image"), "url")
    return Show(
        element(about, "title").ifEmpty { feedHost(address) }, element(about, "itunes:author"), address,
        art.takeIf { it.startsWith("http") }.orEmpty(), byAddress = true,
    )
}

/** A podcast as its feed describes it. [latest] is the date of its first listed episode, empty if unknown. */
internal data class ShowAbout(val text: String, val episodes: Int, val latest: String)

internal fun parseAbout(xml: String): ShowAbout {
    // The podcast's own words are outside its episodes, nearly always before them.
    val own = xml.substringBefore("<item") + xml.substringAfterLast("</item>", "")
    val said = element(own, "description").ifEmpty { element(own, "itunes:summary") }.ifEmpty { element(own, "itunes:subtitle") }
    val episodes = parseFeed(xml, MAX_EPISODES)
    // Most feeds list the newest first; some the oldest.
    val latest = episodes.maxByOrNull { dateKey(it.date) }?.date.orEmpty()
    return ShowAbout(plainText(said), episodes.size, latest.takeIf { dateKey(it) > 0 }.orEmpty())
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

internal fun unescape(text: String): String = Regex("&(#x?[0-9a-fA-F]+|amp|lt|gt|quot|apos|nbsp);").replace(text) {
    when (val name = it.groupValues[1]) {
        "amp" -> "&"
        "lt" -> "<"
        "gt" -> ">"
        "quot" -> "\""
        "apos" -> "'"
        "nbsp" -> " "
        else -> {
            val code = if (name.startsWith("#x")) name.drop(2).toIntOrNull(16) else name.drop(1).toIntOrNull()
            code?.takeIf { c -> c in 1..0xFFFF }?.toChar()?.toString() ?: it.value
        }
    }
}
