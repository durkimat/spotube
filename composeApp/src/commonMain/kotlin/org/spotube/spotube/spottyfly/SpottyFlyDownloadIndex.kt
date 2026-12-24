/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import co.touchlab.kermit.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.modules.downloads.DownloadItem
import org.spotube.spotube.modules.downloads.DownloadStatus

/**
 * What has been downloaded, with enough about each song to list it after a restart and with no
 * connection. Upstream remembers only which file holds which track id.
 */
class SpottyFlyDownloadIndex(
    dir: Path,
    downloads: Flow<List<DownloadItem>>,
    scope: CoroutineScope,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
) {
    private val file = dir / "downloads.json"
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(MetadataTrack.serializer())

    private val state = MutableStateFlow(load())
    val tracks: StateFlow<List<MetadataTrack>> = state.asStateFlow()

    init {
        scope.launch {
            downloads.collect { items ->
                add(items.filter { it.status == DownloadStatus.Completed }.mapNotNull { it.track })
            }
        }
    }

    private fun add(finished: List<MetadataTrack>) {
        val known = state.value.mapTo(HashSet()) { it.id }
        val fresh = finished.distinctBy { it.id }.filter { it.id !in known }
        if (fresh.isEmpty()) return
        state.value = state.value + fresh
        save()
    }

    fun remove(ids: Set<String>) {
        state.value = state.value.filter { it.id !in ids }
        save()
    }

    private fun save() {
        try {
            fileSystem.createDirectories(file.parent!!)
            val temporary = file.parent!! / "downloads.json.tmp"
            fileSystem.write(temporary) { writeUtf8(json.encodeToString(serializer, state.value)) }
            fileSystem.atomicMove(temporary, file)
        } catch (e: Exception) {
            Logger.withTag("SpottyFly").w(e) { "Couldn't save the list of downloads" }
        }
    }

    private fun load(): List<MetadataTrack> = try {
        if (fileSystem.exists(file)) json.decodeFromString(serializer, fileSystem.read(file) { readUtf8() })
        else emptyList()
    } catch (e: Exception) {
        Logger.withTag("SpottyFly").w(e) { "Couldn't read the list of downloads" }
        emptyList()
    }
}
