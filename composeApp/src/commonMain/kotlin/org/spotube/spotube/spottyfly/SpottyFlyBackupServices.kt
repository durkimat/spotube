/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.spotube.spotube.modules.plugin.PluginAbility
import org.spotube.spotube.modules.plugin.PluginEntry
import org.spotube.spotube.core.zipline.PluginService
import org.spotube.spotube.modules.plugin.PluginManager
import org.spotube.spotube.modules.plugin.PluginManagerStates

/**
 * Runs the plugins Spotube doesn't: it only runs the selected ones, but backup sources must answer
 * too, and a plugin has to be running before it can be signed in to.
 */
class SpottyFlyBackupServices(private val plugins: PluginManager) {
    private val lock = Mutex()
    private val started = HashMap<Pair<String, Long>, PluginService>()

    suspend fun get(ids: List<String>): List<PluginService> = lock.withLock {
        val state = plugins.state.value as? PluginManagerStates.Data ?: return emptyList()
        dropStale(state)
        ids.mapNotNull { id ->
            state.on.firstOrNull { it.id == id && PluginAbility.AUDIO in it.abilities }
                ?.let { running(it, state) }
        }
    }

    /** A running copy of [plugin], whether or not it is selected for anything. */
    suspend fun one(plugin: PluginEntry): PluginService? = lock.withLock {
        val state = plugins.state.value as? PluginManagerStates.Data ?: return null
        dropStale(state)
        if (plugin.id in state.off) return null
        running(plugin, state)
    }

    /** Stops our copy of a plugin, which wouldn't see a sign-in or out made on the selected one. */
    suspend fun forget(id: String) = lock.withLock {
        started.keys.filter { it.first == id }.forEach { key -> runCatching { started.remove(key)?.stop() } }
    }

    /** Stops copies of plugins that have since been removed or replaced. */
    private suspend fun dropStale(state: PluginManagerStates.Data) {
        val installed = state.on.mapTo(HashSet()) { it.id }
        started.keys.filter { (id, generation) -> generation != state.generation || id !in installed }
            .forEach { key -> runCatching { started.remove(key)?.stop() } }
    }

    private suspend fun running(plugin: PluginEntry, state: PluginManagerStates.Data): PluginService? {
        val key = plugin.id to state.generation
        // Only while it is selected: just after it stops being, the one there is on its way out.
        val selected = state.selectedPlugins.values.any { it.id == plugin.id }
        plugins.ziplineServices.value?.values?.firstOrNull { selected && it?.pluginId == plugin.id }?.let { active ->
            // Our own copy would not see a sign-in made on the selected one.
            runCatching { started.remove(key)?.stop() }
            return active
        }
        started[key]?.let { return it }
        return try {
            plugins.createService(plugin).also {
                it.start()
                started[key] = it
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.withTag("SpottyFly").w(e) { "Couldn't start the plugin ${plugin.name}" }
            null
        }
    }
}
