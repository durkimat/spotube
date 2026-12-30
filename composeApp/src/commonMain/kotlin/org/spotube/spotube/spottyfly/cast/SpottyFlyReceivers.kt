/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly.cast

import io.ktor.client.HttpClient

/** A speaker or TV on the network that the phone can play to by itself. */
data class SpottyFlyReceiver(val id: String, val name: String, val kind: String)

enum class SpottyFlyReceiverState { Loading, Playing, Paused, Finished, Idle, Failed }

/** How far into the song a receiver is. A length of 0 means it hasn't said. */
data class SpottyFlyReceiverPosition(val positionMs: Long, val durationMs: Long)

/** What a receiver is doing, for the phone's own player to show. */
data class SpottyFlyRemotePlayback(
    val positionMs: Long,
    val durationMs: Long,
    val playing: Boolean,
    val loading: Boolean,
)

/** A connection to one receiver. Every call may throw if the receiver stops answering. */
interface SpottyFlyRenderer {
    /** This phone's address as the receiver sees it, for handing it songs. */
    val localAddress: String
    /** Whether it can be expected to play this kind of audio. */
    fun plays(contentType: String): Boolean = true
    /** Whether songs may be converted on the phone to suit it, moving on to another form if it won't play one. */
    val converts: Boolean get() = false
    /** Whether it plays the fragmented MP4 that streaming services send. */
    val takesFragmented: Boolean get() = false
    /** The content types it says it plays; empty if it doesn't say. */
    suspend fun formats(): List<String> = emptyList()
    /**
     * Whether [load] lets the song before play on until the new one is ready to be heard, leaving it
     * as it was if it can't be.
     */
    val handsOver: Boolean get() = false
    suspend fun load(url: String, contentType: String, title: String, artist: String, artwork: String?)
    suspend fun play()
    suspend fun pause()
    suspend fun stop()
    suspend fun state(): SpottyFlyReceiverState
    /** Null if the receiver doesn't say where it is. */
    suspend fun position(): SpottyFlyReceiverPosition? = null
    suspend fun seek(positionMs: Long) = Unit
    /** 0 to 100, or null if the receiver won't say. */
    suspend fun volume(): Int?
    /** Where its own volume scale ends. */
    suspend fun volumeTop(): Int = 100
    suspend fun setVolume(volume: Int)
    suspend fun close()
}

/** One way of finding and talking to receivers: DLNA, Google Cast. */
interface SpottyFlyReceiverFinder {
    /** Starts every id this finder gives out, so a receiver can be traced back to it. */
    val prefix: String
    suspend fun find(): List<SpottyFlyReceiver>
    suspend fun open(id: String): SpottyFlyRenderer
}

/** What the platform supplies for casting. */
interface SpottyFlyCastPlatform {
    val finders: List<SpottyFlyReceiverFinder>
    /** Keeps the phone awake and on the network while it is feeding a receiver. */
    fun keepAwake(on: Boolean)
    /** Makes ordinary M4A files from fragmented ones, or null if this platform can't. */
    fun wholeFiles(client: HttpClient): SpottyFlyWholeFiles? = null
    /** A plain file path holding the music on the phone at [location], or null if it can't be read. */
    suspend fun localFile(location: String): String? = location.takeIf { it.startsWith("/") }
}
