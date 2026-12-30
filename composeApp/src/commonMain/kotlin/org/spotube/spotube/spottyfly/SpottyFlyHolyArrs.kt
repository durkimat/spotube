/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import co.touchlab.kermit.Logger
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentLength
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.httpMethod
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytesWriter
import io.ktor.server.routing.get
import io.ktor.server.routing.head
import io.ktor.server.routing.routing
import io.ktor.utils.io.copyTo
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okio.FileSystem
import okio.Path
import okio.SYSTEM
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.server.startServerWithPortFallback
import org.spotube.spotube.spottyfly.library.LibrarySource
import kotlin.random.Random
import kotlin.time.Clock

/** Stands for HolyArrs wherever a song's source is named. It is not a plugin. */
internal const val HOLYARRS_ID = "holyarrs"
internal const val HOLYARRS_NAME = "HolyArrs"

@Serializable
internal data class HolyAccount(
    val server: String = "",
    val apiKey: String = "",
    /** Part of every address this phone hands its own player, so other apps can't guess them. */
    val key: String = "",
) {
    val ready get() = server.isNotEmpty() && apiKey.isNotEmpty()
}

/** What came of trying the address and key. */
internal enum class HolyCheck { Ok, Refused, Unreachable, CannotAsk, CannotSave, NeedsApproval }

internal enum class HolyStage {
    /** To be asked for, once HolyArrs can be reached and will take it. */
    Queued,
    /** HolyArrs has been asked, and is looking for it. */
    Waiting,
    Arrived,
    /** It can't be told for sure which album this is, or HolyArrs won't take it. */
    Unmatched,
}

/** Why a wish isn't getting anywhere, in a form the screen can put into words. */
internal enum class HolySnag { None, NoArtist, NoAlbum, NoSong, LeftOut, Refused, Limit }

/** One album asked for, and the songs that made us ask. */
@Serializable
internal data class HolyWish(
    val id: String,
    val artist: String,
    val album: String,
    val image: String = "",
    val year: Int? = null,
    val songs: List<MetadataTrack> = emptyList(),
    /** Songs whose files are in the library. */
    val arrived: Set<String> = emptySet(),
    /** Songs downloaded one at a time, which no switched-on list will fetch on arrival. */
    val fetch: Set<String> = emptySet(),
    val stage: HolyStage = HolyStage.Queued,
    val snag: HolySnag = HolySnag.None,
    val mbid: String = "",
    val held: Int = 0,
    val total: Int = 0,
    val at: Long = 0,
    val nextTry: Long = 0,
    /** When it was first seen to have come. */
    val arrivedAt: Long = 0,
)

/** A song's file in the HolyArrs library, ready to be played. */
class SpottyFlyOwnedSong(val url: String, val copy: SpottyFlyCopy, val container: String, val bytes: Long = 0)

private const val HOLY_PORT = 14791

/**
 * The listener's own HolyArrs: plays what its library already holds and asks for what it doesn't.
 * Nothing waits for a request. The player is never given the key: it asks this phone, which adds it.
 */
internal class SpottyFlyHolyArrs(
    private val client: HttpClient,
    private val dir: Path,
    private val scope: CoroutineScope,
    private val online: () -> Boolean = { true },
    private val preferredPort: Int = HOLY_PORT,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    /** The way to it from away from home, over the listener's Tailscale network. */
    private val away: SpottyFlyTailnet? = null,
) {
    private val accountFile = dir / "holyarrs.json"
    private val wishesFile = dir / "holyarrs_wishes.json"
    private val log = Logger.withTag("SpottyFly")

    private val _account = MutableStateFlow(
        runCatching { json.decodeFromString<HolyAccount>(fileSystem.read(accountFile) { readUtf8() }) }
            .getOrDefault(HolyAccount())
    )
    val account: StateFlow<HolyAccount> = _account.asStateFlow()

    private val _reachable = MutableStateFlow(false)
    /** Whether HolyArrs answered when last asked. While it doesn't, no song waits for it. */
    val reachable: StateFlow<Boolean> = _reachable.asStateFlow()

    private val _wishes = MutableStateFlow(
        runCatching { json.decodeFromString(wishList, fileSystem.read(wishesFile) { readUtf8() }) }
            .getOrDefault(emptyList())
    )
    /** Newest first. */
    val wishes: StateFlow<List<HolyWish>> = _wishes.asStateFlow()
    private val changing = Mutex()

    /** Songs that were being waited for and have come, for whoever wants to download them. */
    var onArrived: suspend (songs: List<MetadataTrack>, fetch: Set<String>) -> Unit = { _, _ -> }

    /** The client that goes over Tailscale, while that is the way there. */
    private val detour = MutableStateFlow<HttpClient?>(null)
    private val http get() = detour.value ?: client
    private val _overTailscale = MutableStateFlow(false)
    /** Whether the way to it just now is over Tailscale, being away from home. */
    val overTailscale: StateFlow<Boolean> = _overTailscale.asStateFlow()

    private var artists: Map<String, List<Int>> = emptyMap()
    private class Shelf(val albums: List<HolyAlbum>, val at: Long, val tracks: MutableMap<Int, List<HolyTrack>> = HashMap())
    private val shelves = HashMap<Int, Shelf>()
    private val shelving = Mutex()

    /** What the files HolyArrs leaves unnamed turned out to be, by artist and file number. */
    private val sniffed = MutableStateFlow<Map<String, String>>(emptyMap())

    private var port = preferredPort
    private var serving = false
    private val starting = Mutex()
    private val wake = Channel<Unit>(Channel.CONFLATED)

    /** Keeps looking whether HolyArrs is there, sends what is queued and notices what has come. */
    fun start() {
        // Coming home or leaving it: which way is right is found out at once.
        away?.watch(::nudge)
        scope.launch {
            var silent = 0
            while (true) {
                val wait = try {
                    if (!_account.value.ready || !online()) {
                        _reachable.value = false
                        IDLE_MILLIS
                    } else {
                        serve()
                        if (refresh()) {
                            silent = 0
                            step()
                            if (_wishes.value.any { it.stage == HolyStage.Queued || it.stage == HolyStage.Waiting }) BUSY_MILLIS
                            else IDLE_MILLIS
                        } else (BUSY_MILLIS * ++silent).coerceAtMost(IDLE_MILLIS)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log.w { "HolyArrs: ${e::class.simpleName}" }
                    IDLE_MILLIS
                }
                withTimeoutOrNull(wait) { wake.receive() }
            }
        }
    }

    /** Looks again now: the connection has changed, say, or there is something new to ask for. */
    fun nudge() {
        wake.trySend(Unit)
    }

    /** Over Tailscale everything has further to go. */
    private fun patience(millis: Long) = if (detour.value != null) millis * 2 else millis

    /**
     * Asks [path] directly, and if that gets nowhere, over Tailscale. Whichever answers as HolyArrs does
     * is the way there from now on.
     */
    private suspend fun <T : Any> either(account: HolyAccount, take: (HttpStatusCode, JsonElement?) -> T?, path: String,
                                         vararg query: Pair<String, String>): T? {
        suspend fun by(through: HttpClient): T? = try {
            val (status, answer) = ask(path, *query, account = account, through = through)
            take(status, answer)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        by(client)?.let {
            detour.value = null
            _overTailscale.value = false
            away?.rest()
            return it
        }
        val round = away?.client(account.server) ?: return null
        return by(round)?.also {
            detour.value = round
            _overTailscale.value = true
        }
    }

    suspend fun connect(address: String, apiKey: String): HolyCheck {
        val key = _account.value.key.ifEmpty {
            Random.Default.nextBytes(16).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
        }
        val tried = HolyAccount(serverAddress(address), apiKey.trim(), key)
        val result = check(tried)
        // One that is only out of reach may well be right, so it is kept as typed.
        if (result != HolyCheck.Refused) {
            if (tried.server != _account.value.server) shelving.withLock {
                artists = emptyMap()
                shelves.clear()
            }
            _account.value = tried
            save(accountFile, json.encodeToString(HolyAccount.serializer(), tried))
            serve()
            if (result != HolyCheck.Unreachable) refresh()
            nudge()
        }
        return result
    }

    fun disconnect() {
        _account.value = HolyAccount(server = _account.value.server, key = _account.value.key)
        _reachable.value = false
        save(accountFile, json.encodeToString(HolyAccount.serializer(), _account.value))
    }

    private suspend fun check(account: HolyAccount): HolyCheck {
        // Anything but HolyArrs' own answers may be another device that has that address here.
        val (status, answer) = either(
            account,
            { status, answer ->
                (status to answer).takeIf {
                    status == HttpStatusCode.Unauthorized || status == HttpStatusCode.Forbidden ||
                        answer["role"].text().isNotEmpty()
                }
            },
            "/api/v1/auth/me",
        ) ?: return HolyCheck.Unreachable
        if (status == HttpStatusCode.Unauthorized || status == HttpStatusCode.Forbidden) return HolyCheck.Refused
        val role = answer["role"].text()
        if (!status.isSuccess() || role.isEmpty()) return HolyCheck.Unreachable
        if (role == "owner" || role == "admin") return HolyCheck.Ok
        val may = (answer["perms"] as? JsonArray).orEmpty().map { it.text() }
        return when {
            "save_files" !in may -> HolyCheck.CannotSave
            "ask" !in may -> HolyCheck.CannotAsk
            "auto_approve" !in may && "approve" !in may -> HolyCheck.NeedsApproval
            else -> HolyCheck.Ok
        }
    }

    // ---- What the library holds

    /** Reads which artists the library has, which also shows whether HolyArrs is there. */
    internal suspend fun refresh(): Boolean {
        val titles = either(
            _account.value,
            { status, answer -> (answer?.get("titles") as? JsonArray)?.takeIf { status.isSuccess() } },
            "/api/v1/titles", "kind" to "artist", "brief" to "1",
        )
        if (titles != null) artists = titles.mapNotNull { title ->
            val id = title["id"].whole() ?: return@mapNotNull null
            holyArtist(title["name"].text()) to id
        }.groupBy({ it.first }, { it.second })
        _reachable.value = titles != null
        return titles != null
    }

    /**
     * The file of [song] in the library, or null. Quick to say no: an artist the library hasn't got
     * is known without asking, and nothing is asked while HolyArrs is out of reach.
     */
    suspend fun find(song: MetadataTrack, patient: Boolean = false): SpottyFlyOwnedSong? {
        val place = holyPlace(song.id)
        if (!_account.value.ready || !_reachable.value || !online()) {
            if (place != null) log.i { "[Resolve ${song.id}] HolyArrs not asked: out of reach" }
            return null
        }
        if (place == null && song.artists.none { holyArtist(it.name) in artists }) return null
        var answered = false
        val found = withTimeoutOrNull(patience(if (patient) LOCAL_MILLIS * 3 else FIND_MILLIS)) {
            val owned = place?.let { placed(it, song) } ?: locate(song, song.album?.title, fresh = false)?.let { (artist, file) ->
                opened(artist, file, song)
                    // The file may have been swapped for a better one since the shelf was read.
                    ?: locate(song, song.album?.title, fresh = true)?.let { (a, f) -> opened(a, f, song) }
            }
            answered = true
            owned
        }
        // Too slow to play from: the songs after this one don't wait until it has been heard from again.
        // Nobody waits on a patient look, so being slow for one says nothing about playing.
        if (!answered && !patient) {
            log.i { "[Resolve ${song.id}] HolyArrs took too long to answer" }
            _reachable.value = false
            nudge()
        }
        return found
    }

    /** A song picked from the library itself, which needs no matching. */
    private suspend fun placed(place: HolyPlace, song: MetadataTrack): SpottyFlyOwnedSong? {
        for (fresh in listOf(false, true)) {
            val shelf = shelf(place.artist, fresh) ?: return null
            val album = shelf.albums.firstOrNull { it.id == place.album } ?: continue
            // The name as well: another pressing may have been chosen since, with its songs in another order.
            val file = tracks(shelf, album).firstOrNull { it.at == place.at && it.name == song.title }?.fileId ?: continue
            opened(place.artist, file, song)?.let { return it }
        }
        log.i { "[Resolve ${song.id}] HolyArrs has no playable file where this song was listed" }
        return null
    }

    /** Everything the library holds, to be shown. */
    fun library(): LibrarySource = HolyLibrarySource(
        read = { path, query ->
            // Not worth waiting on each of a thousand albums once it has stopped answering.
            check(_reachable.value) { "HolyArrs is out of reach" }
            checkNotNull(local(path, *query.toTypedArray())) { "HolyArrs gave no answer" }
        },
        picture = { "http://127.0.0.1:$port/${_account.value.key}/$it" },
    )

    /** The artist and file numbers of a song the library holds. */
    private suspend fun locate(song: MetadataTrack, albumName: String?, fresh: Boolean): Pair<Int, Int>? {
        for (artist in song.artists.flatMap { artists[holyArtist(it.name)].orEmpty() }.distinct()) {
            val shelf = shelf(artist, fresh) ?: continue
            // Its own album first, and only then a hits album or the like that has it too.
            val albums = shelf.albums.filter { it.held > 0 && it.id != null }
                .sortedByDescending { albumName != null && sameAlbum(albumName, it.name) }
            for (album in albums) {
                val track = holyFind(song, album, tracks(shelf, album), albumName)
                if (track?.fileId != null) return artist to track.fileId
            }
        }
        return null
    }

    private suspend fun shelf(artist: Int, fresh: Boolean): Shelf? = shelving.withLock {
        shelves[artist]?.takeIf { !fresh && now() - it.at < SHELF_MILLIS }?.let { return@withLock it }
        val answer = local("/api/v1/titles/$artist/albums") ?: return@withLock null
        val albums = (answer["albums"] as? JsonArray).orEmpty().map { album ->
            HolyAlbum(
                mbid = album["mbid"].text(), name = album["name"].text(), id = album["id"].whole(),
                kinds = kinds(album), year = year(album),
                held = (album["in_library"].whole() ?: 0), missing = (album["missing"].whole() ?: 0),
            )
        }
        Shelf(albums, now()).also { shelves[artist] = it }
    }

    private suspend fun tracks(shelf: Shelf, album: HolyAlbum): List<HolyTrack> {
        val id = album.id ?: return emptyList()
        shelving.withLock { shelf.tracks[id] }?.let { return it }
        val answer = local("/api/v1/albums/$id/tracks") ?: return emptyList()
        val tracks = (answer["tracks"] as? JsonArray).orEmpty().map { track ->
            HolyTrack(
                track["name"].text(), track["length_ms"].whole()?.toLong() ?: 0L,
                holyFile(track), holyAt(track),
            )
        }
        shelving.withLock { shelf.tracks[id] = tracks }
        return tracks
    }

    /** Asks about the file itself: that it is there, and how good it is. */
    private suspend fun opened(artist: Int, file: Int, song: MetadataTrack): SpottyFlyOwnedSong? = try {
        val account = _account.value
        http.prepareRequest("${account.server}/api/v1/titles/$artist/files/$file/save") {
            method = HttpMethod.Head
            header(API_KEY, account.apiKey)
            timeout { requestTimeoutMillis = patience(LOCAL_MILLIS) }
        }.execute { response ->
            val type = audioType(response) ?: if (response.status.isSuccess()) sniff(artist, file, response, song) else null
            if (!response.status.isSuccess() || type == null) {
                log.i { "[Resolve ${song.id}] HolyArrs file $file can't be played: ${response.status.value} ${response.contentType()}" }
                return@execute null
            }
            serve()
            val bytes = response.contentLength() ?: 0L
            val copy = spottyFlyFileCopy(type, bytes, song.durationMs)
            SpottyFlyOwnedSong(
                "http://127.0.0.1:$port/${account.key}/song/$artist/$file", copy.copy(pluginId = HOLYARRS_ID),
                container(type), bytes,
            )
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        lost(e)
        null
    }

    /** The kind of a file that neither its type nor its name gives away, told by how it begins. */
    private suspend fun sniff(artist: Int, file: Int, head: HttpResponse, song: MetadataTrack): String? {
        if (head.contentType()?.match(ContentType.Application.OctetStream) != true) return null
        sniffed.value["$artist/$file"]?.let { return it }
        val account = _account.value
        val start = http.prepareRequest("${account.server}/api/v1/titles/$artist/files/$file/save") {
            header(API_KEY, account.apiKey)
            header(HttpHeaders.Range, "bytes=0-${SNIFF_BYTES - 1}")
            timeout { requestTimeoutMillis = patience(LOCAL_MILLIS) }
        }.execute { response ->
            val bytes = ByteArray(SNIFF_BYTES)
            // Never more than these, whether or not the range was honoured.
            val body = response.bodyAsChannel()
            var read = 0
            while (response.status.isSuccess() && read < bytes.size) {
                val more = body.readAvailable(bytes, read, bytes.size - read)
                if (more < 0) break
                read += more
            }
            bytes.copyOf(read)
        }
        val type = sniffedType(start)
        if (type == null) {
            val named = head.headers[HttpHeaders.ContentDisposition]
            log.i {
                "[Resolve ${song.id}] HolyArrs file $file is of an unknown kind: name ends '${named?.let(::ending) ?: "(none sent)"}', " +
                    "begins ${start.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }}"
            }
        } else sniffed.update { it + ("$artist/$file" to type) }
        return type
    }

    // ---- Asking for what it doesn't hold

    /** Asks for the album [song] is on. [fetch]: it was wanted by itself, so it is to be downloaded on arrival. */
    suspend fun wish(song: MetadataTrack, albumName: String? = null, image: String = "", fetch: Boolean = false) {
        val album = song.album?.title?.ifBlank { null } ?: albumName?.ifBlank { null } ?: return
        val artist = (song.album?.artists.orEmpty() + song.artists)
            .firstOrNull { it.name.isNotBlank() && holyArtist(it.name) != "various artists" }?.name ?: return
        add(
            artist, album, song.album?.thumbnails?.firstOrNull()?.url ?: image,
            yearIn(song.album?.releaseDate), listOf(song), if (fetch) setOf(song.id) else emptySet(),
        )
    }

    suspend fun wishAlbum(artist: String, album: String, image: String, releaseDate: String?) {
        if (artist.isBlank() || album.isBlank() || holyArtist(artist) == "various artists") return
        add(artist, album, image, yearIn(releaseDate), emptyList(), emptySet())
    }

    private suspend fun add(
        artist: String, album: String, image: String, year: Int?, songs: List<MetadataTrack>, fetch: Set<String>,
    ) {
        if (!_account.value.ready) return
        val id = "${holyArtist(artist)}|${holyPlain(album)}"
        val changed = change { all ->
            val held = all.firstOrNull { it.id == id }
                ?: return@change listOf(HolyWish(id, artist, album, image, year, songs, fetch = fetch, at = now())) + all
            val fresh = songs.filter { song -> held.songs.none { it.id == song.id } }
            if (fresh.isEmpty() && (held.fetch + fetch).size == held.fetch.size) return@change all
            all.map {
                if (it.id != id) it else it.copy(
                    songs = it.songs + fresh, fetch = it.fetch + fetch,
                    // An album that has come is looked at again for a song nobody had asked about.
                    stage = if (it.stage == HolyStage.Arrived && fresh.isNotEmpty()) HolyStage.Waiting else it.stage,
                )
            }
        }
        if (changed) nudge()
    }

    /** Tries again with one that got nowhere. */
    suspend fun again(id: String) {
        change { all ->
            all.map { if (it.id == id) it.copy(stage = HolyStage.Queued, snag = HolySnag.None, nextTry = 0) else it }
        }
        nudge()
    }

    /** Takes one off the list here. HolyArrs keeps its request: this phone may not be the only one asking. */
    suspend fun forget(id: String) {
        change { all -> all.filter { it.id != id } }
    }

    /** Songs HolyArrs is expected to bring, by id: not worth trying elsewhere meanwhile. */
    fun awaited(): Set<String> {
        if (!_account.value.ready) return emptySet()
        return _wishes.value.filter { it.stage == HolyStage.Queued || it.stage == HolyStage.Waiting }
            .flatMapTo(HashSet()) { wish -> wish.songs.map { it.id }.filter { it !in wish.arrived } }
    }

    internal suspend fun step() {
        for (wish in _wishes.value.filter { it.stage == HolyStage.Queued && it.nextTry <= now() }.asReversed().take(AT_ONCE)) {
            // Already there, whoever asked for it: only a look is needed.
            if (look(wish)) continue
            val next = request(wish)
            put(next)
            if (next.snag == HolySnag.Limit) {
                change { all ->
                    all.map {
                        if (it.stage == HolyStage.Queued) it.copy(snag = HolySnag.Limit, nextTry = next.nextTry) else it
                    }
                }
                break
            }
        }
        for (wish in _wishes.value.filter { it.stage == HolyStage.Waiting }) look(wish)
        // One that has come stays for a week, counted from when it came.
        val time = now()
        change { all ->
            all.mapNotNull {
                when {
                    it.stage != HolyStage.Arrived -> if (it.arrivedAt == 0L) it else it.copy(arrivedAt = 0)
                    it.arrivedAt == 0L -> it.copy(arrivedAt = time)
                    time - it.arrivedAt > KEEP_MILLIS -> null
                    else -> it
                }
            }
        }
    }

    /** Notes what of [wish] the library holds. True if that settles it. */
    private suspend fun look(wish: HolyWish): Boolean {
        val ids = artists[holyArtist(wish.artist)].orEmpty()
        var album: HolyAlbum? = null
        for (artist in ids) {
            val albums = shelf(artist, fresh = true)?.albums ?: continue
            album = if (wish.mbid.isNotEmpty()) albums.firstOrNull { it.mbid == wish.mbid }
            else holyAlbum(wish.album, wish.year, albums.filter { it.held > 0 })
            if (album != null) break
        }
        val here = wish.songs.filter { locate(it, it.album?.title ?: wish.album, fresh = false) != null }
        // Half an answer says nothing about what isn't there.
        if (!_reachable.value) return false
        val arrived = wish.arrived + here.map { it.id }
        val fresh = here.filter { it.id !in wish.arrived }
        val whole = album != null && album.held > 0 && album.missing == 0
        val stage = when {
            wish.songs.isNotEmpty() && arrived.size == wish.songs.size && (whole || album == null) -> HolyStage.Arrived
            whole && wish.songs.all { it.id in arrived } -> HolyStage.Arrived
            // All of it is there, and the song isn't on it.
            whole -> HolyStage.Unmatched
            else -> wish.stage
        }
        put(
            wish.copy(
                arrived = arrived, stage = stage,
                snag = if (stage == HolyStage.Unmatched) HolySnag.NoSong else if (stage == HolyStage.Arrived) HolySnag.None else wish.snag,
                held = album?.held ?: wish.held, total = album?.let { it.held + it.missing } ?: wish.total,
            )
        )
        if (fresh.isNotEmpty()) onArrived(fresh, wish.fetch)
        return stage != wish.stage
    }

    /** Works out which album is meant and asks for it. */
    private suspend fun request(wish: HolyWish): HolyWish {
        fun later(millis: Long = RETRY_MILLIS) = wish.copy(nextTry = now() + millis)
        fun stuck(snag: HolySnag) = wish.copy(stage = HolyStage.Unmatched, snag = snag)
        try {
            val (status, people) = ask("/api/v1/artists/lookup", "term" to wish.artist, slow = true)
            if (!status.isSuccess()) return later()
            val named = (people["artists"] as? JsonArray).orEmpty()
                .filter { holyArtist(it["name"].text()) == holyArtist(wish.artist) }
                // Of several people with one name, whoever the library already has, then the best known.
                .sortedByDescending { it["title_id"].whole() != null }.take(NAMESAKES)
            if (named.isEmpty()) return stuck(HolySnag.NoArtist)

            var snag = HolySnag.NoAlbum
            for (person in named) {
                val artist = person["mbid"].text()
                val (found, detail) = ask("/api/v1/artists/lookup", "term" to "mbid:$artist", "albums" to "true", slow = true)
                if (!found.isSuccess()) return later()
                val albums = ((detail["artists"] as? JsonArray)?.firstOrNull()["ask_albums"] as? JsonArray).orEmpty().map {
                    HolyAlbum(
                        it["mbid"].text(), it["name"].text(), kinds = kinds(it), year = year(it),
                        leftOut = (it["left_out"] as? JsonPrimitive)?.content == "true",
                    )
                }
                val album = holyAlbum(wish.album, wish.year, albums) ?: continue
                if (album.leftOut) {
                    snag = HolySnag.LeftOut
                    continue
                }
                if (wish.songs.isNotEmpty()) {
                    val (seen, page) = ask("/api/v1/music/albums/${album.mbid}", "artist" to artist, slow = true)
                    if (!seen.isSuccess() && seen != HttpStatusCode.NotFound) return later()
                    val tracks = trackList(page)
                    if (tracks.isNotEmpty() && wish.songs.none { holyFind(it, album, tracks, album.name) != null }) {
                        snag = HolySnag.NoSong
                        continue
                    }
                }
                val body = buildJsonObject {
                    put("kind", "artist")
                    put("id", "mbid:$artist")
                    putJsonArray("albums") { add(album.mbid) }
                }
                var wait: Long? = null
                val (answer, _) = ask("/api/v1/asks", body = body, slow = true) { wait = it?.toLongOrNull() }
                val asked = wish.copy(mbid = album.mbid, snag = HolySnag.None)
                return when {
                    // A conflict means the library has it already, or never will: the next look tells.
                    answer.isSuccess() -> asked.copy(stage = HolyStage.Waiting)
                    answer == HttpStatusCode.Conflict -> {
                        refresh()
                        val known = artists[holyArtist(wish.artist)].orEmpty()
                            .any { id -> shelf(id, fresh = true)?.albums?.any { it.mbid == album.mbid && it.held + it.missing > 0 } == true }
                        if (known) asked.copy(stage = HolyStage.Waiting) else stuck(HolySnag.Refused)
                    }
                    answer == HttpStatusCode.TooManyRequests -> later(
                        (wait?.times(1_000) ?: RETRY_MILLIS).coerceIn(RETRY_MILLIS, DAY_MILLIS)
                    ).copy(snag = HolySnag.Limit)
                    answer == HttpStatusCode.Unauthorized || answer == HttpStatusCode.Forbidden -> stuck(HolySnag.Refused)
                    else -> later()
                }
            }
            return stuck(snag)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.w { "HolyArrs request put off: ${e::class.simpleName}" }
            return later()
        }
    }

    /** Every song on any edition of an album. */
    private fun trackList(page: JsonElement?): List<HolyTrack> {
        val lists = listOfNotNull(page["tracks"] as? JsonArray) +
            (page["editions"] as? JsonArray).orEmpty().mapNotNull { it["list"] as? JsonArray }
        return lists.flatten().map { HolyTrack(it["name"].text(), it["length_ms"].whole()?.toLong() ?: 0L, null) }.distinct()
    }

    private fun kinds(album: JsonElement) =
        ((album["secondary_types"] as? JsonArray).orEmpty().map { it.text() } + album["type"].text())
            .filterTo(HashSet()) { it.isNotEmpty() }

    private fun year(album: JsonElement) = yearIn(album["release_date"].text())

    private suspend fun change(how: (List<HolyWish>) -> List<HolyWish>): Boolean = changing.withLock {
        val next = how(_wishes.value).take(MOST)
        if (next == _wishes.value) return@withLock false
        _wishes.value = next
        save(wishesFile, json.encodeToString(wishList, next))
        true
    }

    /** Keeps what was found out about a wish, without losing songs added to it in the meantime. */
    private suspend fun put(wish: HolyWish) = change { all ->
        all.map { held ->
            if (held.id != wish.id) held
            else {
                val more = held.songs.filter { song -> wish.songs.none { it.id == song.id } }
                wish.copy(
                    songs = wish.songs + more, fetch = wish.fetch + held.fetch,
                    stage = if (more.isNotEmpty() && wish.stage == HolyStage.Arrived) HolyStage.Waiting else wish.stage,
                )
            }
        }
    }

    // ---- Talking to it

    private suspend fun local(path: String, vararg query: Pair<String, String>): JsonElement? = try {
        val (status, answer) = ask(path, *query)
        answer.takeIf { status.isSuccess() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        lost(e)
        null
    }

    private fun lost(e: Exception) {
        if (_reachable.value) log.i { "HolyArrs can't be reached: ${e::class.simpleName}" }
        _reachable.value = false
        nudge()
    }

    /** [slow] is for what HolyArrs has to look up on the internet. */
    private suspend fun ask(
        path: String,
        vararg query: Pair<String, String>,
        account: HolyAccount = _account.value,
        body: JsonObject? = null,
        slow: Boolean = false,
        through: HttpClient = http,
        retryAfter: (String?) -> Unit = {},
    ): Pair<HttpStatusCode, JsonElement?> {
        val response = through.request(account.server + path) {
            method = if (body == null) HttpMethod.Get else HttpMethod.Post
            header(API_KEY, account.apiKey)
            query.forEach { (name, value) -> parameter(name, value) }
            timeout { requestTimeoutMillis = if (slow) 60_000L else patience(LOCAL_MILLIS) }
            if (body != null) {
                contentType(ContentType.Application.Json)
                setBody(body.toString())
            }
        }
        retryAfter(response.headers[HttpHeaders.RetryAfter])
        return response.status to runCatching { json.parseToJsonElement(response.bodyAsText()) }.getOrNull()
    }

    private suspend fun serve() = starting.withLock {
        if (serving) return@withLock
        runCatching {
            // Only this phone can reach it.
            startServerWithPortFallback("127.0.0.1", preferredPort) {
                routing {
                    get("/{key}/song/{artist}/{file}") { pass(call) }
                    head("/{key}/song/{artist}/{file}") { pass(call) }
                    get("/{key}/art/{name}") {
                        val name = call.parameters["name"].orEmpty()
                        passPicture(call, if (PICTURE.matches(name)) "/api/v1/artwork/$name" else null)
                    }
                    get("/{key}/cover/{album}") {
                        passPicture(call, call.parameters["album"]?.toIntOrNull()?.let { "/api/v1/albums/$it/cover" })
                    }
                }
            }
        }.onSuccess {
            port = it.port
            serving = true
        }.onFailure { log.w(it) { "Couldn't start the HolyArrs relay" } }
    }

    private suspend fun pass(call: ApplicationCall) {
        val account = _account.value
        val artist = call.parameters["artist"]?.toIntOrNull()
        val file = call.parameters["file"]?.toIntOrNull()
        if (call.parameters["key"] != account.key || artist == null || file == null) {
            return call.respond(HttpStatusCode.NotFound)
        }
        if (!account.ready) return call.respond(HttpStatusCode.Unauthorized)
        val how = call.request.httpMethod
        http.prepareRequest("${account.server}/api/v1/titles/$artist/files/$file/save") {
            method = how
            header(API_KEY, account.apiKey)
            call.request.headers[HttpHeaders.Range]?.let { header(HttpHeaders.Range, it) }
            call.request.headers[HttpHeaders.IfRange]?.let { header(HttpHeaders.IfRange, it) }
        }.execute { response ->
            for (name in listOf(HttpHeaders.ContentRange, HttpHeaders.AcceptRanges, HttpHeaders.ETag, HttpHeaders.LastModified)) {
                response.headers[name]?.let { call.response.header(name, it) }
            }
            // Some kinds of music file come unnamed, and a download would turn those away.
            val type = (audioType(response) ?: sniffed.value["$artist/$file"])?.let(ContentType::parse)
                ?: response.contentType()
            if (how == HttpMethod.Head) {
                response.contentLength()?.let { call.response.header(HttpHeaders.ContentLength, it.toString()) }
                type?.let { call.response.header(HttpHeaders.ContentType, it.toString()) }
                call.respond(response.status)
            } else {
                call.respondBytesWriter(type, response.status, response.contentLength()) {
                    response.bodyAsChannel().copyTo(this)
                }
            }
        }
    }

    private suspend fun passPicture(call: ApplicationCall, path: String?) {
        val account = _account.value
        if (path == null || call.parameters["key"] != account.key || !account.ready) return call.respond(HttpStatusCode.NotFound)
        try {
            http.prepareRequest(account.server + path) {
                header(API_KEY, account.apiKey)
                timeout { requestTimeoutMillis = 4 * LOCAL_MILLIS }
            }.execute { response ->
                val type = response.contentType()
                if (!response.status.isSuccess() || type?.contentType != "image") return@execute call.respond(HttpStatusCode.NotFound)
                call.respondBytesWriter(type, response.status, response.contentLength()) { response.bodyAsChannel().copyTo(this) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Out of reach. A missing picture is no reason to say more.
            if (!call.response.isCommitted) call.respond(HttpStatusCode.BadGateway)
        }
    }

    private fun save(to: Path, text: String) {
        runCatching {
            fileSystem.createDirectories(dir)
            val part = dir / "${to.name}.part"
            fileSystem.write(part) { writeUtf8(text) }
            fileSystem.atomicMove(part, to)
        }.onFailure { log.w(it) { "Couldn't save ${to.name}" } }
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
        val wishList = ListSerializer(HolyWish.serializer())
        const val API_KEY = "X-Api-Key"
        val PICTURE = Regex("""[A-Za-z0-9_-]+\.[a-z]+""")
        const val LOCAL_MILLIS = 6_000L
        /** All a song may be held up for, on its way to being played. */
        const val FIND_MILLIS = 3_000L
        const val SNIFF_BYTES = 16
        const val SHELF_MILLIS = 10 * 60_000L
        const val BUSY_MILLIS = 60_000L
        const val IDLE_MILLIS = 5 * 60_000L
        const val RETRY_MILLIS = 10 * 60_000L
        const val DAY_MILLIS = 24 * 60 * 60_000L
        const val KEEP_MILLIS = 7 * DAY_MILLIS
        const val AT_ONCE = 3
        const val NAMESAKES = 3
        const val MOST = 500
    }
}

private fun plainType(type: String) = when (type) {
    "audio/x-flac" -> "audio/flac"
    "audio/mp3" -> "audio/mpeg"
    "audio/x-m4a", "audio/m4a" -> "audio/mp4"
    else -> type
}

/**
 * The kind of audio file [response] is, or null if it isn't one. HolyArrs only names FLAC, MP3 and
 * M4A; the others it sends as plain bytes, so those are told by the file's name.
 */
private fun audioType(response: HttpResponse): String? {
    val type = response.contentType()?.let { "${it.contentType}/${it.contentSubtype}" }.orEmpty()
    if (type.startsWith("audio/")) return plainType(type)
    if (type != "application/octet-stream") return null
    val named = response.headers[HttpHeaders.ContentDisposition].orEmpty()
    return when (ending(named)) {
        "ogg", "oga", "opus" -> "audio/ogg"
        "wav" -> "audio/wav"
        "aac" -> "audio/aac"
        "flac" -> "audio/flac"
        "mp3" -> "audio/mpeg"
        "m4a" -> "audio/mp4"
        else -> null
    }
}

private fun ending(disposition: String) =
    disposition.trimEnd(' ', '"', ';').substringAfterLast('.', "").lowercase().take(8)

/** What a file that begins like [start] is, for the kinds this phone can play. */
internal fun sniffedType(start: ByteArray): String? {
    fun at(from: Int, mark: String) =
        start.size >= from + mark.length && mark.indices.all { start[from + it] == mark[it].code.toByte() }
    fun byte(at: Int) = start.getOrNull(at)?.toInt()?.and(0xff) ?: -1
    return when {
        at(0, "fLaC") -> "audio/flac"
        at(0, "OggS") -> "audio/ogg"
        at(0, "RIFF") && at(8, "WAVE") -> "audio/wav"
        at(4, "ftyp") -> "audio/mp4"
        at(0, "ID3") -> "audio/mpeg"
        // A frame of AAC, or one of MP3, with no tag in front.
        byte(0) == 0xff && byte(1) and 0xf6 == 0xf0 -> "audio/aac"
        byte(0) == 0xff && byte(1) and 0xe6 == 0xe2 -> "audio/mpeg"
        else -> null
    }
}

private fun container(type: String) = when (type) {
    "audio/mpeg" -> "mp3"
    "audio/mp4" -> "m4a"
    else -> type.substringAfter('/')
}

private fun yearIn(date: String?) = date?.let { Regex("""\b(\d{4})""").find(it) }?.groupValues?.get(1)?.toIntOrNull()

private operator fun JsonElement?.get(name: String): JsonElement? = (this as? JsonObject)?.get(name)

private fun JsonElement?.text(): String = (this as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()

/** The file a song is played from, or null while the library hasn't got it. */
internal fun holyFile(track: JsonElement): Int? =
    (track["slots"] as? JsonArray).orEmpty().firstNotNullOfOrNull { it["file_id"].whole() }

/** Where on its album a song is. */
internal fun holyAt(track: JsonElement): String = "${track["disc"].whole() ?: 1}:${track["number"].whole() ?: 0}"

private fun JsonElement?.whole(): Int? = (this as? JsonPrimitive)?.content?.toIntOrNull()
