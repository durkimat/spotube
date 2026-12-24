/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.spotube.spotube.modules.plugin.PluginAbility
import org.spotube.spotube.core.zipline.PluginService
import org.spotube.spotube.modules.plugin.PluginManager
import org.spotube.spotube.modules.plugin.PluginManagerStates

/** Keeps the backup audio plugins running; Spotube itself only runs the selected ones. */
internal class SpottyFlyBackupServices(private val plugins: PluginManager) {
    private val lock = Mutex()
    private val started = HashMap<Pair<String, Long>, PluginService>()

    suspend fun get(ids: List<String>): List<PluginService> = lock.withLock {
        val state = plugins.state.value as? PluginManagerStates.Data ?: return emptyList()
        val wanted = ids.mapNotNull { id ->
            state.plugins.firstOrNull { it.id == id && PluginAbility.AUDIO in it.abilities }
        }
        // Switched off, removed or updated: stop the old copy.
        val keys = wanted.mapTo(HashSet()) { it.id to state.generation }
        started.keys.filter { it !in keys }.forEach { key ->
            runCatching { started.remove(key)?.stop() }
        }
        wanted.mapNotNull { plugin ->
            plugins.ziplineServices.value?.values?.firstOrNull { it?.pluginId == plugin.id }
                ?: started[plugin.id to state.generation]
                ?: try {
                    plugins.createService(plugin).also {
                        it.start()
                        started[plugin.id to state.generation] = it
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.withTag("SpottyFly").w(e) { "Couldn't start the backup source ${plugin.name}" }
                    null
                }
        }
    }
}
