/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import android.content.Context
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import kotlin.math.abs
import org.spotube.spotube.spottyfly.cast.volumeLadder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/**
 * While a speaker is in use, hands the phone's volume buttons to it, on the lock screen too. Android
 * sends them to whichever media session says it is playing somewhere else, so this is one.
 */
class SpottyFlyVolumeKeys(private val context: Context, private val speakers: SpottyFlySpeakers) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var session: MediaSession? = null
    private var provider: VolumeProvider? = null
    /** The levels the buttons and the system's slider move between. */
    private var ladder = volumeLadder()
    private val route = if (Build.VERSION.SDK_INT >= 30) SpottyFlyRoute(context) else null

    /** The newest level asked for; only that one is worth sending. */
    private val wanted = MutableStateFlow<Int?>(null)

    private val notification = SpottyFlyCastNotification(context, speakers, ::newProvider)

    fun start() {
        notification.start()
        scope.launch {
            speakers.state.collect { state ->
                val speaker = state.activeSpeaker
                val volume = speaker?.volume
                if (state.active == null) release()
                else if (volume != null) show(volume, volumeLadder(speaker.volumeTop))
            }
        }
        scope.launch {
            // One at a time: a held button asks far faster than a speaker answers.
            wanted.filterNotNull().collect { speakers.setVolume(it) }
        }
    }

    private fun show(volume: Int, levels: List<Int>) {
        // A different speaker may have a different scale, and a slider's length is fixed once made.
        if (levels != ladder) {
            release()
            ladder = levels
        }
        val nearest = ladder.indices.minBy { abs(ladder[it] - volume) }
        provider?.let {
            it.currentVolume = nearest
            return
        }
        val remote = provider(nearest)
        provider = remote
        if (Build.VERSION.SDK_INT >= 30) route?.take()
        session = MediaSession(context, "SpottyFly speaker").apply {
            // Headset and lock screen buttons go with the volume, so they act on the speaker too.
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { speakers.launchPlayPause() }
                override fun onPause() { speakers.launchPlayPause() }
                override fun onSkipToNext() { scope.launch { speakers.next() } }
                override fun onSkipToPrevious() { scope.launch { speakers.previous() } }
            })
            setPlaybackState(
                PlaybackState.Builder()
                    .setActions(
                        PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                            PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS
                    )
                    .setState(PlaybackState.STATE_PLAYING, 0, 1f)
                    .build()
            )
            setPlaybackToRemote(remote)
            isActive = true
        }
    }

    /** For the other session, which shows the song: the buttons may be sent to either. */
    private fun newProvider(): VolumeProvider? = provider?.let { provider(it.currentVolume) }

    private fun provider(rung: Int) = object : VolumeProvider(VOLUME_CONTROL_ABSOLUTE, ladder.lastIndex, rung) {
        // A held button calls this over and over, so it climbs or falls rung by rung.
        override fun onAdjustVolume(direction: Int) {
            if (direction != 0) ask(currentVolume + direction.coerceIn(-1, 1))
        }

        override fun onSetVolumeTo(volume: Int) = ask(volume)

        private fun ask(rung: Int) {
            val to = rung.coerceIn(0, ladder.lastIndex)
            currentVolume = to
            wanted.value = ladder[to]
        }
    }

    private fun release() {
        if (Build.VERSION.SDK_INT >= 30) route?.leave()
        session?.release()
        session = null
        provider = null
        wanted.value = null
    }
}
