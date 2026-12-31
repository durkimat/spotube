/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.spotube.spottyfly.cast.volumeStepped
import kotlinx.coroutines.withTimeoutOrNull
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.spotube.spotube.spottyfly.cast.SpottyFlyDirectSpeakers
import org.spotube.spotube.spottyfly.cast.SpottyFlyRemotePlayback
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

enum class SpottyFlySpeakerProblem { None, Unreachable, Refused, NothingFound, Failed }

data class SpottyFlySpeakersState(
    val speakers: List<SpottyFlySpeaker> = emptyList(),
    /** The speaker the music is being played on, or null for this phone. */
    val active: String? = null,
    val busy: Boolean = false,
    val problem: SpottyFlySpeakerProblem = SpottyFlySpeakerProblem.None,
    /** Songs left out of the last send because Music Assistant couldn't find them. */
    val missing: Int = 0,
    /** Looking for DLNA and Google Cast players. */
    val scanning: Boolean = false,
    /** The last thing asked of one of those didn't work. */
    val castFailed: Boolean = false,
) {
    val activeSpeaker get() = speakers.firstOrNull { it.id == active }
}

/** The phone's own player, as far as playing elsewhere cares about it. */
interface SpottyFlyPhonePlayer {
    /** The queued songs from the current one on. */
    fun upcoming(): List<SpottyFlySong>

    /** Changes when a different song is chosen, and is true while the phone is making sound. */
    val current: Flow<Pair<Any?, Boolean>>
    suspend fun pause()
    suspend fun play() {}

    /** How far into the current song it is. */
    fun positionMs(): Long = 0
    suspend fun seek(positionMs: Long) {}

    /** Moves the queue on, or back. */
    suspend fun skip(forward: Boolean) {}

    /** True while the end of the current song should start the same one again. */
    fun repeatsCurrent(): Boolean = false

    /** Makes the queued song known as [key] the current one again, without playing it here. */
    suspend fun returnTo(key: Any): Boolean = false
}

/**
 * Plays on a Music Assistant speaker, or on a DLNA or Google Cast player. While one is chosen, choosing a song on the phone sends it
 * there, and the phone's play button pauses and resumes the speaker.
 */
class SpottyFlySpeakers(
    private val assistant: SpottyFlyMusicAssistant,
    private val phone: SpottyFlyPhonePlayer,
    private val scope: CoroutineScope,
    private val settleMillis: Long = 500,
    private val direct: SpottyFlyDirectSpeakers? = null,
    private val assistantReady: () -> Boolean = { true },
) {
    private var assistantSpeakers: List<SpottyFlySpeaker> = emptyList()
    private val state_ = MutableStateFlow(SpottyFlySpeakersState())
    val state: StateFlow<SpottyFlySpeakersState> = state_.asStateFlow()

    /** Set while casting to a DLNA or Google Cast player. Music Assistant speakers don't report it. */
    val remote: StateFlow<SpottyFlyRemotePlayback?> = direct?.playback ?: MutableStateFlow(null)

    private val nowPlaying_ = MutableStateFlow<SpottyFlySong?>(null)

    /** The song last sent to the speaker in use. */
    val nowPlaying: StateFlow<SpottyFlySong?> = nowPlaying_.asStateFlow()

    fun launchPlayPause() { scope.launch { playPause() } }
    fun launchSeek(positionMs: Long) {
        scope.launch { onActive { if (isDirect(it)) direct!!.seek(positionMs) } }
    }

    private val sending = Mutex()
    private var rest: Job? = null
    private var follow: Job? = null
    private var poll: Job? = null

    /** The song on the speaker, as [SpottyFlyPhonePlayer.current] tells them apart. */
    private var heard: Any? = null
    /** Set when the queue was put back to [heard]: that change isn't a song to send. */
    private var returned: Any? = null

    private val kept_ = MutableSharedFlow<String>(extraBufferCapacity = 1)

    /** The title of a song that couldn't be played, where the one before has carried on. */
    val kept: SharedFlow<String> = kept_.asSharedFlow()

    suspend fun refresh() {
        publish()
        if (!assistantReady()) return
        attempt {
            assistantSpeakers = assistant.speakers()
            state_.update { it.copy(problem = SpottyFlySpeakerProblem.None) }
            publish()
        }
    }

    /** Looks for DLNA and Google Cast players. */
    suspend fun scan() {
        val direct = direct ?: return
        state_.update { it.copy(scanning = true, castFailed = false) }
        try {
            direct.scan()
        } finally {
            state_.update { it.copy(scanning = false) }
            publish()
        }
    }

    private fun publish() = state_.update { it.copy(speakers = direct?.speakers().orEmpty() + assistantSpeakers) }

    private fun isDirect(speaker: String) = direct?.owns(speaker) == true

    private suspend fun stopSpeaker(speaker: String) {
        if (isDirect(speaker)) casting { direct!!.stop() } else attempt { assistant.stop(speaker) }
    }

    private suspend fun casting(action: suspend () -> Unit): Boolean = try {
        action()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Logger.withTag("SpottyFly").w(e) { "Casting failed" }
        state_.update { it.copy(castFailed = true) }
        false
    }

    /** The player wouldn't play the song at all, so stop saying the music is there. */
    private suspend fun giveUp(speaker: String) {
        if (state_.value.active != speaker) return
        stopFollowing()
        casting { direct!!.stop() }
        state_.update { it.copy(active = null, castFailed = true) }
        publish()
    }

    /** Moves the music to [speaker]. */
    suspend fun playOn(speaker: String) {
        stopFollowing()
        val previous = state_.value.active
        // Carry on from where the song has got to, whether that is on the phone or another speaker.
        val from = if (previous == null) phone.positionMs() else placeOn(previous)?.positionMs ?: 0
        if (previous != null && previous != speaker) stopSpeaker(previous)
        state_.update {
            it.copy(active = speaker, problem = SpottyFlySpeakerProblem.None, missing = 0, castFailed = false)
        }
        send(speaker, from.takeIf { it > 0 })
        // Nothing got there, so don't keep taking the phone's songs away.
        if (state_.value.castFailed ||
            state_.value.problem !in listOf(SpottyFlySpeakerProblem.None, SpottyFlySpeakerProblem.NothingFound)
        ) {
            if (isDirect(speaker)) casting { direct!!.stop() }
            state_.update { it.copy(active = null) }
            return
        }
        startFollowing(speaker)
        poll = scope.launch {
            while (isActive) {
                delay(3_000)
                refresh()
            }
        }
    }

    private fun startFollowing(speaker: String) {
        follow = scope.launch {
            if (isDirect(speaker)) {
                // The phone's player doesn't see the song end, so repeating one is done here.
                launch { direct!!.finished.collect { if (phone.repeatsCurrent()) send(speaker, from = 0) else phone.skip(true) } }
                launch { direct!!.failed.collect { scope.launch { giveUp(speaker) } } }
            }
            followPhone(speaker)
        }
    }

    /**
     * Runs [change], which alters where the current song is fetched from. While playing elsewhere,
     * what the phone's player does meanwhile isn't passed on, and a DLNA or Google Cast player
     * carries on with what it has until it is sent the new copy, to go on from the same place.
     */
    suspend fun changeSource(change: suspend () -> Unit) {
        val speaker = state_.value.active ?: return change()
        follow?.cancel()
        try {
            change()
            if (isDirect(speaker) && state_.value.active == speaker) sending.withLock {
                val song = phone.upcoming().firstOrNull() ?: return@withLock
                casting {
                    direct!!.forget(song)
                    val place = direct.playback.value?.positionMs ?: 0
                    if (!direct.play(speaker, song.copy(startMs = place), keepPlaying = true)) {
                        state_.update { it.copy(castFailed = true) }
                    }
                }
                publish()
            }
        } finally {
            if (state_.value.active == speaker) startFollowing(speaker)
        }
    }

    fun launchPlayOn(speaker: String) = scope.launch { playOn(speaker) }

    /** Stops the speaker and carries on here from the same place, playing if the speaker was. */
    suspend fun backToPhone() {
        val speaker = state_.value.active ?: return
        stopFollowing()
        val place = placeOn(speaker)
        state_.update { it.copy(active = null) }
        stopSpeaker(speaker)
        publish()
        if (place == null) return
        if (place.positionMs > 0 && phone.upcoming().firstOrNull()?.live != true) phone.seek(place.positionMs)
        if (place.playing) phone.play()
    }

    private data class Place(val positionMs: Long, val playing: Boolean)

    /** How far [speaker] has got with the phone's current song; null if that can't be told. */
    private suspend fun placeOn(speaker: String): Place? {
        if (isDirect(speaker)) {
            val now = direct?.playback?.value ?: return null
            return Place(now.positionMs, now.playing || now.loading)
        }
        return try {
            val song = phone.upcoming().firstOrNull() ?: return null
            // Music Assistant works through its own list, so it may be on a later song than the phone is.
            assistant.place(speaker)?.takeIf { it.isAt(song) }?.let { Place(it.positionMs, it.playing) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.withTag("SpottyFly").w(e) { "Music Assistant didn't say where it had got to" }
            null
        }
    }

    suspend fun playPause() = onActive {
        // A press is another go, whatever went wrong before it.
        state_.update { state -> state.copy(castFailed = false) }
        if (isDirect(it)) direct!!.playPause() else assistant.playPause(it)
    }
    suspend fun next() = onActive { if (isDirect(it)) phone.skip(true) else assistant.next(it) }
    suspend fun previous() = onActive { if (isDirect(it)) phone.skip(false) else assistant.previous(it) }

    /** Sets the speaker in use to [level], 0 to 100. */
    suspend fun setVolume(level: Int) = onActive { id ->
        if (isDirect(id)) direct!!.setVolume(level) else assistant.setVolume(id, level.coerceIn(0, 100))
    }

    suspend fun changeVolume(direction: Int) = onActive { id ->
        val speaker = state_.value.activeSpeaker ?: return@onActive
        val to = volumeStepped(speaker.volume ?: return@onActive, direction, speaker.volumeTop)
        if (isDirect(id)) direct!!.setVolume(to) else assistant.setVolume(id, to)
    }

    private suspend fun onActive(action: suspend (String) -> Unit) {
        val speaker = state_.value.active ?: return
        if (isDirect(speaker)) casting { action(speaker) } else attempt { action(speaker) }
        refresh()
    }

    private fun stopFollowing() {
        follow?.cancel()
        poll?.cancel()
        rest?.cancel()
    }

    private suspend fun followPhone(speaker: String) {
        phone.pause()
        var chosen: Any? = NOT_SEEN
        // The song has just been sent, and the phone may go on saying it is playing for a moment after
        // being told to pause; neither is somebody pressing play.
        var sent: TimeMark? = TimeSource.Monotonic.markNow()
        phone.current.distinctUntilChanged().collect { (song, playing) ->
            val changed = chosen !== NOT_SEEN && song != chosen
            chosen = song
            if (!changed && !playing) return@collect
            // A new list arrives as several changes; wait for them to settle.
            delay(settleMillis)
            val (latest, _) = phone.current.first()
            if (latest != song) return@collect
            phone.pause()
            when {
                changed -> {
                    if (song == returned) return@collect
                    if (send(speaker)) chosen = heard
                    sent = TimeSource.Monotonic.markNow()
                }
                // A slow song may start on the phone well after it was sent; that isn't a button press.
                sent?.let { it.elapsedNow() < LATE_START } == true -> Unit
                else -> {
                    Logger.withTag("SpottyFly").i { "Play was pressed on the phone; passing it to the speaker" }
                    playPause()
                }
            }
        }
    }

    /**
     * Sends what is queued, the first song starting [from] milliseconds in, or where it was left when
     * [from] is null. True if it couldn't be
     * played and the queue has been put back to the song still playing.
     */
    private suspend fun send(speaker: String, from: Long? = null): Boolean = sending.withLock {
        var back = false
        rest?.cancel()
        var songs = phone.upcoming().take(MAX_SONGS)
        // A live station has no place to start from, and a song the phone hasn't loaded keeps its own.
        val first = songs.firstOrNull()
        if (from != null && first != null && !first.live) songs = listOf(first.copy(startMs = from)) + songs.drop(1)
        if (songs.isEmpty()) return@withLock false
        val key = phone.current.first().first
        state_.update { it.copy(busy = true, missing = 0, castFailed = false) }
        if (isDirect(speaker)) {
            try {
                // One song at a time: the phone's queue says what comes next.
                var played = false
                val sent = casting {
                    played = direct!!.play(speaker, songs.first())
                    if (!played) state_.update { it.copy(castFailed = true) }
                }
                if (played) {
                    heard = key
                    returned = null
                    nowPlaying_.value = songs.first()
                } else if (direct!!.carriedOn) {
                    // The screen mustn't name a song while the one before it is what is heard.
                    val before = heard
                    if (before != null && before != key && phone.returnTo(before)) {
                        returned = before
                        back = true
                        kept_.tryEmit(songs.first().title)
                    } else if (before != key) {
                        direct.abandon()
                    }
                }
                val next = songs.getOrNull(1)
                if (sent && next != null) scope.launch {
                    // Once this one is going, so that it doesn't have to wait its turn.
                    withTimeoutOrNull(PREPARE_WAIT) { direct!!.playback.first { it?.playing == true } } ?: return@launch
                    try {
                        direct!!.prepare(speaker, next)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Logger.withTag("SpottyFly").w(e) { "Couldn't get the next song ready" }
                    }
                }
            } finally {
                state_.update { it.copy(busy = false) }
                publish()
            }
            return@withLock back
        }
        try {
            attempt {
                var index = 0
                var started = false
                // Start the first song that can be had before looking for the others.
                while (!started && index < songs.size && index < SEARCH_FOR_FIRST) {
                    started = playOne(speaker, songs[index], replace = true)
                    if (!started) state_.update { it.copy(missing = it.missing + 1) }
                    else if (songs[index].startMs > 0) seekTo(speaker, songs[index].startMs)
                    index++
                }
                if (!started) {
                    state_.update { it.copy(problem = SpottyFlySpeakerProblem.NothingFound) }
                    return@attempt
                }
                val remaining = songs.drop(index)
                rest = scope.launch {
                    for (song in remaining) {
                        attempt {
                            if (!playOne(speaker, song, replace = false)) {
                                state_.update { it.copy(missing = it.missing + 1) }
                            }
                        }
                    }
                }
            }
        } finally {
            state_.update { it.copy(busy = false) }
        }
        refresh()
        false
    }

    private suspend fun seekTo(speaker: String, positionMs: Long) = try {
        assistant.seek(speaker, positionMs)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // The song is playing, only from its start.
        Logger.withTag("SpottyFly").w(e) { "Music Assistant wouldn't go to where this was left" }
    }

    private suspend fun playOne(speaker: String, song: SpottyFlySong, replace: Boolean): Boolean {
        val direct = spottyFlyDirectUri(song.link)
        if (direct != null) {
            try {
                assistant.play(speaker, listOf(direct), replace)
                return true
            } catch (e: SpottyFlyMusicAssistantError) {
                // Music Assistant may have no Spotify account set up; look the song up instead.
                if (e.status == 401 || e.status == 403) throw e
            }
        }
        val found = assistant.find(song) ?: return false
        assistant.play(speaker, listOf(found), replace)
        return true
    }

    private suspend fun attempt(action: suspend () -> Unit) {
        try {
            action()
        } catch (e: CancellationException) {
            throw e
        } catch (e: SpottyFlyMusicAssistantError) {
            Logger.withTag("SpottyFly").w { "Music Assistant said ${e.status}: ${e.message}" }
            val problem = if (e.status == 401 || e.status == 403) SpottyFlySpeakerProblem.Refused
            else SpottyFlySpeakerProblem.Failed
            state_.update { it.copy(problem = problem) }
        } catch (e: Exception) {
            Logger.withTag("SpottyFly").w(e) { "Couldn't reach Music Assistant" }
            state_.update { it.copy(problem = SpottyFlySpeakerProblem.Unreachable) }
        }
    }

    private companion object {
        const val MAX_SONGS = 30
        const val PREPARE_WAIT = 30_000L
        const val SEARCH_FOR_FIRST = 5
        val NOT_SEEN = Any()
        val LATE_START = 5.seconds
    }
}
