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
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack

/** The id of the download switch for the accounts' likes, which used to be Liked Songs. */
const val ACCOUNT_LIKES_ID = "account_likes"

/**
 * The listener's own favourites, kept on this phone. Nothing here is sent to any service, so a
 * family sharing an account doesn't share these.
 */
class SpottyFlyFavourites(private val directory: Path, private val fileSystem: FileSystem = FileSystem.SYSTEM) {
    private val file = directory / "favourites.json"
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(MetadataTrack.serializer())
    private val lock = Mutex()

    /** True until the list has first been written: an install from before favourites were its own. */
    val isNew: Boolean = !fileSystem.exists(file)

    private val _tracks = MutableStateFlow(load())

    /** Newest first. */
    val tracks: StateFlow<List<MetadataTrack>> = _tracks.asStateFlow()

    init {
        if (isNew) runCatching { store(emptyList()) }
    }

    suspend fun add(added: List<MetadataTrack>) = lock.withLock {
        val held = _tracks.value.mapTo(HashSet()) { it.id }
        store(added.filter { it.id !in held }.distinctBy { it.id } + _tracks.value)
    }

    suspend fun remove(ids: Collection<String>) = lock.withLock { store(_tracks.value.filterNot { it.id in ids }) }

    private fun store(all: List<MetadataTrack>) {
        fileSystem.createDirectories(directory)
        val part = directory / "favourites.json.part"
        fileSystem.write(part) { writeUtf8(json.encodeToString(serializer, all)) }
        fileSystem.atomicMove(part, file)
        _tracks.value = all
    }

    private fun load(): List<MetadataTrack> = try {
        if (fileSystem.exists(file)) json.decodeFromString(serializer, fileSystem.read(file) { readUtf8() })
        else emptyList()
    } catch (e: Exception) {
        Logger.withTag("SpottyFly").w(e) { "Couldn't read the favourites" }
        // Kept aside rather than overwritten by the next change.
        runCatching { fileSystem.copy(file, directory / "favourites.json.unreadable") }
        emptyList()
    }
}
