/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import org.spotube.spotube.core.audioplayer.AudioPlayerInterface
import org.spotube.spotube.core.audioplayer.AudioPlayerQueue
import org.spotube.spotube.core.audioplayer.LoopState
import org.spotube.spotube.core.audioplayer.PlayerState
import org.spotube.spotube.core.audioplayer.QueueEntry
import org.spotube.spotube.core.server.ActiveProxyPort
import kotlin.time.Duration.Companion.milliseconds

internal class AppPhonePlayer(
    private val queue: AudioPlayerQueue,
    private val player: AudioPlayerInterface,
    private val port: () -> Int? = { ActiveProxyPort.value },
    /** How far into the episode or chapter at an address listening got. */
    private val leftAt: (String) -> Long = { 0 },
    /** A speaker can't read the phone's saved copy, so it is given where that came from. */
    private val webAddress: (String) -> String = { it },
) : SpottyFlyPhonePlayer {
    override fun upcoming(): List<SpottyFlySong> {
        val entries = queue.queueFlow.value
        val start = entries.indexOf(queue.currentQueueEntryFlow.value).coerceAtLeast(0)
        return entries.drop(start).map { entry ->
            when (entry) {
                is QueueEntry.StreamingTrack -> SpottyFlySong(
                    entry.track.title, entry.track.artists.map { it.name }, entry.track.externalUri,
                    source = entry.url.ifBlank { songAddress(entry.track.id) }, artwork = entry.artworkUrl,
                )
                is QueueEntry.LocalTrack -> {
                    // Radio, podcasts and books have addresses of their own; a file on the phone doesn't.
                    val web = webAddress(entry.url).takeIf { it.startsWith("http") }
                    val live = entry.album == LIVE_RADIO
                    // A file of the listener's own is sent as it is, from where it lies.
                    val file = entry.url.takeIf { it.startsWith("content:") || it.startsWith("/") }
                    SpottyFlySong(
                        entry.name, entry.artists, null, source = web ?: file, artwork = entry.artworkUrl,
                        live = live, startMs = if (web == null || live) 0 else leftAt(web),
                    )
                }
            }
        }
    }

    /** Entries are queued without an address; this is the one the player itself fills in. */
    private fun songAddress(trackId: String): String? = port()?.let { "http://127.0.0.1:$it/stream/$trackId" }

    private fun songKey(entry: QueueEntry): Any = when (entry) {
        is QueueEntry.StreamingTrack -> entry.track.id
        is QueueEntry.LocalTrack -> entry.name to entry.artists
    }

    override val current = combine(queue.currentQueueEntryFlow, player.playerStateFlow) { entry, state ->
        // Queue entries for streamed songs carry no address, so tell songs apart by what they are.
        val song: Any? = entry?.let(::songKey)
        song to (state == PlayerState.PLAYING)
    }

    override suspend fun skip(forward: Boolean) = withContext(Dispatchers.Main) {
        if (forward) player.skipToNext() else player.skipToPrevious()
    }

    override fun repeatsCurrent(): Boolean = when (player.loopStateFlow.value) {
        LoopState.ONE -> true
        // Round a queue of one is the same song again, which the player wouldn't call a new one.
        LoopState.ALL -> queue.queueFlow.value.size == 1
        else -> false
    }

    override suspend fun returnTo(key: Any): Boolean = withContext(Dispatchers.Main) {
        val index = queue.queueFlow.value.indexOfFirst { songKey(it) == key }
        if (index >= 0) {
            queue.jumpTo(index, autoPlay = false)
            player.pause()
        }
        index >= 0
    }

    override suspend fun pause() = withContext(Dispatchers.Main) { player.pause() }
    override suspend fun play() = withContext(Dispatchers.Main) { player.play() }
    override fun positionMs(): Long = player.positionFlow.value.inWholeMilliseconds
    override suspend fun seek(positionMs: Long) = withContext(Dispatchers.Main) {
        player.seekTo(positionMs.milliseconds)
    }
}
