/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import org.koin.mp.KoinPlatformTools
import org.spotube.spotube.spottyfly.cast.SpottyFlyRemotePlayback

/** The receiver the phone's player is standing in for, and how to control it. */
internal class SpottyFlyRemote(val playback: SpottyFlyRemotePlayback, private val speakers: SpottyFlySpeakers) {
    fun playPause() = speakers.launchPlayPause()
    fun seek(positionMs: Long) = speakers.launchSeek(positionMs)
}

/** Null unless casting. */
@Composable
internal fun rememberSpottyFlyRemote(): SpottyFlyRemote? {
    val speakers = remember { KoinPlatformTools.defaultContext().getOrNull()?.getOrNull<SpottyFlySpeakers>() }
        ?: return null
    val playback by speakers.remote.collectAsState()
    return playback?.let { SpottyFlyRemote(it, speakers) }
}
