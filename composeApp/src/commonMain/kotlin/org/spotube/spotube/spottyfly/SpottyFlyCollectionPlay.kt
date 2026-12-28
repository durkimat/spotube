/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import org.spotube.spotube.core.audioplayer.AudioPlayerInterface
import org.spotube.spotube.core.audioplayer.PlayerState
import org.spotube.spotube.core.remote.ConnectionState
import org.spotube.spotube.core.remote.RemoteControlClient

/** Carries on with what is queued, on the speaker while casting. Never pauses. */
internal fun resumeQueued(player: AudioPlayerInterface, speakers: SpottyFlySpeakers?): suspend () -> Unit = {
    val cast = speakers?.remote?.value
    if (cast == null) player.play()
    else if (!cast.playing && !cast.loading) speakers.playPause()
}

/** What the round button at the top of a list does when tapped. */
internal enum class CollectionPlayTap { Pause, Resume, Start }

/**
 * [current] is whether the queue came from this list. With [controlling] another device, a tap that isn't
 * pausing what is heard here goes the usual way, which asks where to play.
 */
internal fun collectionPlayTap(current: Boolean, playing: Boolean, controlling: Boolean) = when {
    playing -> CollectionPlayTap.Pause
    current && !controlling -> CollectionPlayTap.Resume
    else -> CollectionPlayTap.Start
}

internal class CollectionPlayButton(val playing: Boolean, val onClick: () -> Unit)

/** The button's look and action, going by the speaker rather than the phone while casting. */
@Composable
internal fun rememberCollectionPlayButton(current: Boolean, onStart: () -> Unit): CollectionPlayButton {
    val player: AudioPlayerInterface = koinInject()
    val client: RemoteControlClient = koinInject()
    val state by player.playerStateFlow.collectAsState()
    val connection by client.connectionState.collectAsState()
    val cast = rememberSpottyFlyRemote()
    val scope = rememberCoroutineScope()
    val heard = cast?.playback?.let { it.playing || it.loading } ?: (state == PlayerState.PLAYING)
    val playing = current && heard
    return CollectionPlayButton(playing) {
        when (collectionPlayTap(current, playing, connection is ConnectionState.Connected)) {
            CollectionPlayTap.Start -> onStart()
            // Casting, the speaker is the one paused and resumed, as from the now playing bar.
            CollectionPlayTap.Pause -> if (cast != null) cast.playPause() else scope.launch { player.pause() }
            CollectionPlayTap.Resume -> if (cast != null) cast.playPause() else scope.launch { player.play() }
        }
    }
}
