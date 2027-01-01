/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.TimeSource
import org.spotube.plugin_interfaces.plugin_apis.metadata.album.MetadataAlbum
import org.spotube.plugin_interfaces.plugin_apis.metadata.artist.MetadataArtist
import org.spotube.plugin_interfaces.plugin_apis.metadata.common.PaginationStrategy
import org.spotube.plugin_interfaces.plugin_apis.metadata.search.MetadataSearchResult
import org.spotube.plugin_interfaces.plugin_apis.metadata.search.MetadataSupportedSearchType
import org.spotube.spotube.core.zipline.PluginService
import org.spotube.spotube.core.zipline.PluginServiceScope
import org.spotube.spotube.spottyfly.library.CombinedLibrary

/** The kinds of thing a music service can be searched for. */
internal enum class MusicKind { Tracks, Artists, Albums, Playlists }

/** One thing found, and who has it; [source] is blank where the library knows better, [also] who else. */
internal data class Hit(val source: String, val result: MetadataSearchResult, val also: List<String> = emptyList())

internal val MetadataSearchResult.searchKind: MusicKind?
    get() = when (this) {
        is MetadataSearchResult.Track -> MusicKind.Tracks
        is MetadataSearchResult.Artist -> MusicKind.Artists
        is MetadataSearchResult.Album -> MusicKind.Albums
        is MetadataSearchResult.Playlist -> MusicKind.Playlists
        is MetadataSearchResult.User -> null
    }

internal val MetadataSearchResult.name: String
    get() = when (this) {
        is MetadataSearchResult.Track -> data.title
        is MetadataSearchResult.Artist -> data.name
        is MetadataSearchResult.Album -> data.title
        is MetadataSearchResult.Playlist -> data.title
        is MetadataSearchResult.User -> data.username
    }

private val LENGTH = Regex("""\d{1,2}(:\d\d)+""")

/** A mixed search can read a song's length as its artist; such a song is asked for again by itself. */
internal fun MetadataSearchResult.hasLengthForArtist(): Boolean =
    this is MetadataSearchResult.Track && data.artists.any { LENGTH.matches(it.name.trim()) }

/** Letters and figures only, so that the same name written two ways is one. */
internal fun plainName(text: String): String = text.lowercase().filter { it.isLetterOrDigit() }

/** What makes two answers the same thing. Playlists are never taken for one another. */
private fun sameness(result: MetadataSearchResult): List<String> = when (result) {
    is MetadataSearchResult.Track -> listOf(
        "t:${result.data.id}",
        "t=${plainName(result.data.title)}|${plainName(result.data.artists.firstOrNull()?.name.orEmpty())}",
    )
    is MetadataSearchResult.Artist -> listOf("r:${result.data.id}", "r=${plainName(result.data.name)}")
    is MetadataSearchResult.Album -> listOf(
        "a:${result.data.id}",
        "a=${plainName(result.data.title)}|${plainName(result.data.artists.firstOrNull()?.name.orEmpty())}",
    )
    is MetadataSearchResult.Playlist -> listOf("p:${result.data.id}")
    is MetadataSearchResult.User -> listOf("u:${result.data.id}")
}

/**
 * [found] with what is new in [more] put after it, so that nothing already on screen moves. What is there
 * already notes who else has it.
 */
internal fun withNew(found: List<Hit>, more: List<Hit>): List<Hit> {
    val all = found.toMutableList()
    val at = HashMap<String, Int>()
    all.forEachIndexed { index, hit -> sameness(hit.result).forEach { at[it] = index } }
    more.forEach { hit ->
        val keys = sameness(hit.result)
        val same = keys.firstNotNullOfOrNull { at[it] }
        if (same == null) {
            all += hit
            keys.forEach { at[it] = all.lastIndex }
        } else {
            val held = all[same]
            if (held.source.isNotBlank() && hit.source.isNotBlank() && hit.source != held.source && hit.source !in held.also) {
                all[same] = held.copy(also = held.also + hit.source)
            }
        }
    }
    return all
}

/**
 * The one thing most likely meant: an artist of that very name, then anything of that very name,
 * then an artist whose name has it, then whatever came first.
 */
internal fun bestMatch(term: String, found: List<Hit>): Hit? {
    val wanted = plainName(term)
    if (wanted.isEmpty()) return found.firstOrNull()
    fun named(hit: Hit) = plainName(hit.result.name) == wanted
    return found.firstOrNull { it.result is MetadataSearchResult.Artist && named(it) }
        ?: found.firstOrNull(::named)
        ?: found.firstOrNull { it.result is MetadataSearchResult.Artist && wanted in plainName(it.result.name) }
        ?: found.firstOrNull { it.result is MetadataSearchResult.Track }
        ?: found.firstOrNull()
}

/** The listener's own list or download whose name has every word of [term]. */
internal fun nameHas(name: String, term: String): Boolean =
    term.split(' ').filter { it.isNotBlank() }.all { name.contains(it, ignoreCase = true) }

/** What the library on the phone holds under [term], whichever service it came from. */
internal fun libraryHits(library: CombinedLibrary?, term: String): List<Hit> {
    if (library == null || term.isBlank()) return emptyList()
    val tracks = library.searchTracks(term).map { Hit(library.sourcesOf(it.id).firstOrNull().orEmpty(), MetadataSearchResult.Track(it)) }
    val artists = library.artists.filter { nameHas(it.name, term) }
        .map { Hit("", MetadataSearchResult.Artist(MetadataArtist.Basic(it.id, it.name, it.thumbnails, it.externalUri))) }
    val albums = library.albums.filter { nameHas(it.album.title, term) || it.album.artists.any { a -> nameHas(a.name, term) } }
        .map { held ->
            val a = held.album
            Hit("", MetadataSearchResult.Album(MetadataAlbum.Basic(a.id, a.title, a.description, a.thumbnails, a.albumType, a.artists, a.externalUri)))
        }
    val playlists = library.playlists.filter { nameHas(it.playlist.title, term) }
        .map { Hit("", MetadataSearchResult.Playlist(it.playlist)) }
    return tracks + artists + albums + playlists
}

/** Where the music search has got to. */
internal data class MusicFound(
    val term: String = "",
    val hits: List<Hit> = emptyList(),
    /** Services still being asked for the first time. */
    val asking: Boolean = false,
    /** What went wrong, where a service couldn't answer. */
    val error: String? = null,
    /** What can still be asked for more of. */
    val more: Set<MusicKind> = emptySet(),
    val fetching: Set<MusicKind> = emptySet(),
) {
    fun of(kind: MusicKind) = hits.filter { it.result.searchKind == kind }
}

private const val PATIENCE_MS = 20_000L
/** How long the first answer waits for the others, so that they can be shown together. */
private const val TOGETHER_MS = 800L

/**
 * One search over every music service that is on. A service that fails or hangs is left out, and never
 * holds the others up.
 */
internal class SpottyFlySearcher(
    private val sources: suspend () -> List<PluginService>,
    private val call: suspend (suspend () -> Any?) -> Any?,
    private val library: suspend () -> CombinedLibrary?,
    private val foreign: SpottyFlyForeign?,
    private val scope: CoroutineScope,
) {
    private val _found = MutableStateFlow(MusicFound())
    val found: StateFlow<MusicFound> = _found.asStateFlow()

    /** Everything being asked for the present words; a new search stops all of it. */
    private var session: CoroutineScope = fresh()
    private var asked: Triple<String, Boolean, String>? = null

    private fun fresh() = CoroutineScope(scope.coroutineContext + Job(scope.coroutineContext[Job]))

    /** For each kind asked for on its own: where each service's next page starts. */
    private val pages = HashMap<MusicKind, Map<String, PaginationStrategy>>()

    /** The same rule as Home: [call] changes thread, and only then is the plugin touched. */
    @Suppress("UNCHECKED_CAST")
    private suspend fun <T> inside(service: PluginService, block: suspend PluginServiceScope.() -> T): T =
        call { service.use(block) } as T

    /**
     * With no [online] nothing is asked: the listener's own things and downloads are all there is. [via] is
     * the service being browsed, so that changing it asks again.
     */
    fun search(term: String, online: Boolean, via: String = "", force: Boolean = false) {
        val wanted = Triple(term, online, via)
        if (!force && wanted == asked) return
        asked = wanted
        session.cancel()
        session = fresh()
        pages.clear()
        if (term.isBlank() || !online) {
            _found.value = MusicFound(term)
            return
        }
        _found.value = MusicFound(term, asking = true)
        session.launch {
            val held = libraryHits(library(), term)
            _found.update { it.copy(hits = held) }
            val services = sources()
            val waiting = mutableListOf<Hit>()
            var together = true
            var error: String? = null
            coroutineScope {
                fun show() {
                    val ready = waiting.toList()
                    waiting.clear()
                    _found.update { it.copy(hits = withNew(it.hits, ready)) }
                }
                val patience = launch {
                    delay(TOGETHER_MS)
                    together = false
                    show()
                }
                coroutineScope {
                    services.forEach { service ->
                        launch {
                            try {
                                val started = TimeSource.Monotonic.markNow()
                                val answer = withTimeoutOrNull(PATIENCE_MS) { first(service, term) }
                                // How long each took, never what was asked for.
                                Logger.withTag("SpottyFly").i {
                                    "Search: ${service.pluginId} " + (answer?.let { "gave ${it.size}" } ?: "gave up") +
                                        " after ${started.elapsedNow().inWholeMilliseconds} ms"
                                }
                                waiting += answer.orEmpty()
                                if (!together) show()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Throwable) {
                                Logger.withTag("SpottyFly").d(e) { "A source couldn't be searched" }
                                error = error ?: e.message
                            }
                        }
                    }
                }
                patience.cancel()
                show()
            }
            _found.update {
                it.copy(asking = false, error = error, more = if (services.isEmpty()) emptySet() else MusicKind.entries.toSet())
            }
        }
    }

    private suspend fun first(service: PluginService, term: String): List<Hit> {
        val results = inside(service) {
            val kinds = metadataSearchAPI.supportedSearchTypes
            if (MetadataSupportedSearchType.ALL in kinds) {
                val mixed = metadataSearchAPI.search(term)
                if (MetadataSupportedSearchType.TRACK !in kinds || mixed.none { it.hasLengthForArtist() }) mixed
                else mixed.filterNot { it is MetadataSearchResult.Track } +
                    metadataSearchAPI.searchTracks(term, null).items
            } else buildList {
                if (MetadataSupportedSearchType.TRACK in kinds) addAll(metadataSearchAPI.searchTracks(term, null).items)
                if (MetadataSupportedSearchType.ARTIST in kinds) addAll(metadataSearchAPI.searchArtists(term, null).items)
                if (MetadataSupportedSearchType.ALBUM in kinds) addAll(metadataSearchAPI.searchAlbums(term, null).items)
                if (MetadataSupportedSearchType.PLAYLIST in kinds) addAll(metadataSearchAPI.searchPlaylists(term, null).items)
            }
        }
        return noted(service.pluginId, results)
    }

    /** Remembers who sent what, so that opening it asks them. */
    private fun noted(source: String, results: List<MetadataSearchResult>): List<Hit> {
        foreign?.noteSongs(results.filterIsInstance<MetadataSearchResult.Track>().map { it.data }, source)
        foreign?.note(
            results.flatMap { result ->
                when (result) {
                    is MetadataSearchResult.Track -> listOfNotNull(result.data.album?.id) + result.data.artists.map { it.id }
                    is MetadataSearchResult.Artist -> listOf(result.data.id)
                    is MetadataSearchResult.Album -> listOf(result.data.id)
                    is MetadataSearchResult.Playlist -> listOf(result.data.id)
                    is MetadataSearchResult.User -> emptyList()
                }
            },
            source,
        )
        return results.filter { it.searchKind != null }.map { Hit(source, it) }
    }

    /** The next page of one kind from every service that has one. */
    fun more(kind: MusicKind) {
        val now = _found.value
        if (now.asking || kind !in now.more || kind in now.fetching) return
        _found.update { it.copy(fetching = it.fetching + kind) }
        session.launch {
            val wanted = pages[kind]
            val next = HashMap<String, PaginationStrategy>()
            val answers = mutableListOf<List<Hit>>()
            coroutineScope {
                sources().filter { wanted == null || it.pluginId in wanted }.forEach { service ->
                    launch {
                        runCatchingNotCancelled {
                            withTimeoutOrNull(PATIENCE_MS) { page(service, now.term, kind, wanted?.get(service.pluginId)) }
                        }?.let { (hits, after) ->
                            answers += hits
                            after?.let { next[service.pluginId] = it }
                        }
                    }
                }
            }
            pages[kind] = next
            _found.update {
                it.copy(
                    hits = withNew(it.hits, inTurn(answers)),
                    fetching = it.fetching - kind,
                    more = if (next.isEmpty()) it.more - kind else it.more,
                )
            }
        }
    }

    private suspend fun page(
        service: PluginService, term: String, kind: MusicKind, at: PaginationStrategy?,
    ): Pair<List<Hit>, PaginationStrategy?> {
        val wanted = when (kind) {
            MusicKind.Tracks -> MetadataSupportedSearchType.TRACK
            MusicKind.Artists -> MetadataSupportedSearchType.ARTIST
            MusicKind.Albums -> MetadataSupportedSearchType.ALBUM
            MusicKind.Playlists -> MetadataSupportedSearchType.PLAYLIST
        }
        val (results, after) = inside(service) {
            if (wanted !in metadataSearchAPI.supportedSearchTypes) return@inside emptyList<MetadataSearchResult>() to null
            when (kind) {
                MusicKind.Tracks -> metadataSearchAPI.searchTracks(term, at).let { it.items to it.nextPagination }
                MusicKind.Artists -> metadataSearchAPI.searchArtists(term, at).let { it.items to it.nextPagination }
                MusicKind.Albums -> metadataSearchAPI.searchAlbums(term, at).let { it.items to it.nextPagination }
                MusicKind.Playlists -> metadataSearchAPI.searchPlaylists(term, at).let { it.items to it.nextPagination }
            }
        }
        return noted(service.pluginId, results) to after
    }
}
