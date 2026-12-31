/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.spotube.plugin_interfaces.plugin_apis.metadata.common.PaginationStrategy
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.modules.plugin.PluginManager
import org.spotube.spotube.modules.plugin.PluginManagerStates
import org.spotube.spotube.modules.search.SearchRepository

/** The music service in use, as a place in the song radio's list. */
internal const val RADIO_SERVICE = "service"

/** Fewer suggestions than this, and the next source is asked too. */
private const val ENOUGH = 5

/** The song radio's sources in the listener's order: [saved] where they have one, both on to start with. */
internal fun radioOrder(saved: List<SpottyFlySource>?): List<SpottyFlySource> {
    val all = listOf(RADIO_SERVICE, BRAINZ_ID)
    val kept = saved.orEmpty().filter { it.id in all }.distinctBy { it.id }
    return kept + all.filter { id -> kept.none { it.id == id } }.map { SpottyFlySource(it, true) }
}

/** The most songs by the artist a radio started from that it may have. */
private const val OWN_MOST = 5

/** [found] without the song itself, and with no more than a few by its artists: a radio is for others too. */
internal fun variedRadio(found: List<MetadataTrack>, seed: MetadataTrack, most: Int = OWN_MOST): List<MetadataTrack> {
    // By name: the sources don't share their numbers for artists.
    val own = seed.artists.mapTo(HashSet()) { it.name.trim().lowercase() }
    var kept = 0
    return found.filter { it.id != seed.id }.distinctBy { it.id }.filter { song ->
        song.artists.none { it.name.trim().lowercase() in own } || kept++ < most
    }
}

/** What the sources asked so far have between them, asking no more once that is [enough]. */
internal suspend fun <T> untilEnough(
    asks: List<suspend () -> List<T>>,
    enough: (List<T>) -> Boolean = { it.size >= ENOUGH },
): List<T> {
    val found = mutableListOf<T>()
    for (ask in asks) {
        found += ask()
        if (enough(found)) break
    }
    return found
}

/**
 * Songs like some others, for "Start a radio" and endless playback: from the music service, from
 * ListenBrainz, or both, as the listener has put them.
 */
internal class SpottyFlySuggestions(
    private val plugins: PluginManager,
    private val services: SpottyFlyBackupServices,
    private val search: SearchRepository,
    private val prefs: SpottyFlyPrefs,
    private val brainzSignedIn: suspend () -> Boolean,
) {
    suspend fun like(
        seeds: List<MetadataTrack>,
        limit: Int,
        enough: (List<MetadataTrack>) -> Boolean = { it.size >= ENOUGH },
    ): List<MetadataTrack> {
        // The list is only offered with ListenBrainz signed in beside another service; without that,
        // what was chosen there must not leave the radio with nobody to ask.
        val choosing = plugins.selectedMetadataPlugin.value?.pluginId != BRAINZ_ID && attempt { brainzSignedIn() } == true
        val ids = if (choosing) radioOrder(prefs.radioSources.value).filter { it.on }.map { it.id }
        else listOf(RADIO_SERVICE)
        return untilEnough(
            ids.map { id ->
                suspend {
                    attempt { if (id == RADIO_SERVICE) fromService(seeds, limit) else fromBrainz(seeds, limit) }.orEmpty()
                }
            },
            enough,
        ).distinctBy { it.id }
    }

    private suspend fun fromService(seeds: List<MetadataTrack>, limit: Int): List<MetadataTrack> {
        val plugin = plugins.selectedMetadataPlugin.value ?: return emptyList()
        return plugins.withScope {
            plugin.use { metadataTrackAPI.recommendationsBasedOnTracks(seeds.map { it.id }, limit = limit) }
        }
    }

    /** ListenBrainz knows songs by its own numbers: the seed is found there, and what it suggests found here. */
    private suspend fun fromBrainz(seeds: List<MetadataTrack>, limit: Int): List<MetadataTrack> {
        val state = plugins.state.value as? PluginManagerStates.Data ?: return emptyList()
        val entry = state.plugins.firstOrNull { it.id == BRAINZ_ID } ?: return emptyList()
        val main = plugins.selectedMetadataPlugin.value?.pluginId
        val seed = seeds.firstOrNull() ?: return emptyList()
        val artist = seed.artists.firstOrNull()?.name ?: return emptyList()
        val brainz = services.one(entry) ?: return emptyList()
        val suggested = plugins.withScope {
            brainz.use {
                val there = metadataSearchAPI.searchTracks("${seed.title} $artist", PaginationStrategy.Offset(0, 20))
                    .items.map { it.data }
                val same = matchSong(Wanted(seed.title, artist), there) ?: return@use emptyList()
                metadataTrackAPI.recommendationsBasedOnTracks(listOf(same.id), limit = limit)
            }
        }
        // With no music service they can be played as they are.
        if (main == null) return suggested
        return suggested.chunked(5).flatMap { few ->
            coroutineScope {
                few.map { song ->
                    async {
                        val by = song.artists.joinToString(" ") { it.name }
                        attempt {
                            matchSong(
                                Wanted(song.title, song.artists.firstOrNull()?.name.orEmpty()),
                                search.searchTracks("${song.title} $by").items.map { it.data },
                            )
                        }
                    }
                }.awaitAll().filterNotNull()
            }
        }
    }

    private suspend fun <T> attempt(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Logger.withTag("SpottyFly").w(e) { "Couldn't get suggestions" }
        null
    }
}
