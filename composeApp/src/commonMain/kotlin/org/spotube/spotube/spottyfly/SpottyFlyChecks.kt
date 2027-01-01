/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.spotube.modules.plugin.AI_DJ_PLUGIN
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okio.FileSystem
import okio.Path
import okio.SYSTEM
import org.spotube.plugin_interfaces.plugin_apis.audio.AudioSource
import org.spotube.plugin_interfaces.plugin_apis.audio.AudioStream
import org.spotube.plugin_interfaces.plugin_apis.metadata.artist.MetadataArtist
import org.spotube.plugin_interfaces.plugin_apis.metadata.common.PaginationResult
import org.spotube.plugin_interfaces.plugin_apis.metadata.common.PaginationStrategy
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.diagnostics.LogRedactor
import org.spotube.spotube.modules.plugin.APPLE_PODCASTS_PLUGIN
import org.spotube.spotube.modules.plugin.AUDIOBOOKSHELF_PLUGIN
import org.spotube.spotube.modules.plugin.HOLYARRS_PLUGIN
import org.spotube.spotube.modules.plugin.PODCAST_INDEX_PLUGIN
import org.spotube.spotube.modules.plugin.PluginAbility
import org.spotube.spotube.modules.plugin.TAILSCALE_PLUGIN
import org.spotube.spotube.modules.plugin.PluginEntry
import org.spotube.spotube.modules.plugin.PluginManager
import org.spotube.spotube.modules.plugin.PluginManagerStates
import org.spotube.spotube.modules.plugin.isBuiltIn
import org.spotube.spotube.spottyfly.library.LibrarySource
import org.spotube.spotube.spottyfly.library.MAX_PLAYLIST_TRACKS
import org.spotube.spotube.spottyfly.library.PluginLibrarySource
import org.spotube.spotube.spottyfly.library.readAll
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

private const val NAMES_SHOWN = 30
private const val PLAYLISTS_SHOWN = 100
private const val PLAYLISTS_OPENED = 10
private const val ALBUMS_OPENED = 3
private const val FRESH_MILLIS = 60 * 60 * 1000L
private const val SEARCH_WORDS = "Here Comes the Sun Beatles"

/** Playback sources checked besides the built-in and bundled ones. Others are only named. */
private val ALSO_CHECKED = setOf("SoundCloud Audio")

/** These can't be asked anything until the listener's own server is set up. */
private val NEEDS_A_SERVER = setOf("Jellyfin", "Music Assistant")

private val wellKnown = MetadataTrack(
    id = "spottyfly-check", title = "Here Comes the Sun", durationMs = 185_000, trackNumber = null, discNumber = null,
    artists = listOf(MetadataArtist.Basic("spottyfly-check", "The Beatles", emptyList(), null)), album = null,
    thumbnails = null, explicit = null, popularity = null, isrcCode = null, externalUri = null,
)

/**
 * The text of a run. Names of songs and playlists are kept, as the report is for seeing what a
 * source gives; errors are redacted like the log, as they can carry what a server sent.
 */
internal class CheckReport(
    private val changed: (List<String>) -> Unit = {},
    private val health: SpottyFlyHealth? = null,
) {
    /** What the next steps say about, for the status lights. */
    var about: Pair<String, HealthAspect>? = null
    private val lines = mutableListOf<String>()
    private val redactor = LogRedactor(hideServers = true)

    fun line(text: String) {
        lines += text
        changed(lines.toList())
    }

    fun text() = lines.joinToString("\n")

    fun error(e: Throwable): String = redactor.redact(
        (e.message ?: e::class.simpleName.orEmpty()).lineSequence().filter { it.isNotBlank() }.take(3)
            .joinToString(" ") { it.trim() },
    ).take(300)

    /** Runs one step, saying how long it took or why it failed. One failure never stops the rest. */
    suspend fun <T> step(name: String, limit: Duration = 60.seconds, run: suspend () -> T, show: (T) -> String): T? {
        val started = TimeSource.Monotonic.markNow()
        fun took() = "${started.elapsedNow().inWholeMilliseconds / 100 / 10.0} s"
        return try {
            withTimeout(limit) { run() }.also { result ->
                line("  $name: ${show(result)} (${took()})")
                about?.let { (id, aspect) -> health?.worked(id, aspect) }
            }
        } catch (_: TimeoutCancellationException) {
            line("  $name: FAILED, no answer after ${took()}")
            about?.let { (id, aspect) -> health?.failed(id, aspect, "no answer") }
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            line("  $name: FAILED after ${took()}: ${error(e)}")
            about?.let { (id, aspect) -> health?.failed(id, aspect, error(e)) }
            null
        }
    }
}

private fun MetadataTrack.named() = title + artists.joinToString(prefix = " - ") { it.name }

private fun CheckReport.names(names: List<String>, most: Int = NAMES_SHOWN) {
    names.take(most).forEach { line("    $it") }
    if (names.size > most) line("    ... and ${names.size - most} more")
}

/** A whole list, with how many pages it came in. */
private class Read<T>(val items: List<T>, val pages: Int) {
    fun summary() = "${items.size} in $pages page${if (pages == 1) "" else "s"}"
}

private suspend fun <T> counted(load: suspend (PaginationStrategy?) -> PaginationResult<T>): Read<T> {
    var pages = 0
    val items = readAll(MAX_PLAYLIST_TRACKS) { page -> load(page).also { pages++ } }
    return Read(items, pages)
}

/** Reads what a music service holds for the listener. Nothing is changed there. */
internal suspend fun checkLibrary(source: LibrarySource, report: CheckReport) {
    report.step("Liked songs", 5.minutes, { counted(source::savedTracks) }) { it.summary() }
        ?.let { read -> report.names(read.items.map { it.named() }) }

    val playlists = report.step("Playlists", 2.minutes, { counted(source::savedPlaylists) }) { it.summary() }
    if (playlists != null) {
        report.names(playlists.items.map { "${it.title} (${it.trackCount} songs)" }, PLAYLISTS_SHOWN)
        playlists.items.take(PLAYLISTS_OPENED).forEach { playlist ->
            report.step("Opening \"${playlist.title}\"", run = { source.playlistTracks(playlist.id, null) }) {
                "${it.items.size} songs on the first page" + if (it.nextPagination != null) ", more follow" else ""
            }?.let { page -> report.names(page.items.map { it.named() }, 3) }
        }
    }

    val albums = report.step("Albums", 2.minutes, { counted(source::savedAlbums) }) { it.summary() }
    if (albums != null) {
        report.names(albums.items.map { it.title + it.artists.joinToString(prefix = " - ") { a -> a.name } })
        albums.items.take(ALBUMS_OPENED).forEach { album ->
            report.step("Opening \"${album.title}\"", run = { source.albumTracks(album.id, null) }) {
                "${it.items.size} songs on the first page"
            }
        }
    }

    report.step("Artists", 2.minutes, { counted(source::savedArtists) }) { it.summary() }
        ?.let { read -> report.names(read.items.map { it.name }) }
}

data class ChecksState(val running: Boolean = false, val lines: List<String> = emptyList())

/** Tries the plugins as they are set up, for the listener to pass on what happened. */
internal class SpottyFlyChecks(
    private val plugins: PluginManager,
    private val services: SpottyFlyBackupServices,
    private val client: HttpClient,
    private val scope: CoroutineScope,
    private val health: SpottyFlyHealth,
    private val holyArrs: SpottyFlyHolyArrs,
    private val shelf: SpottyFlyAudiobookshelf,
    private val index: SpottyFlyPodcastIndex,
    private val broadcast: SpottyFlyBroadcast,
    private val tailnet: SpottyFlyTailnet,
    private val ai: SpottyFlyAi,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
) {
    private val current = MutableStateFlow(ChecksState())
    val state: StateFlow<ChecksState> = current
    private var job: Job? = null

    fun start() {
        if (job?.isActive == true) return
        current.value = ChecksState(running = true)
        val report = CheckReport({ lines -> current.update { it.copy(lines = lines) } }, health)
        job = scope.launch {
            try {
                run(report)
                report.line("Finished.")
            } catch (e: CancellationException) {
                report.line("Stopped before the end.")
                throw e
            } catch (e: Exception) {
                report.line("The checks stopped: ${report.error(e)}")
            } finally {
                current.update { it.copy(running = false) }
            }
        }
    }

    fun stop() {
        job?.cancel()
    }

    fun write(file: Path) = fileSystem.write(file) { writeUtf8(current.value.lines.joinToString("\n")) }

    private suspend fun run(report: CheckReport) {
        val state = plugins.state.value as? PluginManagerStates.Data ?: return report.line("Plugins aren't loaded yet.")
        report.line("SpottyFly build $SPOTTYFLY_BUILD checks")
        report.line("These only read. Song, playlist and artist names are included.")
        fun having(ability: PluginAbility) = state.on.filter { ability in it.abilities }

        var sample: MetadataTrack? = null
        for (plugin in having(PluginAbility.METADATA)) {
            report.title(plugin, "music service")
            val service = report.step("Start", run = { services.one(plugin) ?: error("couldn't start") }) { "started" }
                ?: continue
            // A plugin that has just started takes a moment to restore its sign-in.
            val signedIn = withTimeoutOrNull(8.seconds) { service.loggedInFlow.first { it } } == true
            report.line("  Signed in: ${if (signedIn) "yes" else "no"}")
            if (!signedIn && plugin.name in NEEDS_A_SERVER) {
                report.line("  Not set up, so not checked")
                continue
            }
            report.about = plugin.id to HealthAspect.Search
            val found = report.step("Search for \"$SEARCH_WORDS\"", run = {
                plugins.withScope { service.use { metadataSearchAPI.searchTracks(SEARCH_WORDS) } }
            }) { "${it.items.size} songs" }
            found?.let { result -> report.names(result.items.map { it.data.named() }, 3) }
            sample = sample ?: found?.items?.firstOrNull()?.data
            report.about = null
            report.step("Browse categories", run = {
                plugins.withScope { service.use { metadataBrowseAPI.genres() } }
            }) { "${it.size}" }
            report.about = plugin.id to HealthAspect.Library
            if (signedIn) checkLibrary(PluginLibrarySource(plugins, service), report)
            else report.line("  Library: not checked, as it isn't signed in")
        }

        report.about = null
        // With no search result to go on, the sources are still asked for a well known song.
        val song = sample ?: wellKnown
        val bundled = BUNDLED.mapTo(HashSet()) { it.id }
        for (plugin in having(PluginAbility.AUDIO)) {
            report.title(plugin, "playback source")
            if (!plugin.isBuiltIn && plugin.id !in bundled && plugin.name !in ALSO_CHECKED) {
                report.line("  Not checked: SpottyFly only checks the playback sources it knows.")
                continue
            }
            checkPlayback(plugin, song, report)
        }

        plugins.selectedLyricsPlugin.value?.let { service ->
            report.line("")
            report.line("Lyrics for ${song.named()}")
            report.about = service.pluginId to HealthAspect.Lyrics
            report.step("Lyrics", run = { plugins.withScope { service.use { lyricsAPI.getLyrics(song) } } }) {
                when {
                    it?.syncedLyrics?.isNotEmpty() == true -> "found, timed"
                    it?.plainLyrics?.isNotBlank() == true -> "found, not timed"
                    else -> "none"
                }
            }
        }
    }

    private val checking = MutableStateFlow<Set<String>>(emptySet())
    /** The sources being given their small test now. */
    val testing: StateFlow<Set<String>> = checking

    /**
     * A small test of each of [ids] that is set up, for its light. One heard from in the last hour is
     * left alone unless asked [again].
     */
    fun test(ids: List<String>, again: Boolean = false) {
        val due = ids.filter { id ->
            id !in checking.value && (again || health.heardAt(id)?.let { now() - it < FRESH_MILLIS } != true)
        }
        if (due.isEmpty()) return
        checking.update { it + due }
        // Side by side, so that one that hangs holds up nobody else's light.
        for (id in due) scope.launch {
            try {
                quick(id)
            } finally {
                checking.update { it - id }
            }
        }
    }

    private fun now() = Clock.System.now().toEpochMilliseconds()

    private suspend fun attempt(id: String, aspect: HealthAspect, run: suspend () -> Unit) {
        try {
            withTimeout(30.seconds) { run() }
            health.worked(id, aspect)
        } catch (_: TimeoutCancellationException) {
            health.failed(id, aspect, "no answer")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            health.failed(id, aspect, CheckReport().error(e))
        }
    }

    /** One small request for each thing a source does. Only reads. */
    private suspend fun quick(id: String) {
        when (id) {
            HOLYARRS_PLUGIN.id -> if (holyArrs.account.value.ready) attempt(id, HealthAspect.Server) {
                holyArrs.nudge()
                delay(5.seconds)
                check(holyArrs.reachable.value) { "HolyArrs is unreachable" }
            }
            AUDIOBOOKSHELF_PLUGIN.id -> if (shelf.account.value.signedIn) attempt(id, HealthAspect.Server) {
                checkNotNull(shelf.books()) { "Audiobookshelf is unreachable, or refused the sign-in" }
            }
            PODCAST_INDEX_PLUGIN.id -> index.account.value.takeIf { it.ready }?.let { account ->
                attempt(id, HealthAspect.Search) {
                    when (index.connect(account.key, account.secret)) {
                        IndexCheck.Ok -> Unit
                        IndexCheck.Refused -> error("Podcast Index refused the key")
                        IndexCheck.Unreachable -> error("Podcast Index is unreachable")
                    }
                }
            }
            APPLE_PODCASTS_PLUGIN.id -> if (broadcast.saved.value.apple) attempt(id, HealthAspect.Search) {
                checkNotNull(broadcast.appleShows("news")) { "Apple Podcasts is unreachable" }
            }
            AI_DJ_PLUGIN.id -> if (ai.account.value.ready) attempt(id, HealthAspect.Server) {
                when (ai.check()) {
                    null -> Unit
                    AiProblem.Refused, AiProblem.NotSetUp -> error("The AI service refused the key")
                    AiProblem.Busy -> error("429: the AI service is busy")
                    else -> error("The AI service is unreachable")
                }
            }
            TAILSCALE_PLUGIN.id -> if (tailnet.joined.value) attempt(id, HealthAspect.Server) {
                check(!tailnet.failedLast) { "Tailscale failed to connect" }
            }
            else -> quickPlugin(id)
        }
    }

    private suspend fun quickPlugin(id: String) {
        val state = plugins.state.value as? PluginManagerStates.Data ?: return
        val plugin = state.on.firstOrNull { it.id == id } ?: return
        val service = services.one(plugin) ?: return health.failed(id, HealthAspect.Server, "The plugin couldn't start")
        if (PluginAbility.METADATA in plugin.abilities) {
            val signedIn = withTimeoutOrNull(8.seconds) { service.loggedInFlow.first { it } } == true
            // Spotify answers nothing without a sign-in, and the home servers need setting up first.
            if (signedIn || (plugin.name !in NEEDS_A_SERVER && plugin.name != "Spotify")) {
                attempt(id, HealthAspect.Search) {
                    plugins.withScope { service.use { metadataSearchAPI.searchTracks(SEARCH_WORDS) } }
                }
            }
            if (signedIn) attempt(id, HealthAspect.Library) {
                plugins.withScope { service.use { metadataPlaylistAPI.savedPlaylists(null) } }
            }
        }
        val known = plugin.isBuiltIn || plugin.id in BUNDLED.map { it.id } || plugin.name in ALSO_CHECKED
        val needsServer = plugin.name in NEEDS_A_SERVER && !service.loggedInFlow.value
        if (PluginAbility.AUDIO in plugin.abilities && known && !needsServer) attempt(id, HealthAspect.Playback) {
            plugins.withScope {
                service.use {
                    val first = audioAPI.getStreamsByTrack(wellKnown).firstOrNull()
                    // A home library may well not have the song asked for; answering is what counts.
                    if (first is AudioSource.Basic) checkNotNull(audioAPI.getStreamsOfAudioSource(first).firstOrNull()) {
                        "No stream was offered"
                    }
                }
            }
        }
        if (PluginAbility.LYRICS in plugin.abilities) attempt(id, HealthAspect.Lyrics) {
            plugins.withScope { service.use { lyricsAPI.getLyrics(wellKnown) } }
        }
    }

    private fun CheckReport.title(plugin: PluginEntry, kind: String) {
        line("")
        line("${plugin.name} ${plugin.version} ($kind)")
    }

    private suspend fun checkPlayback(plugin: PluginEntry, song: MetadataTrack, report: CheckReport) {
        val service = report.step("Start", run = { services.one(plugin) ?: error("couldn't start") }) { "started" }
            ?: return
        if (plugin.name in NEEDS_A_SERVER && !service.loggedInFlow.value) {
            report.line("  Not set up, so not checked")
            return
        }
        val matches = report.step("Find ${song.named()}", run = {
            plugins.withScope { service.use { audioAPI.getStreamsByTrack(song) } }
        }) { "${it.size} matches" } ?: return
        report.about = plugin.id to HealthAspect.Playback
        report.names(matches.map { it.title + it.artist?.let { a -> " - $a" }.orEmpty() }, 3)
        val first = matches.firstOrNull() ?: return
        val stream = report.step("Get a stream", run = {
            plugins.withScope {
                service.use {
                    when (first) {
                        is AudioSource.Streamed -> first
                        is AudioSource.Basic -> audioAPI.getStreamsOfAudioSource(first).firstOrNull()
                    }
                }
            }?.streams?.firstOrNull() ?: error("no stream offered")
        }) { it.described() } ?: return
        report.step("Fetch its start", 30.seconds, {
            client.prepareGet(stream.url) { header("Range", "bytes=0-1023") }.execute { it.status.value }
        }) { if (it in 200..299) "answered $it" else "FAILED, the server answered $it" }
            ?.let { if (it !in 200..299) health.failed(plugin.id, HealthAspect.Playback, "The server answered $it") }
        report.about = null
    }

    private fun AudioStream.described() = "$codec in $container, " + when (this) {
        is AudioStream.Lossy -> "bit rate $bitrate"
        is AudioStream.Lossless -> "lossless"
    } + ", ${protocol.name.lowercase()}"
}
