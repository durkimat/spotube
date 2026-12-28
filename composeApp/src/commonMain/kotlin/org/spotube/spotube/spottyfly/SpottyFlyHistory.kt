/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import co.touchlab.kermit.Logger
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path
import okio.SYSTEM
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.audioplayer.QueueEntry

/** A file of the phone's own that was played. */
@Serializable
data class HeardFile(
    val path: String, val name: String, val artists: List<String>, val album: String, val duration: Long,
)

/** A song that has been heard: one from a source, or a file on the phone. */
@Serializable
data class HeardSong(val track: MetadataTrack? = null, val source: String = "", val file: HeardFile? = null) {
    val id: String get() = track?.id ?: "file:${file?.path}"
    val title: String get() = track?.title ?: file?.name.orEmpty()
    val artists: String get() = track?.artists?.joinToString { it.name } ?: file?.artists?.joinToString().orEmpty()
}

/** One hearing of [song]. [station] is set when it came over the radio. */
@Serializable
data class Play(
    val at: Long,
    val song: String,
    val station: String = "",
    /** What the station called it, so a wrong match can be put right. */
    val said: String = "",
    /** It has been passed to the scrobbling service. */
    val sent: Boolean = false,
)

/** Newest first. */
@Serializable
data class History(val songs: Map<String, HeardSong> = emptyMap(), val plays: List<Play> = emptyList())

private val KEPT_FOR = 365.days
private const val MOST_PLAYS = 20_000
/** Hearing the same thing again this soon (a station rejoined, the app reopened) is the same hearing. */
private val SAME_HEARING = 10.minutes

/** What has been listened to, kept on this phone and sent nowhere. */
class SpottyFlyHistory(
    directory: Path,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val file = directory / "history.json"
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()
    private val _history = MutableStateFlow(load())
    val history: StateFlow<History> = _history.asStateFlow()

    suspend fun add(song: HeardSong, station: String = "", said: String = ""): Play = lock.withLock {
        val at = now()
        val held = _history.value
        held.plays.asSequence().takeWhile { at - it.at < SAME_HEARING.inWholeMilliseconds }
            .firstOrNull { it.song == song.id && it.station == station }
            ?.let { return@withLock it }
        var stamp = at
        while (held.plays.any { it.at == stamp }) stamp++
        val play = Play(stamp, song.id, station, said)
        // A hearing with no known source doesn't forget the one already known.
        val kept = if (song.source.isEmpty()) held.songs[song.id] ?: song else song
        store(History(held.songs + (song.id to kept), listOf(play) + held.plays))
        play
    }

    suspend fun remove(at: Long) = change { it.copy(plays = it.plays.filterNot { play -> play.at == at }) }

    suspend fun clear() = change { History() }

    suspend fun sent(at: Long) = change { held ->
        held.copy(plays = held.plays.map { if (it.at == at) it.copy(sent = true) else it })
    }

    /** A station's song was matched wrongly: every hearing of [wrong] under [said] becomes [right], or goes. */
    suspend fun correct(wrong: String, said: String, right: HeardSong?) = change { held ->
        History(
            if (right == null) held.songs else held.songs + (right.id to right),
            held.plays.mapNotNull {
                if (it.song != wrong || it.said != said) it else right?.let { song -> it.copy(song = song.id) }
            },
        )
    }

    private suspend fun change(how: (History) -> History) = lock.withLock { store(how(_history.value)) }

    private fun store(next: History) {
        val oldest = now() - KEPT_FOR.inWholeMilliseconds
        val plays = next.plays.filter { it.at >= oldest }.take(MOST_PLAYS)
        val heard = plays.mapTo(HashSet()) { it.song }
        val kept = History(next.songs.filterKeys { it in heard }, plays)
        _history.value = kept
        runCatching {
            file.parent?.let(fileSystem::createDirectories)
            val part = file.parent!! / "history.json.part"
            fileSystem.write(part) { writeUtf8(json.encodeToString(History.serializer(), kept)) }
            fileSystem.atomicMove(part, file)
        }.onFailure { Logger.withTag("SpottyFly").w(it) { "Couldn't save the listening history" } }
    }

    private fun load(): History = try {
        if (fileSystem.exists(file)) json.decodeFromString(History.serializer(), fileSystem.read(file) { readUtf8() })
        else History()
    } catch (e: Exception) {
        Logger.withTag("SpottyFly").w(e) { "Couldn't read the listening history" }
        runCatching { fileSystem.copy(file, file.parent!! / "history.json.unreadable") }
        History()
    }
}

/** What would go into the history if it goes on playing. */
internal data class Hearing(val song: HeardSong, val station: String = "", val said: String = "")

/** Songs only: not podcasts or audiobooks, and from the radio only a song surely recognised. */
internal fun hearing(entry: QueueEntry?, onAir: OnAir?): Hearing? = when {
    entry is QueueEntry.StreamingTrack -> Hearing(HeardSong(entry.track))
    entry !is QueueEntry.LocalTrack -> null
    isLiveRadio(entry) -> onAir?.takeIf { it.url == entry.url }?.match?.let {
        Hearing(HeardSong(it), entry.name, onAir?.said.orEmpty())
    }
    entry.url.startsWith("http") -> null
    else -> Hearing(HeardSong(file = HeardFile(entry.url, entry.name, entry.artists, entry.album.orEmpty(), entry.duration)))
}

private val COUNTS_AFTER = 30.seconds

/** Writes a song into the history once it has been playing for half a minute. */
internal class SpottyFlyRecorder(
    private val entry: Flow<QueueEntry?>,
    private val onAir: Flow<OnAir?>,
    private val playing: Flow<Boolean>,
    private val history: SpottyFlyHistory,
    /** Which source actually supplied a song, blank when not known. */
    private val source: (String) -> String,
    private val scope: CoroutineScope,
    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    fun start() {
        scope.launch {
            var current: Pair<String, String>? = null
            var heard = 0L
            var counted = false
            combine(combine(entry, onAir, ::hearing), playing) { what, going -> what to going }
                .distinctUntilChanged()
                .collectLatest { (what, going) ->
                    val key = what?.let { it.song.id to it.station }
                    if (key != current) {
                        current = key
                        heard = 0
                        counted = false
                    }
                    if (what == null || !going || counted) return@collectLatest
                    val from = clock()
                    try {
                        delay(COUNTS_AFTER.inWholeMilliseconds - heard)
                    } finally {
                        heard += clock() - from
                    }
                    counted = true
                    val song = what.song.track?.let { what.song.copy(source = source(it.id)) } ?: what.song
                    history.add(song, what.station, what.said)
                }
        }
    }
}
