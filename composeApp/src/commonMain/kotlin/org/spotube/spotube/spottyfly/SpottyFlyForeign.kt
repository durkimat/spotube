/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import co.touchlab.kermit.Logger
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.zipline.PluginService

private const val KEPT = 3000

/**
 * Which service a playlist, album or artist came from, when it wasn't the one being browsed, so that opening it
 * asks the right one. Kept, as what was played is opened again after a restart.
 */
class SpottyFlyForeign(
    dir: Path,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
    private val selected: () -> String?,
    private val start: suspend (String) -> PluginService?,
) {
    private val file = dir / "foreign.json"
    private val lock = kotlinx.atomicfu.locks.SynchronizedObject()
    private val from = LinkedHashMap<String, String>().apply {
        runCatching { putAll(Json.decodeFromString<Map<String, String>>(fileSystem.read(file) { readUtf8() })) }
    }

    fun note(ids: List<String>, pluginId: String) = kotlinx.atomicfu.locks.synchronized(lock) {
        var changed = false
        ids.forEach {
            if (from[it] != pluginId) {
                from.remove(it)
                from[it] = pluginId
                changed = true
            }
        }
        if (!changed) return@synchronized
        while (from.size > KEPT) from.remove(from.keys.first())
        runCatching {
            file.parent?.let(fileSystem::createDirectories)
            fileSystem.write(file) { writeUtf8(Json.encodeToString<Map<String, String>>(from)) }
        }.onFailure { Logger.withTag("SpottyFly").w(it) { "Couldn't save where things came from" } }
    }

    /** What is found inside something from elsewhere is from there too. */
    fun noteFrom(of: String, ids: List<String>) {
        sourceOf(of)?.let { note(ids, it) }
    }

    fun noteTracks(of: String, tracks: List<MetadataTrack>) =
        noteFrom(of, tracks.flatMap { track -> listOfNotNull(track.album?.id) + track.artists.map { it.id } })

    fun sourceOf(id: String): String? = kotlinx.atomicfu.locks.synchronized(lock) { from[id] }

    /** The service to ask about [id], or null for the one being browsed. */
    suspend fun service(id: String): PluginService? {
        val source = sourceOf(id) ?: return null
        return if (source == selected()) null else start(source)
    }
}
