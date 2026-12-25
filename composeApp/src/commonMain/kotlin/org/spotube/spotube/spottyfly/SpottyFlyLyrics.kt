/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeoutOrNull
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.modules.plugin.PluginAbility
import org.spotube.spotube.modules.plugin.PluginManager
import org.spotube.spotube.modules.plugin.PluginManagerStates

private const val SOURCE_MILLIS = 10_000L

/**
 * Asks [sources] in order and stops at the first answer ranked [best]; otherwise gives the highest
 * ranked, the earlier one on a tie. A source that fails or hangs is passed over, and its error is
 * only raised if no other source had anything.
 */
internal suspend fun <S, T : Any> firstBest(sources: List<S>, best: Int, rank: (T) -> Int, ask: suspend (S) -> T?): T? {
    var found: T? = null
    var error: Exception? = null
    for (source in sources) {
        val answer = try {
            withTimeoutOrNull(SOURCE_MILLIS) { ask(source) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.withTag("SpottyFly").w(e) { "A lyrics source failed" }
            error = e
            null
        } ?: continue
        val score = rank(answer)
        if (score > 0 && score > (found?.let(rank) ?: 0)) found = answer
        if (score >= best) break
    }
    return found ?: error?.let { throw it }
}

/** Lyrics from the sources the user switched on, in their order: synced words beat plain ones. */
class SpottyFlyLyrics(
    private val prefs: SpottyFlyPrefs,
    private val plugins: PluginManager,
    private val services: SpottyFlyBackupServices,
) {
    val order: StateFlow<List<SpottyFlySource>?> get() = prefs.lyricsSources

    suspend fun fetch(track: MetadataTrack) = (plugins.state.value as? PluginManagerStates.Data)?.let { state ->
        // The selected plugin leads, as it does for music.
        val main = state.selectedPlugins[PluginAbility.LYRICS]?.id
        val ids = listOfNotNull(main) + prefs.lyricsSources.value.orEmpty().filter { it.on && it.id != main }.map { it.id }
        firstBest(
            ids.mapNotNull { id -> state.plugins.firstOrNull { it.id == id && PluginAbility.LYRICS in it.abilities } },
            best = 2,
            rank = { if (!it.syncedLyrics.isNullOrEmpty()) 2 else if (!it.plainLyrics.isNullOrEmpty()) 1 else 0 },
        ) { plugin -> services.one(plugin)?.use { lyricsAPI.getLyrics(track) } }
    }
}
