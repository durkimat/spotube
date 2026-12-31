/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.spotube.spotube.core.i18n.getString
import org.koin.mp.KoinPlatform
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.audioplayer.AudioPlayerQueue
import org.spotube.spotube.core.audioplayer.QueueEntry
import org.spotube.spotube.modules.artist.ArtistRepository
import org.spotube.spotube.modules.blacklist.BlacklistRepository
import org.spotube.spotube.modules.plugin.PluginManager
import spotube.composeapp.generated.resources.*

private const val RADIO_LENGTH = 30
private const val VARIED_ENOUGH = 15

/** The songs a radio from [seed] is made of: no repeats, nothing blocked, nothing already queued. */
internal fun spottyFlyRadioPick(
    seed: MetadataTrack,
    found: List<MetadataTrack>,
    queued: Set<String>,
    blockedTracks: Set<String>,
    blockedArtists: Set<String>,
    length: Int = RADIO_LENGTH,
): List<MetadataTrack> = found.asSequence()
    .filter { it.id != seed.id && it.id !in queued && it.id !in blockedTracks }
    .filter { track -> track.artists.none { it.id in blockedArtists } }
    .distinctBy { it.id }
    .take(length)
    .toList()

/** Plays more music like one song. */
internal class SpottyFlyRadio(
    private val plugins: PluginManager,
    private val artists: ArtistRepository,
    private val blacklist: BlacklistRepository,
    private val queue: AudioPlayerQueue,
    private val scope: CoroutineScope,
    private val suggestions: SpottyFlySuggestions,
) {
    private val state = MutableStateFlow<String?>(null)
    /** What to tell the listener, for a few seconds. */
    val notice: StateFlow<String?> = state.asStateFlow()
    private var job: Job? = null
    private var clearing: Job? = null

    fun start(seed: MetadataTrack) {
        job?.cancel()
        job = scope.launch {
            try {
                say(getString(Res.string.spottyfly_radio_finding), lasting = true)
                play(seed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.withTag("SpottyFly").w(e) { "Couldn't start a radio" }
                say(getString(Res.string.spottyfly_radio_failed))
            }
        }
    }

    private suspend fun play(seed: MetadataTrack) {
        val found = similar(seed)
        val playing = (queue.getCurrentQueueEntry() as? QueueEntry.StreamingTrack)?.track?.id == seed.id
        // While the song itself is playing, its radio follows it instead of restarting it.
        val queued = if (playing) {
            queue.getQueue().mapNotNullTo(HashSet()) { (it as? QueueEntry.StreamingTrack)?.track?.id }
        } else emptySet()
        val blockedTracks = blacklist.blacklistedTracks.first().mapTo(HashSet()) { it.id }
        val blockedArtists = blacklist.blacklistedArtists.first().mapTo(HashSet()) { it.id }
        val picked = spottyFlyRadioPick(seed, found, queued, blockedTracks, blockedArtists)
        if (picked.isEmpty()) {
            val waiting = spottyFlyRadioPick(seed, found, emptySet(), blockedTracks, blockedArtists).isNotEmpty()
            say(getString(if (waiting) Res.string.spottyfly_radio_queued else Res.string.spottyfly_radio_failed))
            return
        }
        val entries = picked.map { QueueEntry.StreamingTrack(track = it, url = "") }
        if (playing) {
            queue.addAllAfterCurrent(entries)
            say(
                if (picked.size == 1) getString(Res.string.spottyfly_radio_next_one)
                else getString(Res.string.spottyfly_radio_next, picked.size),
            )
        } else {
            queue.load(listOf(QueueEntry.StreamingTrack(track = seed, url = "")) + entries, autoPlay = true)
            say(getString(Res.string.spottyfly_radio_started, seed.title))
        }
    }

    /** What the song radio's sources suggest, or songs by the artist and those like them. */
    private suspend fun similar(seed: MetadataTrack): List<MetadataTrack> {
        // Another source is asked while there is too little once the artist's own are limited.
        val enough = { found: List<MetadataTrack> -> variedRadio(found, seed).size >= VARIED_ENOUGH }
        val suggested = suggestions.like(listOf(seed), RADIO_LENGTH, enough)
        if (enough(suggested)) return variedRadio(suggested, seed)
        val artist = seed.artists.firstOrNull()?.id?.takeIf { it.isNotBlank() } ?: return variedRadio(suggested, seed)
        val own = attempt { artists.topTracks(artist) }.orEmpty()
        val others = attempt { artists.relatedArtists(artist)?.items }.orEmpty().take(5)
            .flatMap { other -> attempt { artists.topTracks(other.id) }.orEmpty().take(5) }
        return variedRadio(suggested + (own.take(8) + others).shuffled(), seed)
    }

    private suspend fun <T> attempt(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Logger.withTag("SpottyFly").w(e) { "The music service couldn't suggest songs" }
        null
    }

    private fun say(text: String, lasting: Boolean = false) {
        clearing?.cancel()
        state.value = text
        if (!lasting) clearing = scope.launch {
            delay(3_500)
            state.value = null
        }
    }
}

/** "Start radio" in a song's menu. */
internal fun spottyFlyStartRadio(track: MetadataTrack) = KoinPlatform.getKoin().get<SpottyFlyRadio>().start(track)
