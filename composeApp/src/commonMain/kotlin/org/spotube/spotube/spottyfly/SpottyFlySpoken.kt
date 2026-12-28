/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import kotlin.math.abs
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.spotube.spotube.core.audioplayer.AudioPlayerInterface
import org.spotube.spotube.core.audioplayer.AudioPlayerQueue
import org.spotube.spotube.core.audioplayer.PlayerState
import org.spotube.spotube.core.audioplayer.QueueEntry

/** One chapter or episode in what is queued: a whole file, or a stretch of one. */
internal data class Part(
    /** Which file in the queue. */
    val file: Int,
    val title: String,
    val startMs: Long,
    /** 0 where the file's length isn't known. */
    val endMs: Long,
)

/** The chapters of the queued [files] (name, address, length), split where one file holds several. */
internal fun spokenParts(files: List<Triple<String, String, Long>>, marks: Map<String, List<Mark>>): List<Part> =
    files.flatMapIndexed { index, (name, url, length) ->
        val inside = marks[url].orEmpty()
        if (inside.isEmpty()) listOf(Part(index, name, 0, length))
        else inside.map { Part(index, it.title, it.startMs, it.endMs) }
    }

/** Which of [parts] is playing, [positionMs] into queued file [file]; -1 for none. */
internal fun partAt(parts: List<Part>, file: Int, positionMs: Long): Int {
    val at = parts.indexOfLast { it.file == file && it.startMs <= positionMs + 500 }
    return if (at >= 0) at else parts.indexOfFirst { it.file == file }
}

/** How far to step back on coming back after [awayMs]: little after a short break, more after a long one. */
internal fun rewindFor(awayMs: Long): Long = when {
    awayMs < 10_000 -> 0
    awayMs < 60_000 -> 3_000
    awayMs < 10 * 60_000 -> 10_000
    awayMs < 60 * 60_000 -> 15_000
    awayMs < 24 * 60 * 60_000 -> 20_000
    else -> 30_000
}

/** Where to take [place] up again. */
internal fun rewound(place: Place, wanted: Boolean, now: Long = Clock.System.now().toEpochMilliseconds()): Long =
    if (!wanted || place.at <= 0) place.positionMs
    else (place.positionMs - rewindFor(now - place.at)).coerceAtLeast(0)

/** What the sleep timer does besides stopping. */
interface SpottyFlySleepExtras {
    val fade: Boolean
}

internal class SpottyFlyPhoneSleepExtras(
    private val broadcast: SpottyFlyBroadcast,
) : SpottyFlySleepExtras {
    override val fade get() = broadcast.saved.value.listening.fade
}

/**
 * Plays each book and podcast at its own speed and everything else at normal speed, keeps them in
 * order, and steps back a little when one is carried on after a pause.
 */
internal class SpottyFlyListeningService(
    private val queue: AudioPlayerQueue,
    private val player: AudioPlayerInterface,
    private val broadcast: SpottyFlyBroadcast,
    private val scope: CoroutineScope,
) {
    fun start() {
        scope.launch {
            var changed = false
            val url = queue.currentQueueEntryFlow.map { (it as? QueueEntry.LocalTrack)?.url }.distinctUntilChanged()
            combine(url, broadcast.saved.map { it.listening.speeds }.distinctUntilChanged()) { current, speeds ->
                val origin = current?.let(broadcast::originOf)
                origin to (origin?.let { speeds[it.id] } ?: 1f)
            }.distinctUntilChanged().collect { (origin, speed) ->
                // Music's speed is left alone (a Jam sets it), unless it was changed here.
                if (origin == null && !changed) return@collect
                runCatching {
                    player.setPlaybackSpeed(speed)
                    // Chapters in any order are no use, whatever was last set for music.
                    if (origin?.book == true) player.shuffle(false)
                }
                changed = speed != 1f
            }
        }
        scope.launch {
            var paused: Pair<String, Long>? = null
            player.playerStateFlow.collect { state ->
                val url = (queue.currentQueueEntryFlow.value as? QueueEntry.LocalTrack)?.url
                val now = Clock.System.now().toEpochMilliseconds()
                if (state == PlayerState.PAUSED) {
                    if (url != null && broadcast.originOf(url) != null && paused?.first != url) paused = url to now
                } else if (state == PlayerState.PLAYING) {
                    val since = paused?.takeIf { it.first == url }?.second
                    paused = null
                    if (since == null || !broadcast.saved.value.listening.rewind) return@collect
                    val back = rewindFor(now - since)
                    val position = player.positionFlow.value.inWholeMilliseconds
                    // Near the start it is being taken up from its kept place instead.
                    if (back > 0 && position > 5_000) {
                        runCatching { player.seekTo((position - back).coerceAtLeast(0).milliseconds) }
                    }
                }
            }
        }
    }
}
