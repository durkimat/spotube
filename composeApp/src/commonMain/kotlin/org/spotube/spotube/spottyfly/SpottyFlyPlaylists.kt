/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import co.touchlab.kermit.Logger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path
import org.spotube.plugin_interfaces.plugin_apis.metadata.common.Thumbnail
import org.spotube.plugin_interfaces.plugin_apis.metadata.playlist.MetadataPlaylist
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.plugin_interfaces.plugin_apis.metadata.user.MetadataUser
import kotlin.time.Clock

/** The listener's own playlists have ids no service would hand out. */
const val OWN_PLAYLIST_PREFIX = "mine-"

/** The "source" of what was made on this phone, for its badge. */
const val OWN_SOURCE_ID = "mine"

fun isOwnPlaylist(id: String) = id.startsWith(OWN_PLAYLIST_PREFIX)

/** A song in one of the listener's playlists, with the service it was added from. */
@Serializable
data class OwnSong(
    val track: MetadataTrack,
    val source: String = "",
    /** For one liked on the radio: the station, when it was heard, and what the station called it. */
    val station: String = "",
    val heard: Long = 0,
    val said: String = "",
)

@Serializable
data class OwnPlaylist(
    val id: String,
    val name: String,
    val description: String = "",
    /** The file name of a chosen picture, inside the pictures folder. */
    val picture: String = "",
    val songs: List<OwnSong> = emptyList(),
    /** Set while the playlist is kept in step with one on a service. */
    val link: SyncLink? = null,
)

/** The playlist on a service that one of ours is kept in step with. */
@Serializable
data class SyncLink(
    val pluginId: String,
    val remoteId: String,
    /** The name both had at the last sync. */
    val name: String,
    /** The service's ids of the songs both had at the last sync. */
    val base: List<String> = emptyList(),
    /** What the service calls each song here that it has, by the song's id. */
    val known: Map<String, String> = emptyMap(),
    val syncedAt: Long = 0,
    /** Whether the service has listed it yet: one just made may take a moment to appear. */
    val listed: Boolean = false,
) {
    fun missingFrom(songs: List<OwnSong>) = songs.filterNot { it.track.id in known }
}

/**
 * The listener's own playlists, kept on this phone. They can hold songs from any source, and nothing
 * here is sent to any service unless the listener turns sync on for one (`SpottyFlySync`).
 */
class SpottyFlyPlaylists(
    private val directory: Path,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val file = directory / "playlists.json"
    private val pictures = directory / "own_covers"
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(OwnPlaylist.serializer())
    private val lock = Mutex()

    private val _playlists = MutableStateFlow(load())

    /** Newest first. */
    val playlists: StateFlow<List<OwnPlaylist>> = _playlists.asStateFlow()

    fun find(id: String): OwnPlaylist? = _playlists.value.firstOrNull { it.id == id }

    fun picturePath(playlist: OwnPlaylist): String? =
        playlist.picture.takeIf { it.isNotBlank() }?.let { (pictures / it).toString() }

    suspend fun create(
        name: String,
        description: String = "",
        picture: ByteArray? = null,
        songs: List<OwnSong> = emptyList(),
    ): OwnPlaylist = lock.withLock {
        var stamp = now()
        while (_playlists.value.any { it.id == OWN_PLAYLIST_PREFIX + stamp }) stamp++
        val id = OWN_PLAYLIST_PREFIX + stamp
        val made = OwnPlaylist(
            id, name.trim(), description.trim(),
            picture?.let { keep(id, it) }.orEmpty(),
            songs.distinctBy { it.track.id },
        )
        store(listOf(made) + _playlists.value)
        made
    }

    /** Puts [song] into the playlist with this fixed [id], making it under [name] if there is none. */
    suspend fun addTo(id: String, name: String, song: OwnSong) = lock.withLock {
        val there = find(id) ?: OwnPlaylist(id, name)
        val next = if (there.songs.any { it.track.id == song.track.id }) there else there.copy(songs = there.songs + song)
        store(if (find(id) == null) listOf(next) + _playlists.value else _playlists.value.map { if (it.id == id) next else it })
    }

    /** [song] takes the place of the one with [trackId]; nothing takes it when null. */
    suspend fun replace(id: String, trackId: String, song: OwnSong?) = change(id) { playlist ->
        playlist.copy(
            songs = playlist.songs
                .flatMap { if (it.track.id == trackId) listOfNotNull(song) else listOf(it) }
                .distinctBy { it.track.id },
        )
    }

    /** Null values are left as they are. */
    suspend fun edit(id: String, name: String? = null, description: String? = null, picture: ByteArray? = null) =
        change(id) { playlist ->
            playlist.copy(
                name = name?.trim()?.ifBlank { null } ?: playlist.name,
                description = description?.trim() ?: playlist.description,
                picture = picture?.let { bytes ->
                    drop(playlist.picture)
                    keep(playlist.id, bytes)
                } ?: playlist.picture,
            )
        }

    /** Changes one playlist as it is at this moment. */
    suspend fun update(id: String, how: (OwnPlaylist) -> OwnPlaylist) = change(id, how)

    suspend fun delete(id: String) = lock.withLock {
        find(id)?.let { drop(it.picture) }
        store(_playlists.value.filterNot { it.id == id })
    }

    suspend fun add(id: String, songs: List<OwnSong>) = change(id) { playlist ->
        val held = playlist.songs.mapTo(HashSet()) { it.track.id }
        playlist.copy(songs = playlist.songs + songs.distinctBy { it.track.id }.filter { it.track.id !in held })
    }

    suspend fun remove(id: String, trackIds: Collection<String>) = change(id) { playlist ->
        playlist.copy(songs = playlist.songs.filterNot { it.track.id in trackIds })
    }

    private suspend fun change(id: String, how: (OwnPlaylist) -> OwnPlaylist): OwnPlaylist? = lock.withLock {
        val changed = find(id)?.let(how) ?: return@withLock null
        store(_playlists.value.map { if (it.id == id) changed else it })
        changed
    }

    /** A new name each time, so a changed picture isn't served from a cache. */
    private fun keep(id: String, bytes: ByteArray): String {
        val name = "$id-${now()}.jpg"
        fileSystem.createDirectories(pictures)
        fileSystem.write(pictures / name) { write(bytes) }
        return name
    }

    private fun drop(picture: String) {
        if (picture.isNotBlank()) runCatching { fileSystem.delete(pictures / picture) }
    }

    private fun store(all: List<OwnPlaylist>) {
        fileSystem.createDirectories(directory)
        val part = directory / "playlists.json.part"
        fileSystem.write(part) { writeUtf8(json.encodeToString(serializer, all)) }
        fileSystem.atomicMove(part, file)
        _playlists.value = all
    }

    private fun load(): List<OwnPlaylist> = try {
        if (fileSystem.exists(file)) json.decodeFromString(serializer, fileSystem.read(file) { readUtf8() })
        else emptyList()
    } catch (e: Exception) {
        Logger.withTag("SpottyFly").w(e) { "Couldn't read the playlists" }
        // Kept aside rather than overwritten by the next change.
        runCatching { fileSystem.copy(file, directory / "playlists.json.unreadable") }
        emptyList()
    }
}

/** As the rest of the app knows a playlist. */
internal fun OwnPlaylist.asPlaylist(store: SpottyFlyPlaylists, owner: MetadataUser?) = MetadataPlaylist(
    id = id,
    title = name,
    description = description,
    thumbnails = listOfNotNull(ownCover(store, this)?.let { Thumbnail(it, 480, 480) }),
    trackCount = songs.size,
    externalUri = null,
    owner = owner,
)

/** Which service a song came from: the one holding this very copy, else the one being browsed. */
class SpottyFlySourceOf(
    private val library: suspend () -> org.spotube.spotube.spottyfly.library.CombinedLibrary?,
    private val catalogue: () -> String?,
) {
    suspend operator fun invoke(trackId: String): String = library().holderOf(trackId) ?: catalogue().orEmpty()
}
