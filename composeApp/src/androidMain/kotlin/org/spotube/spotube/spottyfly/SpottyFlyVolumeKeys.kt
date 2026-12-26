/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import android.content.Context
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/** How far one press of a volume button moves the speaker, out of 100. */
private const val STEP = 4

/**
 * While a speaker is in use, hands the phone's volume buttons to it, on the lock screen too. Android
 * sends them to whichever media session says it is playing somewhere else, so this is one.
 */
class SpottyFlyVolumeKeys(private val context: Context, private val speakers: SpottyFlySpeakers) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var session: MediaSession? = null
    private var provider: VolumeProvider? = null
    private val route = if (Build.VERSION.SDK_INT >= 30) SpottyFlyRoute(context) else null

    /** The newest level asked for; only that one is worth sending. */
    private val wanted = MutableStateFlow<Int?>(null)

    fun start() {
        scope.launch {
            speakers.state.collect { state ->
                val volume = state.activeSpeaker?.volume
                if (state.active == null) release()
                else if (volume != null) show(volume)
            }
        }
        scope.launch {
            // One at a time: a held button asks far faster than a speaker answers.
            wanted.filterNotNull().collect { speakers.setVolume(it) }
        }
    }

    private fun show(volume: Int) {
        provider?.let {
            it.currentVolume = volume
            return
        }
        val remote = object : VolumeProvider(VOLUME_CONTROL_ABSOLUTE, 100, volume) {
            override fun onAdjustVolume(direction: Int) {
                if (direction != 0) ask(currentVolume + STEP * direction.coerceIn(-1, 1))
            }

            override fun onSetVolumeTo(volume: Int) = ask(volume)

            private fun ask(level: Int) {
                val to = level.coerceIn(0, 100)
                currentVolume = to
                wanted.value = to
            }
        }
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

    private fun release() {
        if (Build.VERSION.SDK_INT >= 30) route?.leave()
        session?.release()
        session = null
        provider = null
        wanted.value = null
    }
}
