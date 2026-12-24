/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import co.touchlab.kermit.Logger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path
import okio.SYSTEM
import org.spotube.spotube.core.audioplayer.QueueCollectionEntry
import org.spotube.spotube.core.navigation.Routes

enum class SpottyFlyItemKind { Liked, Playlist, Album, Artist, LocalPlaylist, LocalAlbum, LocalArtist }

/** Anything in the library that can be opened, pinned or filed. */
@Serializable
data class SpottyFlyItem(val kind: SpottyFlyItemKind, val id: String, val title: String = "", val image: String = "") {
    val key: String get() = if (kind == SpottyFlyItemKind.Liked) "Liked" else "$kind:$id"

    internal val route: Routes
        get() = when (kind) {
            SpottyFlyItemKind.Liked -> Routes.SavedTracks
            SpottyFlyItemKind.Playlist -> Routes.Playlist(id)
            SpottyFlyItemKind.Album -> Routes.Album(id)
            SpottyFlyItemKind.Artist -> Routes.Artist(id)
            SpottyFlyItemKind.LocalPlaylist -> Routes.LocalPlaylist(id)
            SpottyFlyItemKind.LocalAlbum -> Routes.LocalAlbum(id)
            SpottyFlyItemKind.LocalArtist -> Routes.LocalArtist(id)
        }
}

@Serializable
data class SpottyFlyFolder(val name: String, val keys: List<String> = emptyList())

enum class SpottyFlySort { Recents, Added, Alphabetical }

@Serializable
data class SpottyFlyShelfState(
    val pins: List<String> = emptyList(),
    val folders: List<SpottyFlyFolder> = emptyList(),
    /** Most recently played first. */
    val recents: List<SpottyFlyItem> = emptyList(),
    /** Names and pictures of lists seen, so that playing one can be noted. */
    val seen: List<SpottyFlyItem> = emptyList(),
    val sort: SpottyFlySort = SpottyFlySort.Recents,
)

/** How the listener has arranged the library, and what they played. Kept on the phone only. */
class SpottyFlyShelves(dir: Path, private val fileSystem: FileSystem = FileSystem.SYSTEM) {
    private val file = dir / "library.json"
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = kotlinx.atomicfu.locks.SynchronizedObject()
    private val _state = MutableStateFlow(load())
    val state: StateFlow<SpottyFlyShelfState> = _state.asStateFlow()

    private fun change(edit: (SpottyFlyShelfState) -> SpottyFlyShelfState) =
        kotlinx.atomicfu.locks.synchronized(lock) {
            val next = edit(_state.value)
            if (next == _state.value) return@synchronized
            _state.value = next
            try {
                fileSystem.createDirectories(file.parent!!)
                fileSystem.write(file) { writeUtf8(json.encodeToString(SpottyFlyShelfState.serializer(), next)) }
            } catch (e: Exception) {
                Logger.withTag("SpottyFly").w(e) { "Couldn't save the library arrangement" }
            }
        }

    fun setSort(sort: SpottyFlySort) = change { it.copy(sort = sort) }

    fun togglePin(key: String) = change {
        it.copy(pins = if (key in it.pins) it.pins - key else it.pins + key)
    }

    /** Puts [key] in the folder called [name], making it if need be; null takes it out. */
    fun file(key: String, name: String?) = change { state ->
        var folders = state.folders.map { it.copy(keys = it.keys - key) }
        if (!name.isNullOrBlank()) {
            if (folders.none { it.name == name }) folders = folders + SpottyFlyFolder(name)
            folders = folders.map { if (it.name == name) it.copy(keys = it.keys + key) else it }
        }
        state.copy(folders = folders)
    }

    /** Removes a folder; what was in it goes back to the main list. */
    fun deleteFolder(name: String) = change { state -> state.copy(folders = state.folders.filter { it.name != name }) }

    fun describe(item: SpottyFlyItem) {
        if (item.title.isBlank()) return
        change { state ->
            state.copy(
                seen = (listOf(item) + state.seen.filter { it.key != item.key }).take(SEEN),
                recents = state.recents.map { if (it.key == item.key) item else it },
            )
        }
    }

    /** Notes that [entry] has started playing. */
    fun played(entry: QueueCollectionEntry) {
        val key = when (entry) {
            is QueueCollectionEntry.Playlist -> "${SpottyFlyItemKind.Playlist}:${entry.id}"
            is QueueCollectionEntry.Album -> "${SpottyFlyItemKind.Album}:${entry.id}"
            QueueCollectionEntry.SavedTracks -> "Liked"
        }
        change { state ->
            val item = state.seen.firstOrNull { it.key == key }
                ?: state.recents.firstOrNull { it.key == key }
                ?: return@change state
            state.copy(recents = (listOf(item) + state.recents.filter { it.key != key }).take(RECENTS))
        }
    }

    private fun load(): SpottyFlyShelfState = try {
        if (fileSystem.exists(file)) {
            json.decodeFromString(SpottyFlyShelfState.serializer(), fileSystem.read(file) { readUtf8() })
        } else SpottyFlyShelfState()
    } catch (e: Exception) {
        Logger.withTag("SpottyFly").w(e) { "Couldn't read the library arrangement" }
        SpottyFlyShelfState()
    }

    private companion object {
        const val RECENTS = 16
        const val SEEN = 200
    }
}

/** Pinned first, then in the order asked for. */
internal fun <T> spottyFlyArrange(
    rows: List<T>,
    state: SpottyFlyShelfState,
    key: (T) -> String,
    title: (T) -> String,
): List<T> {
    val played = state.recents.withIndex().associate { it.value.key to it.index }
    val sorted = when (state.sort) {
        SpottyFlySort.Added -> rows
        SpottyFlySort.Alphabetical -> rows.sortedBy { title(it).lowercase() }
        // Never played keeps the order the account gives, after everything that has been.
        SpottyFlySort.Recents -> rows.sortedBy { played[key(it)] ?: Int.MAX_VALUE }
    }
    return sorted.sortedBy { state.pins.indexOf(key(it)).let { at -> if (at < 0) Int.MAX_VALUE else at } }
}
