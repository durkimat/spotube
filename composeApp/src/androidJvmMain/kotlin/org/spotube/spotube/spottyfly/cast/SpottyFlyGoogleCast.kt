/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly.cast

import kotlin.coroutines.cancellation.CancellationException
import co.touchlab.kermit.Logger
import io.github.biolend83.castwire.CastDevice
import io.github.biolend83.castwire.CastMedia
import io.github.biolend83.castwire.CastSession
import io.github.biolend83.castwire.CastSource
import io.github.biolend83.castwire.Castwire
import io.github.biolend83.castwire.MediaMetadata
import io.github.biolend83.castwire.PlayerState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Google Cast through Castwire, which needs none of Google's own software. */
class SpottyFlyGoogleCastFinder(private val castwire: Castwire = Castwire()) : SpottyFlyReceiverFinder {
    override val prefix = "cast:"
    private var devices: Map<String, CastDevice> = emptyMap()

    override suspend fun find(): List<SpottyFlyReceiver> {
        devices = castwire.discover(3_000).associateBy { prefix + it.id }
        return devices.map { (id, device) ->
            SpottyFlyReceiver(id, device.name, if (device.isGroup) "Google Cast group" else "Google Cast")
        }
    }

    override suspend fun open(id: String): SpottyFlyRenderer {
        val device = devices[id] ?: error("That player is no longer there")
        val local = withContext(Dispatchers.IO) { addressToward(device.host) }
        // A TV waking up can be too slow to start its player the first time.
        val session = try {
            castwire.connect(device)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.withTag("SpottyFly").w(e) { "Couldn't connect to ${device.name}; trying once more" }
            castwire.connect(device)
        }
        return CastRenderer(session, local)
    }
}

private class CastRenderer(private val session: CastSession, override val localAddress: String) : SpottyFlyRenderer {
    override val converts = true
    override val takesFragmented = true

    // A Cast device can't be asked; this is what Google's standard player is documented to play.
    override suspend fun formats() = listOf(
        "audio/mp4", "audio/mpeg", "audio/aac", "audio/flac", "audio/wav", "audio/webm", "audio/ogg",
    )

    override suspend fun load(url: String, contentType: String, title: String, artist: String, artwork: String?) {
        // Our own relay serves the song, so Castwire's isn't used.
        session.load(
            CastMedia(
                CastSource.Url(url, contentType),
                MediaMetadata(title = title, subtitle = artist, imageUrl = artwork, kind = MediaMetadata.Kind.MUSIC),
            )
        )
    }

    override suspend fun play() { withContext(Dispatchers.IO) { check(session.play()) { "Not connected" } } }
    override suspend fun pause() { withContext(Dispatchers.IO) { check(session.pause()) { "Not connected" } } }
    override suspend fun stop() = withContext(Dispatchers.IO) { session.stop() }

    override suspend fun state(): SpottyFlyReceiverState {
        check(session.connected.value) { "The connection dropped" }
        val status = session.status.value
        return when {
            status.isFinished -> SpottyFlyReceiverState.Finished
            status.playerState == PlayerState.PLAYING -> SpottyFlyReceiverState.Playing
            status.playerState == PlayerState.PAUSED -> SpottyFlyReceiverState.Paused
            status.playerState == PlayerState.IDLE -> SpottyFlyReceiverState.Failed
            else -> SpottyFlyReceiverState.Loading
        }
    }

    override suspend fun position() =
        SpottyFlyReceiverPosition(session.positionMs(), session.status.value.durationMs)

    override suspend fun seek(positionMs: Long) =
        withContext(Dispatchers.IO) { check(session.seek(positionMs)) { "Not connected" } }

    override suspend fun volume(): Int = (session.volume.value.level * 100).toInt()
    override suspend fun setVolume(volume: Int) = withContext(Dispatchers.IO) { session.setVolume(volume / 100f) }
    override suspend fun close() = withContext(Dispatchers.IO) { session.close() }
}
