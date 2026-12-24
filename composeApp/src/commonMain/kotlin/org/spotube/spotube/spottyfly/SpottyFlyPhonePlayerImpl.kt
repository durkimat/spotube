/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import org.spotube.spotube.core.audioplayer.AudioPlayerInterface
import org.spotube.spotube.core.audioplayer.AudioPlayerQueue
import org.spotube.spotube.core.audioplayer.PlayerState
import org.spotube.spotube.core.audioplayer.QueueEntry

internal class AppPhonePlayer(
    private val queue: AudioPlayerQueue,
    private val player: AudioPlayerInterface,
) : SpottyFlyPhonePlayer {
    override fun upcoming(): List<SpottyFlySong> {
        val entries = queue.queueFlow.value
        val start = entries.indexOf(queue.currentQueueEntryFlow.value).coerceAtLeast(0)
        return entries.drop(start).map { entry ->
            when (entry) {
                is QueueEntry.StreamingTrack -> SpottyFlySong(
                    entry.track.title, entry.track.artists.map { it.name }, entry.track.externalUri,
                )
                is QueueEntry.LocalTrack -> SpottyFlySong(entry.name, entry.artists, null)
            }
        }
    }

    override val current = combine(queue.currentQueueEntryFlow, player.playerStateFlow) { entry, state ->
        // Queue entries for streamed songs carry no address, so tell songs apart by what they are.
        val song: Any? = when (entry) {
            is QueueEntry.StreamingTrack -> entry.track.id
            is QueueEntry.LocalTrack -> entry.name to entry.artists
            null -> null
        }
        song to (state == PlayerState.PLAYING)
    }

    override suspend fun pause() = withContext(Dispatchers.Main) { player.pause() }
}
