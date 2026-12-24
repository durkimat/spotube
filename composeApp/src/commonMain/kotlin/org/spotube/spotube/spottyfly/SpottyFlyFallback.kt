/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import kotlinx.coroutines.flow.StateFlow
import org.spotube.spotube.core.zipline.PluginService
import kotlin.time.Clock

/**
 * Tries the user's backup music sources when the main audio plugin can't supply a song. It only
 * decides the order; the stream repository does the trying.
 */
class SpottyFlyFallback(
    private val chosen: StateFlow<List<String>>,
    private val services: suspend (List<String>) -> List<PluginService>,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private data class Used(val pluginId: String, val at: Long)

    private val lock = kotlinx.atomicfu.locks.SynchronizedObject()
    private val used = HashMap<String, Used>()
    /** Track id to the sources whose audio for it was refused, and when. */
    private val refused = HashMap<String, Map<String, Long>>()

    /** The sources to try for [trackId], best first. Just [main] unless backups are switched on. */
    suspend fun candidates(trackId: String, main: PluginService): List<PluginService> {
        val ids = chosen.value.filter { it != main.pluginId }
        val all = listOf(main) + services(ids)
        if (all.size == 1) return all
        return kotlinx.atomicfu.locks.synchronized(lock) {
            val bad = refused[trackId].orEmpty().filterValues { now() - it < MEMORY_MILLIS }
            val good = used[trackId]?.takeIf { now() - it.at < MEMORY_MILLIS }?.pluginId
            // Sorting is stable, so otherwise the user's order stands. Refused ones go last,
            // the longest ago first.
            all.sortedWith(
                compareBy<PluginService> { bad[it.pluginId] ?: 0L }.thenBy { if (it.pluginId == good) 0 else 1 }
            )
        }
    }

    fun worked(trackId: String, pluginId: String) = kotlinx.atomicfu.locks.synchronized(lock) {
        used[trackId] = Used(pluginId, now())
    }

    /** The audio last supplied for [trackId] couldn't be fetched: prefer another source next time. */
    fun failed(trackId: String) = kotlinx.atomicfu.locks.synchronized(lock) {
        val last = used.remove(trackId) ?: return@synchronized
        refused[trackId] = refused[trackId].orEmpty() + (last.pluginId to now())
    }

    fun forget(trackId: String) = kotlinx.atomicfu.locks.synchronized(lock) {
        used -= trackId
        refused -= trackId
    }

    private companion object {
        const val MEMORY_MILLIS = 30 * 60_000L
    }
}
