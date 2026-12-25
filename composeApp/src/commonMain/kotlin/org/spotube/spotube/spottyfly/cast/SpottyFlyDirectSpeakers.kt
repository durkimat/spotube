/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly.cast

import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.spotube.spotube.spottyfly.SpottyFlySong
import org.spotube.spotube.spottyfly.SpottyFlySpeaker

/**
 * Plays one song at a time on a receiver the phone talks to itself. The queue stays on the phone:
 * [finished] says when to move it on.
 */
class SpottyFlyDirectSpeakers(
    private val platform: SpottyFlyCastPlatform,
    private val relay: SpottyFlyCastRelay,
    private val scope: CoroutineScope,
    private val pollMillis: Long = 1_000,
    /** An address for the same song as MP3, AAC or FLAC, or null if it can't be had that way. */
    private val plainCopy: suspend (source: String) -> String? = { null },
    private val wholeFiles: SpottyFlyWholeFiles? = null,
) {
    private var found: List<SpottyFlyReceiver> = emptyList()
    private var renderer: SpottyFlyRenderer? = null
    private var activeId: String? = null
    private var state = SpottyFlyReceiverState.Idle
    private var volume: Int? = null
    private var title: String? = null
    private var poll: Job? = null
    private val lock = Mutex()
    private val finished_ = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    private var where = SpottyFlyReceiverPosition(0, 0)
    private val playback_ = MutableStateFlow<SpottyFlyRemotePlayback?>(null)

    /** Where the song has got to, or null when nothing is being cast. */
    val playback: StateFlow<SpottyFlyRemotePlayback?> = playback_.asStateFlow()

    /** A song played to its end. */
    val finished: SharedFlow<Unit> = finished_.asSharedFlow()

    fun owns(id: String) = platform.finders.any { id.startsWith(it.prefix) }

    /** Looks around the network. One kind failing doesn't lose the others. */
    suspend fun scan() = coroutineScope {
        val results = platform.finders.map { finder ->
            async {
                try {
                    finder.find()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.withTag("SpottyFly").w(e) { "Couldn't look for ${finder.prefix} receivers" }
                    emptyList()
                }
            }
        }.flatMap { it.await() }
        // The one in use stays listed even if it was slow to answer this time.
        val current = found.filter { old -> old.id == activeId && results.none { it.id == old.id } }
        found = (results + current).sortedBy { it.name.lowercase() }
    }

    fun speakers(): List<SpottyFlySpeaker> = found.map { receiver ->
        val active = receiver.id == activeId
        SpottyFlySpeaker(
            id = receiver.id,
            name = receiver.name,
            playing = active && state == SpottyFlyReceiverState.Playing,
            volume = if (active) volume else null,
            nowPlaying = if (active) title else null,
            kind = receiver.kind,
        )
    }

    /** False if this song can't be sent to a receiver. */
    suspend fun play(id: String, song: SpottyFlySong): Boolean = lock.withLock {
        var source = song.source ?: return@withLock refused("it has no address to send")
        var type = relay.contentType(source) ?: return@withLock refused("it isn't available as one audio file")
        val target = open(id)
        if (!target.plays(type)) {
            val cannot = "the player can't be expected to play $type, and there is no other copy"
            source = plainCopy(source) ?: return@withLock refused(cannot)
            type = relay.contentType(source)?.takeIf(target::plays) ?: return@withLock refused(cannot)
        }
        val receiver = found.firstOrNull { it.id == id }
        Logger.withTag("SpottyFly").i { "Casting to ${receiver?.name} (${receiver?.kind}) as $type" }
        poll?.cancel()
        title = song.title
        state = SpottyFlyReceiverState.Loading
        where = SpottyFlyReceiverPosition(0, 0)
        publish()
        if (target.needsWholeFile && type == "audio/mp4") {
            source = wholeFiles?.fileFor(source) ?: source
        }
        val address = relay.address(target.localAddress, source, type)
        target.load(address, type, song.title, song.artists.joinToString(), song.artwork)
        volume = runCatching { target.volume() }.getOrNull()
        watch(target)
        true
    }

    private fun refused(why: String): Boolean {
        Logger.withTag("SpottyFly").w { "Not casting this song: $why" }
        return false
    }

    suspend fun playPause() {
        val target = renderer ?: return
        if (state == SpottyFlyReceiverState.Playing || state == SpottyFlyReceiverState.Loading) {
            target.pause()
            state = SpottyFlyReceiverState.Paused
        } else {
            // Paused, or stopped by its own remote control, or at the end of the last song.
            target.play()
            state = SpottyFlyReceiverState.Playing
            if (poll?.isActive != true) watch(target)
        }
        publish()
    }

    suspend fun seek(positionMs: Long) {
        val target = renderer ?: return
        val to = positionMs.coerceAtLeast(0)
        target.seek(to)
        where = where.copy(positionMs = to)
        publish()
    }

    private fun publish() {
        playback_.value = if (renderer == null) null else SpottyFlyRemotePlayback(
            positionMs = where.positionMs,
            durationMs = where.durationMs,
            playing = state == SpottyFlyReceiverState.Playing,
            loading = state == SpottyFlyReceiverState.Loading,
        )
    }

    suspend fun setVolume(to: Int) {
        val level = to.coerceIn(0, 100)
        renderer?.setVolume(level)
        volume = level
    }

    suspend fun stop() = lock.withLock {
        poll?.cancel()
        val target = renderer
        renderer = null
        activeId = null
        state = SpottyFlyReceiverState.Idle
        publish()
        if (target != null) {
            runCatching { target.stop() }
            runCatching { target.close() }
        }
        relay.stop()
        platform.keepAwake(false)
    }

    private suspend fun open(id: String): SpottyFlyRenderer {
        renderer?.let { if (activeId == id) return it }
        renderer?.let { old ->
            poll?.cancel()
            runCatching { old.stop() }
            runCatching { old.close() }
            renderer = null
        }
        val finder = platform.finders.first { id.startsWith(it.prefix) }
        val opened = finder.open(id)
        renderer = opened
        activeId = id
        platform.keepAwake(true)
        return opened
    }

    /** Asks how it is getting on, and notices the end of the song. */
    private fun watch(target: SpottyFlyRenderer) {
        poll = scope.launch {
            var started = false
            while (isActive) {
                delay(pollMillis)
                val now = try {
                    target.state()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.withTag("SpottyFly").w(e) { "The receiver didn't answer" }
                    continue
                }
                if (now == SpottyFlyReceiverState.Playing) started = true
                // Some receivers only ever say they've stopped; that means "finished" once it had started.
                val ended = now == SpottyFlyReceiverState.Finished || (started && now == SpottyFlyReceiverState.Idle)
                state = if (ended) SpottyFlyReceiverState.Finished else now
                // A receiver that has stopped often answers 0; keep the last real answer.
                if (now == SpottyFlyReceiverState.Playing || now == SpottyFlyReceiverState.Paused) {
                    runCatching { target.position() }.getOrNull()?.let { where = it }
                }
                publish()
                if (ended) {
                    finished_.emit(Unit)
                    break
                }
            }
        }
    }
}
