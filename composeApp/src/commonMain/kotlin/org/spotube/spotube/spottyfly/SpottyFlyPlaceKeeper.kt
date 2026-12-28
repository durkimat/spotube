/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.spotube.spotube.core.audioplayer.AudioPlayerInterface
import org.spotube.spotube.core.audioplayer.AudioPlayerQueue
import org.spotube.spotube.core.audioplayer.PlayerState
import org.spotube.spotube.core.audioplayer.QueueEntry
import org.spotube.spotube.spottyfly.cast.SpottyFlyRemotePlayback

private const val EVERY_MS = 5_000L
private const val EARLY_MS = 30_000L
private const val CLOSE_MS = 10_000L

/** Notes how far into an episode or chapter the player has got, so that it can be taken up again. */
internal class SpottyFlyPlaceKeeper(
    private val queue: AudioPlayerQueue,
    private val player: AudioPlayerInterface,
    private val broadcast: SpottyFlyBroadcast,
    /** Where a speaker has got to, while one is playing instead of the phone. */
    private val remote: StateFlow<SpottyFlyRemotePlayback?>,
    private val scope: CoroutineScope,
) {
    fun start() {
        // However it was started (the play button after reopening the app, or coming back from a
        // speaker), a part-heard one carries on from its place.
        scope.launch {
            val url = queue.currentQueueEntryFlow.map { (it as? QueueEntry.LocalTrack)?.url }
            combine(url, remote.map { it != null }) { current, casting -> current.takeUnless { casting } }
                .distinctUntilChanged()
                .collectLatest { if (it != null) takeUp(it) }
        }
        scope.launch {
            var before: String? = null
            var last = 0L
            while (isActive) {
                delay(EVERY_MS)
                val entry = queue.currentQueueEntryFlow.value as? QueueEntry.LocalTrack
                val cast = remote.value
                val position = cast?.positionMs ?: player.positionFlow.value.inWholeMilliseconds
                val going = cast?.playing ?: (player.playerStateFlow.value != PlayerState.BUFFERING)
                // Only once the same one has been playing for two looks: just after a change, the
                // position can still be the last one's.
                if (entry != null && entry.url == before && position != last && going && !notThereYet(entry.url, position, cast)) {
                    val length = cast?.durationMs?.takeIf { it > 0 } ?: player.durationFlow.value.inWholeMilliseconds
                        .takeIf { cast == null } ?: entry.duration
                    broadcast.reached(entry.url, entry.name, position, length)
                }
                before = entry?.url
                last = position
            }
        }
    }

    private suspend fun takeUp(url: String) {
        // A spot the listener chose wins over the place kept, which is read now: what is noted once it is
        // playing may be the start.
        val chosen = broadcast.takeAim(url)
        val target = chosen
            ?: broadcast.place(url)?.takeIf { !it.finished && it.positionMs > EARLY_MS }
                ?.let { rewound(it, broadcast.saved.value.listening.rewind) }
            ?: return
        combine(player.durationFlow, player.playerStateFlow) { length, state ->
            // Gone to even while paused (after reopening the app, say), so the screen shows where the book is.
            val ready = state == PlayerState.PLAYING || state == PlayerState.PAUSED || state == PlayerState.READY
            length.inWholeMilliseconds > target && ready
        }.first { it }
        if (chosen != null || abs(player.positionFlow.value.inWholeMilliseconds - target) > CLOSE_MS) {
            player.seekTo(target.milliseconds)
        }
    }

    /** A speaker starts at the beginning and is then moved on; that mustn't replace the place kept. */
    private fun notThereYet(url: String, position: Long, cast: SpottyFlyRemotePlayback?) =
        cast != null && position < EARLY_MS && (broadcast.place(url)?.positionMs ?: 0) > EARLY_MS * 2
}
