/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.takeWhile
import androidx.datastore.preferences.core.Preferences
import co.touchlab.kermit.Logger
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okio.FileSystem
import okio.Path
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.audioplayer.AudioPlayerQueue
import org.spotube.spotube.core.audioplayer.QueueEntry
import org.spotube.spotube.modules.blacklist.BlacklistRepository
import org.spotube.spotube.modules.search.SearchRepository
import kotlin.time.Clock

/** A song ListenBrainz suggests, known only by name. */
@Serializable
internal data class Wanted(val title: String, val artist: String)

@Serializable
internal data class Mix(val name: String, val songs: List<Wanted>)

/** Whose listening to go by, and which server holds it. */
@Serializable
internal data class Listener(val name: String, val server: String = OFFICIAL_SERVER)

@Serializable
internal data class ForYouSaved(
    /** Chosen before Home could be edited: it now starts the suggestions switched off. */
    val hideShared: Boolean = false,
    val listener: Listener? = null,
    val fetchedAt: Long = 0,
    val mixes: List<Mix> = emptyList(),
)

internal data class ForYouState(
    val saved: ForYouSaved = ForYouSaved(),
    val loading: Boolean = false,
    val failed: Boolean = false,
    /** The mix whose songs are being looked for, and one that none could be found for. */
    val starting: String? = null,
    val empty: String? = null,
)

internal const val OFFICIAL_SERVER = "https://api.listenbrainz.org"
private const val STALE_MS = 6 * 60 * 60 * 1000L
/** ListenBrainz asks for no more than one request a second. */
private const val PAUSE_MS = 1_100L
private const val MAX_MIXES = 4
private val json = Json { ignoreUnknownKeys = true }

private fun JsonElement?.obj() = this as? JsonObject
private fun JsonElement?.array() = (this as? JsonArray).orEmpty()
private fun JsonElement?.text() = (this as? JsonPrimitive)?.content.orEmpty()

/** The playlists made for someone, newest of each kind: what to call it and its id. */
internal fun parseMadeFor(body: String): List<Pair<String, String>> =
    json.parseToJsonElement(body).obj()?.get("playlists").array()
        .mapNotNull { it.obj()?.get("playlist").obj() }
        .sortedByDescending { it["date"].text() }
        .map { playlist ->
            playlist["title"].text().substringBefore(" for ").trim() to
                playlist["identifier"].text().trimEnd('/').substringAfterLast('/')
        }
        .filter { (name, id) -> name.isNotBlank() && id.isNotBlank() }
        .distinctBy { it.first }
        .take(MAX_MIXES)

internal fun parsePlaylist(body: String): List<Wanted> =
    json.parseToJsonElement(body).obj()?.get("playlist").obj()?.get("track").array()
        .mapNotNull { it.obj() }
        .map { Wanted(it["title"].text(), it["creator"].text()) }
        .filter { it.title.isNotBlank() && it.artist.isNotBlank() }

private val extras = Regex("""\s*(\(.*?\)|\[.*?]| - .*$|\bfeat\..*$)""")
private val joins = Regex("""\s*(,|&|\bfeat\.?\b|\bft\.?\b|\bwith\b|\band\b)\s*""", RegexOption.IGNORE_CASE)

private fun plain(text: String) = text.lowercase().filter(Char::isLetterOrDigit)
private fun plainTitle(title: String) = plain(title.replace(extras, "")).ifEmpty { plain(title) }

/** The first of [found] that is the [wanted] song: the same title, by one of the same artists. */
internal fun matchSong(wanted: Wanted, found: List<MetadataTrack>): MetadataTrack? {
    val title = plainTitle(wanted.title)
    val artists = (wanted.artist.split(joins) + wanted.artist).map(::plain).filter { it.isNotEmpty() }.toSet()
    return found.firstOrNull { track ->
        plainTitle(track.title) == title && track.artists.any { plain(it.name) in artists }
    }
}

/** Who the bundled plugin's saved sign-in is, or null if it can't be read. */
internal fun parseListener(saved: String): Listener? = runCatching {
    val fields = json.parseToJsonElement(saved).obj()
    val name = fields?.get("username").text().ifBlank { return null }
    val server = fields?.get("lbUrl").text().trimEnd('/').removeSuffix("/1")
    Listener(name, server.ifBlank { OFFICIAL_SERVER })
}.getOrNull()

/**
 * Mixes from the listener's own ListenBrainz history, so that a shared music account doesn't decide
 * what is suggested. Only public information is read, by name: never the sign-in token.
 */
internal class SpottyFlyForYou(
    private val client: HttpClient,
    private val pluginData: suspend () -> Preferences,
    private val search: SearchRepository,
    private val queue: AudioPlayerQueue,
    private val blacklist: BlacklistRepository,
    private val file: Path,
    private val scope: CoroutineScope,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
    /** Notes that a mix was chosen, before its first song is queued. */
    private val noted: (id: String, title: String) -> Unit = { _, _ -> },
) {
    private val _state = MutableStateFlow(
        ForYouState(runCatching { json.decodeFromString<ForYouSaved>(fileSystem.read(file) { readUtf8() }) }.getOrDefault(ForYouSaved()))
    )
    val state: StateFlow<ForYouState> = _state.asStateFlow()
    private val fetching = Mutex()
    private var playing: Job? = null

    /** Looks again if what is held is old, someone else's, or [force] is set. */
    suspend fun refresh(force: Boolean = false) = fetching.withLock {
        val who = listener()
        val held = _state.value.saved
        if (who != held.listener) keep { it.copy(listener = who, fetchedAt = 0, mixes = emptyList()) }
        if (who == null) return@withLock
        val now = Clock.System.now().toEpochMilliseconds()
        if (!force && now - _state.value.saved.fetchedAt < STALE_MS && !_state.value.failed) return@withLock
        _state.value = _state.value.copy(loading = true, failed = false)
        try {
            val mixes = fetch(who)
            keep { it.copy(fetchedAt = now, mixes = mixes) }
            _state.value = _state.value.copy(loading = false)
        } catch (e: CancellationException) {
            _state.value = _state.value.copy(loading = false)
            throw e
        } catch (e: Exception) {
            Logger.withTag("SpottyFly").w(e) { "Couldn't ask ListenBrainz" }
            _state.value = _state.value.copy(loading = false, failed = true)
        }
    }

    private suspend fun listener(): Listener? {
        val stored = pluginData().asMap().entries.associate { it.key.name to it.value as? String }
        // The one that comes with the app keeps its sign-in as one entry. Only the name and server are read.
        stored["$BRAINZ_ID:lb_creds"]?.let(::parseListener)?.let { return it }
        val (key, name) = stored.entries.firstOrNull { it.key.endsWith(":listenbrainz.username") && !it.value.isNullOrBlank() }
            ?: return null
        val server = stored[key.removeSuffix("username") + "api_base_url"]
        return Listener(name!!, server?.takeIf { it.isNotBlank() } ?: OFFICIAL_SERVER)
    }

    private suspend fun fetch(who: Listener): List<Mix> {
        val api = who.server.trimEnd('/') + "/1"
        val user = who.name.encodeURLPathPart()
        val mixes = mutableListOf<Mix>()
        val made = ask("$api/user/$user/playlists/createdfor?count=25")?.let(::parseMadeFor).orEmpty()
        for ((name, id) in made) {
            val songs = ask("$api/playlist/${id.encodeURLPathPart()}")?.let(::parsePlaylist).orEmpty()
            if (songs.isNotEmpty()) mixes += Mix(name, songs)
        }
        return mixes
    }

    /** The answer, or null when there is nothing to give yet. */
    private suspend fun ask(url: String): String? {
        delay(PAUSE_MS)
        val response = client.get(url) {
            header(HttpHeaders.UserAgent, "SpottyFly/$SPOTTYFLY_BUILD ( https://github.com/durkimat/spotube )")
        }
        if (response.status.value == 204) return null
        check(response.status.isSuccess()) { "ListenBrainz answered ${response.status.value}" }
        return response.bodyAsText()
    }

    /** Plays a mix, finding its songs in the music service as it goes. */
    fun play(mix: Mix) = start(mix.name, mix.name) {
        flow { mix.songs.forEach { wanted -> find(wanted)?.let { emit(it) } } }
    }

    /** Plays one made on the phone, known by [id] and shown as [title]. */
    fun play(id: String, title: String, songs: suspend () -> List<MetadataTrack>) =
        start(id, title) { flow { songs().shuffled().forEach { emit(it) } } }

    private fun start(id: String, title: String, songs: () -> Flow<MetadataTrack>) {
        playing?.cancel()
        playing = scope.launch {
            _state.value = _state.value.copy(starting = id, empty = null)
            val blockedTracks = blacklist.blacklistedTracks.first().mapTo(HashSet()) { it.id }
            val blockedArtists = blacklist.blacklistedArtists.first().mapTo(HashSet()) { it.id }
            val added = HashSet<String>()
            var head: String? = null
            songs().filter { found ->
                found.id !in blockedTracks && found.artists.none { it.id in blockedArtists } && added.add(found.id)
            }.takeWhile { track ->
                val entry = QueueEntry.StreamingTrack(track = track, url = "")
                if (head == null) {
                    noted(id, title)
                    queue.load(listOf(entry), autoPlay = true)
                    head = track.id
                    _state.value = _state.value.copy(starting = null)
                    true
                } else {
                    // Something else has been put on since: leave it alone.
                    val first = queue.getQueue().firstOrNull() as? QueueEntry.StreamingTrack
                    (first?.track?.id == head).also { if (it) queue.addToQueue(entry) }
                }
            }.collect()
            if (head == null) _state.value = _state.value.copy(starting = null, empty = id)
        }
    }

    private suspend fun find(wanted: Wanted): MetadataTrack? = try {
        // Some catalogues only search titles, so that is tried on its own too.
        suspend fun look(query: String) = matchSong(wanted, search.searchTracks(query).items.map { it.data })
        look("${wanted.title} ${wanted.artist}") ?: look(wanted.title)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Logger.withTag("SpottyFly").d(e) { "Couldn't look for a suggested song" }
        null
    }

    private fun keep(change: (ForYouSaved) -> ForYouSaved) {
        val next = change(_state.value.saved)
        _state.value = _state.value.copy(saved = next)
        runCatching {
            file.parent?.let(fileSystem::createDirectories)
            fileSystem.write(file) { writeUtf8(json.encodeToString(ForYouSaved.serializer(), next)) }
        }
    }
}
