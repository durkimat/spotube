/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly.cast

import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource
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
    private val choices: SpottyFlyCastChoices = SpottyFlyCastChoices.InMemory(),
    /** How long a player is given to start before the song is tried another way. */
    private val startLimitMillis: Long = 20_000,
) {
    private var found: List<SpottyFlyReceiver> = emptyList()
    private var renderer: SpottyFlyRenderer? = null
    private var activeId: String? = null
    private var state = SpottyFlyReceiverState.Idle
    private var volume: Int? = null
    private var volumeTop = 100
    private var title: String? = null
    private var poll: Job? = null
    private val lock = Mutex()
    private val finished_ = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    private var where = SpottyFlyReceiverPosition(0, 0)
    private val failed_ = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** The player took the song but wouldn't play it, in any form we could send. */
    val failed: SharedFlow<Unit> = failed_.asSharedFlow()

    /** The song being sent and the forms still to be tried. */
    private class Sending(
        val id: String,
        val song: SpottyFlySong,
        val source: String,
        val type: String,
        /** The song as the queue knows it, which stays the same when a copy of it is fetched. */
        val key: String,
        val accepted: List<String>,
        val ladder: List<SpottyFlyCastFormat>,
        var rung: Int = -1,
    )
    private var sending: Sending? = null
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
            volumeTop = if (active) volumeTop else 100,
            nowPlaying = if (active) title else null,
            kind = receiver.kind,
        )
    }

    /** The song left playing while the one after it is looked for. */
    private class Held(
        val sending: Sending,
        val title: String?,
        val state: SpottyFlyReceiverState,
        val where: SpottyFlyReceiverPosition,
        val target: SpottyFlyRenderer,
    )

    /** Whether the last song that couldn't be played left the one before it playing. */
    var carriedOn = false
        private set

    /**
     * False if this song can't be sent to a receiver. Whatever was playing stops at once, as
     * finding the new song can take a while, unless [keepPlaying] says it is the same song. A
     * renderer that [handsOver][SpottyFlyRenderer.handsOver] plays the old one until the new is
     * ready, and goes on with it if the new one can't be had.
     */
    suspend fun play(id: String, song: SpottyFlySong, keepPlaying: Boolean = false): Boolean = lock.withLock {
        carriedOn = false
        val held = if (!keepPlaying && activeId == id) makeWay(song) else null
        val sent = try {
            start(id, song)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            held?.let(::carryOn)
            throw e
        }
        if (!sent) held?.let(::carryOn)
        sent
    }

    private suspend fun start(id: String, song: SpottyFlySong): Boolean {
        var source = song.source?.let { sendable(it) } ?: return refused("it has no address to send")
        var type = relay.contentType(source) ?: return refused("it isn't available as one audio file")
        val joining = renderer == null || activeId != id
        val target = open(id)
        // Before any sound: a speaker left high for something else shouldn't blast.
        if (joining) quieten(id, target)
        if (!target.plays(type)) {
            val copy = plainCopy(source)
            val copyType = copy?.let { relay.contentType(it) }?.takeIf(target::plays)
            if (copy != null && copyType != null) {
                source = copy
                type = copyType
            } else if (!target.converts || wholeFiles == null) {
                // A player that songs are converted for can still be sent this one, unpacked.
                return refused("the player can't be expected to play $type, and there is no other copy")
            }
        }
        val receiver = found.firstOrNull { it.id == id }
        Logger.withTag("SpottyFly").i { "Casting to ${receiver?.name} (${receiver?.kind}) as $type" }
        poll?.cancel()
        title = song.title
        state = SpottyFlyReceiverState.Loading
        where = SpottyFlyReceiverPosition(song.startMs, 0)
        publish()
        var accepted = emptyList<String>()
        var ladder = listOf(SpottyFlyCastFormat.Original)
        if (target.converts && wholeFiles != null && !song.live) {
            accepted = runCatching { target.formats() }.getOrDefault(emptyList())
            ladder = castLadder(type, accepted, target.takesFragmented)
            // Start with what worked on this player before.
            choices.get(id)?.takeIf { it in ladder }?.let { ladder = listOf(it) + (ladder - it) }
        }
        val next = Sending(id, song, source, type, song.source, accepted, ladder)
        sending = next
        try {
            send(target, next)
        } catch (e: Exception) {
            if (e !is CancellationException) {
                state = SpottyFlyReceiverState.Failed
                publish()
            }
            throw e
        }
        volume = runCatching { target.volume() }.getOrNull()
        volumeTop = runCatching { target.volumeTop() }.getOrDefault(100)
        watch(target)
        return true
    }

    /** An address or readable file for [location]; the phone's own music may need copying out first. */
    private suspend fun sendable(location: String): String? =
        if (location.startsWith("http")) location else platform.localFile(location)

    /**
     * Shows [next] as on its way. The song before is stopped, so it isn't taken for it, unless the
     * renderer can hand over from one to the other: then it is returned, to go back to on failure.
     */
    private suspend fun makeWay(next: SpottyFlySong): Held? {
        val target = renderer ?: return null
        val before = sending
        val held = if (target.handsOver && before != null && state in AUDIBLE) {
            Held(before, title, state, where, target)
        } else {
            null
        }
        poll?.cancel()
        sending = null
        title = next.title
        state = SpottyFlyReceiverState.Loading
        where = SpottyFlyReceiverPosition(next.startMs, 0)
        publish()
        if (held == null) hush(target)
        return held
    }

    private fun carryOn(held: Held) {
        if (renderer !== held.target) return
        poll?.cancel()
        sending = held.sending
        title = held.title
        state = held.state
        where = held.where
        carriedOn = true
        publish()
        watch(held.target, resumed = true)
    }

    /** Stops the song carried on with, when the screen can no longer be put back to it. */
    suspend fun abandon() = lock.withLock {
        val target = renderer ?: return@withLock
        poll?.cancel()
        sending = null
        carriedOn = false
        state = SpottyFlyReceiverState.Failed
        publish()
        hush(target)
    }

    private suspend fun hush(target: SpottyFlyRenderer) {
        try {
            target.stop()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.withTag("SpottyFly").w(e) { "Couldn't stop the song" }
        }
    }

    /** Turns it down to the level last used from here; never up. */
    private suspend fun quieten(id: String, target: SpottyFlyRenderer) {
        try {
            val now = target.volume() ?: return
            val most = choices.level(id) ?: FIRST_VOLUME
            if (now > most) target.setVolume(most)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.withTag("SpottyFly").w(e) { "Couldn't set the starting volume" }
        }
    }

    /** Drops what was prepared from [song], which is now to be had from somewhere else. */
    suspend fun forget(song: SpottyFlySong) {
        wholeFiles?.forget(song.source ?: return)
    }

    /** Gets the song after this one ready, so that it starts promptly. */
    suspend fun prepare(id: String, song: SpottyFlySong) {
        val files = wholeFiles ?: return
        if (song.live) return
        val target = renderer?.takeIf { activeId == id && it.converts } ?: return
        val key = song.source ?: return
        var source: String = sendable(key) ?: return
        var type = relay.contentType(source) ?: return
        if (!target.plays(type)) {
            val copy = plainCopy(source)
            val copyType = copy?.let { relay.contentType(it) }?.takeIf(target::plays)
            if (copy != null && copyType != null) {
                source = copy
                type = copyType
            }
        }
        val accepted = runCatching { target.formats() }.getOrDefault(emptyList())
        val ladder = castLadder(type, accepted, target.takesFragmented)
        val format = choices.get(id)?.takeIf { it in ladder } ?: ladder.first()
        if (format != SpottyFlyCastFormat.Original) files.fileFor(source, format, key)
    }

    /** Sends the song in the next form the player will take; throws if it takes none. */
    private suspend fun send(target: SpottyFlyRenderer, what: Sending) {
        var refusal: Exception? = null
        while (++what.rung < what.ladder.size) {
            val format = what.ladder[what.rung]
            var source = what.source
            var type = what.type
            if (format != SpottyFlyCastFormat.Original && target.converts && wholeFiles != null) {
                val file = wholeFiles.fileFor(what.source, format, what.key)
                if (file != null) {
                    source = file
                    type = format.types.first()
                } else if (!(format == SpottyFlyCastFormat.M4a && what.type == "audio/mp4")) {
                    continue
                }
            }
            type = spelled(type, what.accepted)
            try {
                if (what.ladder.size > 1) Logger.withTag("SpottyFly").i { "Trying $format as $type" }
                val address = relay.address(target.localAddress, source, type)
                target.load(address, type, what.song.title, what.song.artists.joinToString(), what.song.artwork)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.withTag("SpottyFly").w(e) { "The player wouldn't take $format" }
                refusal = e
            }
        }
        throw refusal ?: IllegalStateException("The song couldn't be prepared for this player")
    }

    /** The player accepted the song and then didn't play it: send it another way. */
    private suspend fun anotherWay(target: SpottyFlyRenderer) = lock.withLock {
        val what = sending ?: return@withLock
        if (renderer !== target) return@withLock
        state = SpottyFlyReceiverState.Loading
        publish()
        try {
            send(target, what)
            watch(target)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.withTag("SpottyFly").w(e) { "The player wouldn't play the song in any form" }
            state = SpottyFlyReceiverState.Failed
            publish()
            failed_.emit(Unit)
        }
    }

    private fun refused(why: String): Boolean {
        if (renderer != null && sending == null) {
            state = SpottyFlyReceiverState.Failed
            publish()
        }
        Logger.withTag("SpottyFly").w { "Not casting this song: $why" }
        return false
    }

    suspend fun playPause() {
        val target = renderer ?: return
        // Stopped for a song that then couldn't be sent: the receiver only has the one before.
        if (sending == null) return
        if (state == SpottyFlyReceiverState.Playing || state == SpottyFlyReceiverState.Loading) {
            try {
                target.pause()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Many players can't pause what they haven't started; that isn't a failed cast.
                if (state != SpottyFlyReceiverState.Loading) throw e
                return
            }
            state = SpottyFlyReceiverState.Paused
        } else {
            // It dropped out: asking the same connection to play again gets nowhere.
            if (state == SpottyFlyReceiverState.Failed) return reconnect()
            // Paused, or stopped by its own remote control, or at the end of the last song.
            try {
                target.play()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.withTag("SpottyFly").w(e) { "The receiver wouldn't carry on; connecting again" }
                return reconnect()
            }
            state = SpottyFlyReceiverState.Playing
            if (poll?.isActive != true) watch(target)
        }
        publish()
    }

    /**
     * Does what disconnecting and choosing the speaker again does: a new connection, and the song
     * sent to it from where it had got to.
     */
    private suspend fun reconnect() = lock.withLock {
        val what = sending ?: return@withLock
        val old = renderer ?: return@withLock
        // Pressed again while the first press was still connecting.
        if (state == SpottyFlyReceiverState.Loading) return@withLock
        poll?.cancel()
        state = SpottyFlyReceiverState.Loading
        publish()
        runCatching { old.close() }
        renderer = null
        try {
            val target = open(what.id)
            quieten(what.id, target)
            val again = Sending(
                what.id,
                what.song.copy(startMs = if (what.song.live) 0 else where.positionMs),
                what.source, what.type, what.key, what.accepted, what.ladder,
                // Begin with the form it was last sent.
                rung = if (what.rung in what.ladder.indices) what.rung - 1 else -1,
            )
            sending = again
            send(target, again)
            volume = runCatching { target.volume() }.getOrNull()
            watch(target)
        } catch (e: Exception) {
            // Keep one to try again with on the next press.
            if (renderer == null) renderer = old
            if (e !is CancellationException) {
                state = SpottyFlyReceiverState.Failed
                publish()
            }
            throw e
        }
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
        activeId?.let { choices.setLevel(it, level) }
    }

    suspend fun stop() = lock.withLock {
        poll?.cancel()
        val target = renderer
        renderer = null
        sending = null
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
    /** [resumed]: the song was already going, so it is neither started nor moved to its place again. */
    private fun watch(target: SpottyFlyRenderer, resumed: Boolean = false) {
        poll = scope.launch {
            var started = resumed
            var loaded = false
            var waits = 0
            var polls = 0
            val since = TimeSource.Monotonic.markNow()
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
                val what = sending
                if (!started && what != null && target.converts) {
                    val gaveUp = loaded &&
                        (now == SpottyFlyReceiverState.Idle || now == SpottyFlyReceiverState.Failed)
                    val stuck = now != SpottyFlyReceiverState.Playing && now != SpottyFlyReceiverState.Paused &&
                        since.elapsedNow() > startLimitMillis.milliseconds
                    if (gaveUp || stuck) {
                        Logger.withTag("SpottyFly").w { "The player didn't start the song" }
                        // Not from this job: sending again starts a new one.
                        scope.launch { anotherWay(target) }
                        break
                    }
                }
                if (now == SpottyFlyReceiverState.Loading) loaded = true
                if (now == SpottyFlyReceiverState.Playing && !started) {
                    started = true
                    val from = what?.song?.startMs ?: 0
                    if (from > 0) runCatching { target.seek(from) }.onFailure {
                        if (it is CancellationException) throw it
                        Logger.withTag("SpottyFly").w(it) { "The player wouldn't go to where this was left" }
                    }
                    if (what != null && what.ladder.size > 1) choices.set(what.id, what.ladder[what.rung])
                }
                // Stopping to fill up again and again means the network can't keep up: send smaller next time.
                if (started && now == SpottyFlyReceiverState.Loading && state == SpottyFlyReceiverState.Playing &&
                    ++waits == REBUFFERS && what != null && SpottyFlyCastFormat.SmallAac in what.ladder
                ) {
                    Logger.withTag("SpottyFly").w { "The player keeps waiting for the song; the next will be smaller" }
                    choices.set(what.id, SpottyFlyCastFormat.SmallAac)
                }
                // Some receivers only ever say they've stopped; that means "finished" once it had started.
                val ended = now == SpottyFlyReceiverState.Finished || (started && now == SpottyFlyReceiverState.Idle)
                state = when {
                    ended -> SpottyFlyReceiverState.Finished
                    // Still getting going, as far as the phone's player is concerned.
                    !started && target.converts && now == SpottyFlyReceiverState.Idle -> SpottyFlyReceiverState.Loading
                    else -> now
                }
                // A receiver that has stopped often answers 0; keep the last real answer.
                if (now == SpottyFlyReceiverState.Playing || now == SpottyFlyReceiverState.Paused) {
                    runCatching { target.position() }.getOrNull()?.let { where = it }
                }
                // The speaker's own knob may have been turned.
                if (++polls % 5 == 0 && volume != null) {
                    runCatching { target.volume() }.getOrNull()?.let { volume = it }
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

private const val REBUFFERS = 3
private val AUDIBLE = setOf(
    SpottyFlyReceiverState.Playing,
    SpottyFlyReceiverState.Paused,
    SpottyFlyReceiverState.Loading,
)
