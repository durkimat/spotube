/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import co.touchlab.kermit.Logger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path
import org.spotube.spotube.core.audioplayer.QueueCollectionEntry
import org.spotube.spotube.core.audioplayer.QueueEntry
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes

@Serializable
internal enum class PlayedKind {
    Liked, Playlist, Album, Artist, LocalPlaylist, LocalAlbum, LocalArtist, Song, Station, Podcast, Book, Mix
}

/** Something the listener chose to play, and when. */
@Serializable
internal data class Played(
    val kind: PlayedKind,
    val id: String,
    val title: String = "",
    val image: String = "",
    /** The line under the title: an artist, a station's words, a book's author. */
    val by: String = "",
    /** What to put back in the queue: a song or station, or the chapters or episodes around the one chosen. */
    val entries: List<QueueEntry> = emptyList(),
    /** Newest last. */
    val times: List<Long> = emptyList(),
) {
    val key: String get() = if (kind == PlayedKind.Liked) "Liked" else "$kind:$id"
    val last: Long get() = times.lastOrNull() ?: 0

    /** As the library knows it, for the ones that are lists. */
    val item: SpottyFlyItem?
        get() = SpottyFlyItemKind.entries.firstOrNull { it.name == kind.name }?.let { SpottyFlyItem(it, id, title, image) }
}

internal fun SpottyFlyItem.played() = Played(PlayedKind.valueOf(kind.name), if (kind == SpottyFlyItemKind.Liked) "saved_tracks" else id, title, image)

private val COUNTED = 42.days
private val SAME_GO = 10.minutes
private const val KEPT = 100
private const val TIMES = 60

/** [held] with [item] just chosen. Chosen again within ten minutes is the same go. */
internal fun chosen(held: List<Played>, item: Played, now: Long): List<Played> {
    val before = held.firstOrNull { it.key == item.key }
    val old = before?.times.orEmpty()
    val times = if (old.isNotEmpty() && now - old.last() < SAME_GO.inWholeMilliseconds) old.dropLast(1) + now else old + now
    // A title already known isn't lost to a choice that didn't know it.
    val kept = item.copy(
        title = item.title.ifBlank { before?.title.orEmpty() },
        image = item.image.ifBlank { before?.image.orEmpty() },
        times = times.filter { now - it < COUNTED.inWholeMilliseconds }.takeLast(TIMES),
    )
    return (listOf(kept) + held.filter { it.key != item.key }).take(KEPT)
}

/** Played twice or more in the last six weeks, the most often first. */
internal fun mostPlayed(held: List<Played>, now: Long): List<Played> =
    held.map { it to it.times.count { at -> now - at < COUNTED.inWholeMilliseconds } }
        .filter { it.second >= 2 }
        .sortedWith(compareByDescending<Pair<Played, Int>> { it.second }.thenByDescending { it.first.last })
        .map { it.first }

/** What has been chosen to play, kept on this phone. Feeds the tiles and "Recently played". */
internal class SpottyFlyPlayed(
    dir: Path,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    /** The lists already remembered as played, newest first, for the first run. */
    start: () -> List<SpottyFlyItem> = { emptyList() },
) {
    private val file = dir / "played.json"
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = kotlinx.atomicfu.locks.SynchronizedObject()
    private val _items = MutableStateFlow(
        if (fileSystem.exists(file)) runCatching { json.decodeFromString<List<Played>>(fileSystem.read(file) { readUtf8() }) }
            .getOrDefault(emptyList())
        else start().mapIndexed { at, item -> item.played().copy(times = listOf(now() - at * 1000L)) }
    )
    val items: StateFlow<List<Played>> = _items.asStateFlow()

    fun note(item: Played) = kotlinx.atomicfu.locks.synchronized(lock) {
        _items.update { chosen(it, item, now()) }
        runCatching {
            file.parent?.let(fileSystem::createDirectories)
            fileSystem.write(file) { writeUtf8(json.encodeToString(_items.value)) }
        }.onFailure { Logger.withTag("SpottyFly").w(it) { "Couldn't save what was played" } }
        Unit
    }
}

private const val AROUND = 100

/** Turns what was put in the queue into what the listener would call the thing they chose. */
internal class SpottyFlyChoices(
    private val played: SpottyFlyPlayed,
    /** A list's name and picture by its id, where known. */
    private val list: suspend (QueueCollectionEntry) -> SpottyFlyItem?,
    private val station: (QueueEntry) -> Boolean,
    private val origin: (String) -> Origin?,
    private val launch: (suspend () -> Unit) -> Unit,
) {
    private var quiet = false

    /** The next thing queued isn't a choice of its own: a shuffle of everything, or a mix already noted. */
    fun skipNext() {
        quiet = true
    }

    fun queued(entries: List<QueueEntry>, startPosition: Int, collection: QueueCollectionEntry?) {
        if (quiet) {
            quiet = false
            return
        }
        if (collection != null) {
            launch { list(collection)?.let { played.note(it.played()) } }
            return
        }
        val entry = entries.getOrNull(startPosition) ?: return
        played.note(of(entry, entries, startPosition) ?: return)
    }

    private fun of(entry: QueueEntry, all: List<QueueEntry>, at: Int): Played? = when (entry) {
        is QueueEntry.StreamingTrack -> Played(
            PlayedKind.Song, entry.track.id, entry.track.title, entry.track.art().orEmpty(),
            entry.track.artists.joinToString { it.name }, listOf(entry),
        )
        is QueueEntry.LocalTrack -> {
            val from = origin(entry.url)
            when {
                station(entry) -> Played(PlayedKind.Station, entry.url, entry.name, entry.art.orEmpty(), "", listOf(entry))
                from != null -> Played(
                    if (from.book) PlayedKind.Book else PlayedKind.Podcast, from.id, from.title, from.art, from.by,
                    all.drop((at - AROUND / 4).coerceAtLeast(0)).take(AROUND),
                )
                else -> Played(
                    PlayedKind.Song, entry.url, entry.name, entry.art.orEmpty(), entry.artists.joinToString(),
                    listOf(entry.copy(coverBytes = null)),
                )
            }
        }
    }
}
