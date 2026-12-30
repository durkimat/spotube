/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.spotube.plugin_interfaces.plugin_apis.metadata.playlist.MetadataPlaylist
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import kotlin.time.Clock

/** What syncing needs of the service signed in to. Every read asks the service itself. */
interface SyncService {
    /** The id of the service playlists can be synced with just now, or null. */
    fun current(): String?

    /** The account's own playlists, the only ones it can change. */
    suspend fun owned(): List<MetadataPlaylist>
    suspend fun tracks(playlistId: String): List<MetadataTrack>

    /** Makes an empty, private playlist and returns its id. */
    suspend fun create(name: String, description: String): String
    suspend fun rename(playlistId: String, name: String)
    suspend fun add(playlistId: String, trackIds: List<String>)
    suspend fun remove(playlistId: String, trackIds: List<String>)

    /** What the service calls a song that came from elsewhere, if it is known to have it. */
    suspend fun idFor(song: OwnSong): String?

    /** Something was changed there, so the copy of the library kept here is out of date. */
    fun changed()
}

/**
 * Keeps the listener's synced playlists and their twins on a service the same, both ways. Songs the
 * service doesn't have stay in the playlist here. Nothing is ever deleted as a whole: a playlist gone
 * from the service only stops syncing.
 */
class SpottyFlySync(
    private val store: SpottyFlyPlaylists,
    private val service: SyncService,
    private val scope: CoroutineScope,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val lock = Mutex()
    private val _running = MutableStateFlow<Set<String>>(emptySet())
    val running: StateFlow<Set<String>> = _running.asStateFlow()

    private val _failed = MutableStateFlow<Set<String>>(emptySet())
    val failed: StateFlow<Set<String>> = _failed.asStateFlow()

    private val _gone = MutableSharedFlow<String>(extraBufferCapacity = 4)

    /** The names of playlists that stopped syncing because the service no longer has them. */
    val gone: SharedFlow<String> = _gone.asSharedFlow()

    /** Each synced playlist as it was last sent, to notice changes made here. */
    private val seen = mutableMapOf<String, Int>()

    private fun signature(playlist: OwnPlaylist) = playlist.name to playlist.songs.map { it.track.id }

    /** Syncs a playlist shortly after it is changed here, wherever in the app that was done. */
    fun start() {
        store.playlists.value.filter { it.link != null }.forEach { seen[it.id] = signature(it).hashCode() }
        scope.launch {
            store.playlists.collectLatest { all ->
                delay(SETTLE)
                all.filter { it.link != null && seen[it.id]?.let { was -> was != signature(it).hashCode() } == true }
                    .forEach { playlist -> scope.launch { sync(playlist.id) } }
            }
        }
    }

    fun service(): String? = service.current()

    fun find(id: String): OwnPlaylist? = store.find(id)

    /** The account's own playlists not yet synced with one here. Null when they couldn't be read. */
    suspend fun offered(): List<MetadataPlaylist>? = attempt {
        val taken = store.playlists.value.mapNotNullTo(HashSet()) { it.link?.remoteId }
        service.owned().filter { it.id !in taken }
    }

    /** Makes a playlist on the service for this one and syncs the two. */
    suspend fun createFor(id: String): Boolean {
        val pluginId = service.current() ?: return false
        val playlist = store.find(id) ?: return false
        val made = attempt { service.create(playlist.name, playlist.description) } ?: return false
        store.update(id) { it.copy(link = SyncLink(pluginId, made, playlist.name)) }
        service.changed()
        return sync(id)
    }

    /** Joins this playlist to one already on the service, keeping the songs of both. */
    suspend fun join(id: String, remoteId: String): Boolean {
        val pluginId = service.current() ?: return false
        val playlist = store.find(id) ?: return false
        store.update(id) { it.copy(link = SyncLink(pluginId, remoteId, playlist.name)) }
        return sync(id)
    }

    /** Leaves both playlists as they are. */
    suspend fun stop(id: String) = lock.withLock {
        store.update(id) { it.copy(link = null) }
        seen.remove(id)
        _failed.update { it - id }
    }

    /** A playlist here with the songs of one on the service, which stays there. */
    suspend fun keepCopy(remoteId: String, name: String, description: String): OwnPlaylist? = attempt {
        val pluginId = service.current().orEmpty()
        val songs = service.tracks(remoteId).map { OwnSong(it, pluginId) }
        store.create(name, description, songs = songs)
    }

    suspend fun syncAll() {
        store.playlists.value.filter { it.link != null }.forEach { sync(it.id) }
    }

    fun launchSync(id: String) {
        scope.launch { sync(id) }
    }

    /** False when it couldn't be done; nothing is lost and it is tried again next time. */
    suspend fun sync(id: String): Boolean = lock.withLock {
        val playlist = store.find(id) ?: return@withLock false
        val link = playlist.link ?: return@withLock false
        _running.update { it + id }
        try {
            // Also after a failure, so that only a further change tries again by itself.
            seen[id] = signature(playlist).hashCode()
            val done = attempt { exchange(playlist, link) } == true
            _failed.update { if (done) it - id else it + id }
            done
        } finally {
            _running.update { it - id }
        }
    }

    private suspend fun exchange(playlist: OwnPlaylist, link: SyncLink): Boolean {
        if (service.current() != link.pluginId) return false
        val owned = service.owned()
        val remote = owned.firstOrNull { it.id == link.remoteId }
        if (remote == null && link.listed) {
            // An empty list is more likely a fault than the last playlist having been deleted.
            if (owned.isEmpty()) return false
            store.update(playlist.id) { it.copy(link = null) }
            seen.remove(playlist.id)
            _gone.tryEmit(playlist.name)
            // The copy of the library kept here still has it.
            service.changed()
            return true
        }

        // The side renamed since the last sync wins. On first joining, theirs keeps its name.
        var name = playlist.name
        var changedThere = false
        val theirName = remote?.title?.takeIf { it.isNotBlank() }
        if (link.syncedAt == 0L) {
            name = theirName ?: playlist.name
        } else if (playlist.name != link.name) {
            service.rename(link.remoteId, playlist.name)
            changedThere = true
        } else if (theirName != null && theirName != link.name) {
            name = theirName
        }

        val theirs = service.tracks(link.remoteId).filter { it.id.isNotBlank() }.distinctBy { it.id }
        val theirIds = theirs.map { it.id }
        val known = link.known.toMutableMap()
        playlist.songs.forEach { song ->
            val songId = song.track.id
            if (songId !in known) {
                val their = if (song.source == link.pluginId) songId else service.idFor(song)
                // One added from another source may be theirs under an id we only know by name.
                (their ?: theirs.firstOrNull { sameSong(it, song.track) }?.id)?.let { known[songId] = it }
            }
        }
        val here = playlist.songs.mapNotNull { known[it.track.id] }.distinct()
        val plan = syncPlan(link.base, here, theirIds)

        var after = theirs
        if (plan.addThere.isNotEmpty() || plan.removeThere.isNotEmpty()) {
            plan.removeThere.chunked(BATCH).forEach { service.remove(link.remoteId, it) }
            plan.addThere.chunked(BATCH).forEach { service.add(link.remoteId, it) }
            changedThere = true
            after = service.tracks(link.remoteId).filter { it.id.isNotBlank() }.distinctBy { it.id }
        }
        val afterIds = after.mapTo(HashSet()) { it.id }

        // A service may keep a song under another id than the one asked for, or not take it at all.
        val strangers = after.filter { it.id !in theirIds && it.id !in plan.addThere }.toMutableList()
        plan.addThere.filterNot { it in afterIds }.forEach { asked ->
            playlist.songs.filter { known[it.track.id] == asked }.forEach { song ->
                val found = strangers.firstOrNull { sameSong(it, song.track) }
                if (found == null) {
                    known.remove(song.track.id)
                } else {
                    known[song.track.id] = found.id
                    strangers.remove(found)
                }
            }
        }

        val added = theirs.filter { it.id in plan.addHere }.map { OwnSong(it, link.pluginId) }
        added.forEach { known[it.track.id] = it.track.id }
        val dropped = plan.removeHere.toHashSet()
        fun merged(songs: List<OwnSong>) =
            (songs.filterNot { known[it.track.id] in dropped } + added).distinctBy { it.track.id }

        val kept = merged(playlist.songs)
        val mine = kept.mapNotNullTo(LinkedHashSet()) { known[it.track.id] }
        // Nothing left there is not taken to mean everything was removed, so what was shared stays so.
        val base = if (theirs.isEmpty() && link.base.isNotEmpty()) link.base.filter { it in mine }
        else (mine.filter { it in afterIds } + plan.removeThere.filter { it in afterIds })

        val expected = playlist.copy(name = name, songs = kept)
        seen[playlist.id] = signature(expected).hashCode()
        store.update(playlist.id) { current ->
            val still = current.link?.takeIf { it.remoteId == link.remoteId } ?: return@update current
            val songs = merged(current.songs)
            val ids = songs.mapTo(HashSet()) { it.track.id }
            current.copy(
                name = if (current.name == playlist.name) name else current.name,
                songs = songs,
                link = still.copy(
                    name = name,
                    base = base,
                    known = known.filterKeys { it in ids },
                    syncedAt = now(),
                    listed = still.listed || remote != null,
                ),
            )
        }
        if (changedThere) service.changed()
        return true
    }

    private fun sameSong(one: MetadataTrack, other: MetadataTrack) =
        one.title.trim().equals(other.title.trim(), ignoreCase = true) &&
            one.artists.firstOrNull()?.name?.trim()?.lowercase() ==
            other.artists.firstOrNull()?.name?.trim()?.lowercase()

    private suspend fun <T> attempt(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Logger.withTag("SpottyFly").w(e) { "Couldn't sync a playlist" }
        null
    }

    private companion object {
        const val BATCH = 50
        const val SETTLE = 2_000L
    }
}
