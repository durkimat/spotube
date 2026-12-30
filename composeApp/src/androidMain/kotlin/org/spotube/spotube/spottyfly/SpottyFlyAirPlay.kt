/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import java.net.URL
import java.net.HttpURLConnection
import java.io.File
import android.content.SharedPreferences
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import co.touchlab.kermit.Logger
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.spotube.spotube.spottyfly.cast.SpottyFlyReceiver
import org.spotube.spotube.spottyfly.cast.SpottyFlyReceiverFinder
import org.spotube.spotube.spottyfly.cast.SpottyFlyReceiverPosition
import org.spotube.spotube.spottyfly.cast.SpottyFlyReceiverState
import org.spotube.spotube.spottyfly.cast.SpottyFlyRenderer

/** The native sender; see androidMain/cpp. */
internal object SpottyFlyAirPlayNative {
    val available: Boolean by lazy {
        runCatching { System.loadLibrary("spottyfly_airplay") }
            .onFailure { Logger.withTag("AirPlay").w(it) { "AirPlay isn't available on this phone" } }
            .isSuccess
    }

    external fun browse(millis: Int): Array<ByteArray>
    external fun open(host: ByteArray, port: Int, name: ByteArray, auth: Int, airplay2: Boolean, deviceId: ByteArray): Long
    external fun state(handle: Long): Int
    external fun write(handle: Long, samples: ShortArray, count: Int): Boolean
    external fun buffered(handle: Long): Int
    external fun format(handle: Long, rate: Int)
    external fun nowPlaying(handle: Long, title: ByteArray, artist: ByteArray)
    external fun volume(handle: Long, percent: Int)
    external fun log(handle: Long): Array<ByteArray>
    external fun close(handle: Long)
}

private const val CONNECTING = 0
private const val ENDED = 2

/** The sender's numbers for how a receiver wants to be signed in to. */
private const val NO_SIGN_IN = 0
private const val LEGACY_PIN = 3
private const val SCREEN_PIN = 5

/** A speaker's level the first time it is used: audible without being a shock. */
private const val FIRST_VOLUME = 40

private data class AirPlayDevice(
    val name: String,
    val host: String,
    val port: Int,
    val auth: Int,
    val airplay2: Boolean,
    val deviceId: String,
)

class SpottyFlyAirPlayFinder(private val levels: SharedPreferences) : SpottyFlyReceiverFinder {
    override val prefix = "airplay:"
    private var devices: Map<String, AirPlayDevice> = emptyMap()

    override suspend fun find(): List<SpottyFlyReceiver> = withContext(Dispatchers.IO) {
        if (!SpottyFlyAirPlayNative.available) return@withContext emptyList()
        devices = SpottyFlyAirPlayNative.browse(2_500).mapNotNull { line ->
            val part = line.decodeToString().split('\t')
            if (part.size < 10) return@mapNotNull null
            val auth = part[3].toIntOrNull() ?: return@mapNotNull null
            val port = part[2].toIntOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
            // For the troubleshooting log: how each receiver describes itself.
            Logger.withTag("AirPlay").i {
                "Found ${part[0]} (${part[7]}) at ${part[1]}:$port, sign-in $auth, AirPlay 2 ${part[4]}, " +
                    "password ${part[5]}, flags ${part[8]}, features ${part[9]}"
            }
            // Apple TVs want a PIN typed in, and so may a receiver with a password: neither is built yet.
            if (auth == SCREEN_PIN || auth == LEGACY_PIN || part[5] == "1") return@mapNotNull null
            val id = prefix + part[6].ifBlank { part[1] }
            // Shairport Sync offers AirPlay 2 but only with PTP timing, which the sender doesn't
            // speak: its stream is refused. It still takes the original AirPlay, with no sign-in.
            id to if (part[7] == "ShairportSync") {
                AirPlayDevice(part[0], part[1], port, NO_SIGN_IN, airplay2 = false, part[6])
            } else {
                AirPlayDevice(part[0], part[1], port, auth, part[4] == "1", part[6])
            }
        }.toMap()
        devices.map { (id, device) -> SpottyFlyReceiver(id, device.name, "AirPlay (trial)") }
    }

    override suspend fun open(id: String): SpottyFlyRenderer =
        AirPlayRenderer(devices[id] ?: error("That speaker is no longer there"), id, levels)
}

/** One AirPlay speaker. The phone decodes each song itself and sends the sound on. */
private class AirPlayRenderer(
    private val device: AirPlayDevice,
    private val id: String,
    private val levels: SharedPreferences,
) : SpottyFlyRenderer {
    // AirPlay sets a level but doesn't say what it is, so the one last set from here is remembered.
    private var level = levels.getInt(id, FIRST_VOLUME)

    // The song is decoded on the phone, so its address only has to work here.
    override val localAddress = "127.0.0.1"
    private var session = 0L
    private var song: Decoder? = null

    override val handsOver = true

    override suspend fun load(url: String, contentType: String, title: String, artist: String, artwork: String?) {
        withContext(Dispatchers.IO) {
            if (session != 0L && SpottyFlyAirPlayNative.state(session) == ENDED) {
                // Nothing to hand over from, and its decoder mustn't outlive the connection.
                song?.finish()
                song = null
                drop()
            }
            if (session == 0L) {
                session = SpottyFlyAirPlayNative.open(
                    device.host.encodeToByteArray(), device.port, device.name.encodeToByteArray(),
                    device.auth, device.airplay2, device.deviceId.encodeToByteArray(),
                )
                // Set before the sound starts; left alone, an AirPlay 2 speaker is told to play at full.
                SpottyFlyAirPlayNative.volume(session, level)
                var waited = 0
                while (SpottyFlyAirPlayNative.state(session) == CONNECTING && waited < 15_000) {
                    delay(100)
                    waited += 100
                }
                val ready = SpottyFlyAirPlayNative.state(session) != CONNECTING &&
                    SpottyFlyAirPlayNative.state(session) != ENDED
                note()
                if (!ready) {
                    drop()
                    error("The AirPlay speaker didn't accept the connection")
                }
            }
        }
        val old = song
        // Opened alongside the old song, and held until there is sound ready to take its place.
        val next = Decoder(url, session, held = old != null)
        try {
            next.start()
            if (old != null) {
                var waited = 0
                while (!next.ready && !next.failed && waited < HAND_OVER_WAIT_MS) {
                    delay(50)
                    waited += 50
                }
                check(next.ready) { "The song couldn't be opened" }
                old.finish()
            }
            song = next
            next.release(after = old?.rate)
        } finally {
            if (song !== next) next.finish()
        }
        SpottyFlyAirPlayNative.nowPlaying(session, title.encodeToByteArray(), artist.encodeToByteArray())
    }

    override suspend fun play() {
        check(session != 0L && SpottyFlyAirPlayNative.state(session) != ENDED) { "The speaker hung up" }
        val current = song ?: return
        if (current.done) current.seek(0)
        current.paused = false
    }

    override suspend fun pause() { song?.paused = true }

    override suspend fun stop() {
        song?.finish()
        song = null
    }

    override suspend fun state(): SpottyFlyReceiverState {
        if (session == 0L) return SpottyFlyReceiverState.Failed
        note()
        val current = song
        return when {
            SpottyFlyAirPlayNative.state(session) == ENDED -> SpottyFlyReceiverState.Failed
            current == null -> SpottyFlyReceiverState.Idle
            current.failed -> SpottyFlyReceiverState.Failed
            current.paused -> SpottyFlyReceiverState.Paused
            current.done -> SpottyFlyReceiverState.Finished
            current.started -> SpottyFlyReceiverState.Playing
            else -> SpottyFlyReceiverState.Loading
        }
    }

    override suspend fun position(): SpottyFlyReceiverPosition? =
        song?.let { SpottyFlyReceiverPosition(it.positionMs(), it.durationMs) }

    override suspend fun seek(positionMs: Long) { song?.seek(positionMs) }

    override suspend fun volume(): Int = level

    override suspend fun setVolume(volume: Int) {
        level = volume.coerceIn(0, 100)
        levels.edit().putInt(id, level).apply()
        if (session != 0L) SpottyFlyAirPlayNative.volume(session, level)
    }

    override suspend fun close() {
        stop()
        withContext(Dispatchers.IO) { drop() }
    }

    private fun note() {
        if (session == 0L) return
        SpottyFlyAirPlayNative.log(session).forEach { line ->
            Logger.withTag("AirPlay").i { line.decodeToString() }
        }
    }

    private fun drop() {
        if (session == 0L) return
        note()
        SpottyFlyAirPlayNative.close(session)
        session = 0L
    }
}

/** How long a sent sound takes to be heard: fixed by the protocol. */
private const val HEARD_AFTER_MS = 1_500L

private const val PIECE = 512 * 1024
private const val LARGEST_COPY = 80L * 1024 * 1024
private const val COPY_WAIT_MS = 8_000
private const val HAND_OVER_WAIT_MS = 30_000

/** Turns one song into 16-bit stereo and feeds it to the sender as fast as it is used. */
private class Decoder(
    private val url: String,
    private val session: Long,
    /** Decodes as far as its first sound and waits there, leaving the sender to the song before. */
    @Volatile private var held: Boolean = false,
) {
    /** Held, with sound ready to send. */
    @Volatile var ready = false
        private set
    @Volatile private var formatDue = false
    @Volatile private var rateBefore: Int? = null
    @Volatile var paused = false
    @Volatile var started = false
    @Volatile var done = false
    @Volatile var failed = false
    @Volatile var durationMs = 0L
    @Volatile private var finished = false
    @Volatile private var wanted = -1L
    @Volatile private var from = 0L
    @Volatile private var sent = 0L
    @Volatile var rate = 44_100
        private set
    private var worker: Thread? = null

    /**
     * The whole song, fetched alongside. Jumping about in a file is quick, where jumping about in a
     * stream means reading everything up to that point.
     */
    @Volatile private var copy: File? = null
    @Volatile private var copying = false
    private var copier: Thread? = null

    private fun fetchCopy() {
        if (!url.startsWith("http")) return
        copying = true
        copier = thread(name = "spottyfly-airplay-copy") {
            var file: File? = null
            try {
                file = File.createTempFile("airplay", ".song")
                var at = 0L
                var total = Long.MAX_VALUE
                file.outputStream().use { out ->
                    while (at < total && !finished) {
                        val piece = URL(url).openConnection() as HttpURLConnection
                        piece.setRequestProperty("Range", "bytes=$at-${at + PIECE - 1}")
                        piece.connectTimeout = 10_000
                        piece.readTimeout = 30_000
                        try {
                            // A station has no end, and can't be copied.
                            check(piece.responseCode == HttpURLConnection.HTTP_PARTIAL) { "No pieces: ${piece.responseCode}" }
                            total = piece.getHeaderField("Content-Range").substringAfter('/').toLong()
                            check(total <= LARGEST_COPY) { "Too large to copy" }
                            val got = piece.inputStream.use { it.copyTo(out) }
                            check(got > 0) { "The song stopped arriving" }
                            at += got
                        } finally {
                            piece.disconnect()
                        }
                    }
                }
                if (!finished) copy = file
            } catch (e: Exception) {
                Logger.withTag("AirPlay").w(e) { "Couldn't copy the song; jumping will be slower" }
            } finally {
                if (copy == null) file?.delete()
                copying = false
            }
        }
    }

    fun start() {
        fetchCopy()
        worker = thread(name = "spottyfly-airplay") {
            try {
                decode()
            } catch (e: Exception) {
                Logger.withTag("AirPlay").w(e) { "Couldn't decode the song" }
                failed = true
            }
        }
    }

    /** Lets the sound through; [after] is the sample rate of the song it follows. */
    fun release(after: Int?) {
        rateBefore = after
        held = false
    }

    /** The sender is told the rate only once it has used up sound at any other. */
    private fun setRate() {
        if (!formatDue) return
        val before = rateBefore
        if (before != null && before != rate) {
            while (!finished && SpottyFlyAirPlayNative.buffered(session) > 0) Thread.sleep(20)
        }
        rateBefore = null
        formatDue = false
        SpottyFlyAirPlayNative.format(session, rate)
    }

    fun finish() {
        finished = true
        worker?.join(1_000)
        worker = null
        copier?.join(1_000)
        copy?.delete()
    }

    fun seek(positionMs: Long) {
        from = positionMs.coerceAtLeast(0)
        sent = 0
        done = false
        wanted = from
    }

    fun positionMs(): Long {
        val waiting = SpottyFlyAirPlayNative.buffered(session)
        val heard = (sent - waiting) * 1000 / rate - HEARD_AFTER_MS
        val at = from + heard.coerceAtLeast(0)
        return if (durationMs > 0) at.coerceAtMost(durationMs) else at
    }

    private fun decode() {
        var extractor = MediaExtractor()
        var local = false
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(url, emptyMap<String, String>())
            val track = (0 until extractor.trackCount).first {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            }
            val format = extractor.getTrackFormat(track)
            extractor.selectTrack(track)
            if (format.containsKey(MediaFormat.KEY_DURATION)) durationMs = format.getLong(MediaFormat.KEY_DURATION) / 1000
            val made = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec = made
            made.configure(format, null, null, 0)
            made.start()
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var floats = false
            var fed = false
            var drained = false
            val info = MediaCodec.BufferInfo()
            while (!finished) {
                val target = wanted
                if (target >= 0) {
                    wanted = -1
                    if (!local) {
                        // The copy is usually moments away, and far quicker to jump about in.
                        var waited = 0
                        while (copying && !finished && waited < COPY_WAIT_MS) {
                            Thread.sleep(50)
                            waited += 50
                        }
                        copy?.let { file ->
                            extractor.release()
                            extractor = MediaExtractor()
                            extractor.setDataSource(file.absolutePath)
                            extractor.selectTrack(track)
                            local = true
                        }
                    }
                    extractor.seekTo(target * 1000, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                    made.flush()
                    fed = false
                    drained = false
                    sent = 0
                }
                if (drained) {
                    // The song is all decoded; it is over once the last of it has been heard.
                    if (!done && SpottyFlyAirPlayNative.buffered(session) == 0) {
                        Thread.sleep(HEARD_AFTER_MS)
                        if (wanted < 0 && !finished) done = true
                    } else {
                        Thread.sleep(20)
                    }
                    continue
                }
                if (!fed) {
                    val input = made.dequeueInputBuffer(5_000)
                    if (input >= 0) {
                        val size = extractor.readSampleData(made.getInputBuffer(input)!!, 0)
                        if (size < 0) {
                            made.queueInputBuffer(input, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            fed = true
                        } else {
                            made.queueInputBuffer(input, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val output = made.dequeueOutputBuffer(info, 5_000)
                if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val now = made.outputFormat
                    rate = now.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = now.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    floats = now.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        now.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    formatDue = true
                    if (!held) setRate()
                } else if (output >= 0) {
                    val data = made.getOutputBuffer(output)!!.apply {
                        position(info.offset)
                        limit(info.offset + info.size)
                    }.order(ByteOrder.nativeOrder())
                    val samples = if (floats) {
                        val all = data.asFloatBuffer()
                        ShortArray(all.remaining()) { (all.get().coerceIn(-1f, 1f) * 32767).toInt().toShort() }
                    } else {
                        val all = data.asShortBuffer()
                        ShortArray(all.remaining()).also { all.get(it) }
                    }
                    made.releaseOutputBuffer(output, false)
                    send(stereo(samples, channels))
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) drained = true
                }
            }
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            extractor.release()
        }
    }

    private fun stereo(samples: ShortArray, channels: Int): ShortArray = when (channels) {
        2 -> samples
        1 -> ShortArray(samples.size * 2) { samples[it / 2] }
        else -> ShortArray(samples.size / channels * 2) { samples[it / 2 * channels + it % 2] }
    }

    private val equalizer = SpottyFlyCastEqualizer()

    /** Waits for room, giving up if the song is dropped or moved. */
    private fun send(samples: ShortArray) {
        if (held) {
            ready = true
            while (held && !finished) Thread.sleep(10)
        }
        if (finished) return
        setRate()
        var at = 0
        while (at < samples.size && !finished && wanted < 0) {
            val size = minOf(2_048, samples.size - at)
            val chunk = samples.copyOfRange(at, at + size)
            // Once for each piece, and as late as possible, so that a change is soon heard.
            equalizer.apply(chunk, rate)
            while (!finished && wanted < 0) {
                if (!paused && SpottyFlyAirPlayNative.write(session, chunk, size)) {
                    at += size
                    sent += size / 2
                    started = true
                    break
                }
                if (SpottyFlyAirPlayNative.state(session) == ENDED) return
                Thread.sleep(5)
            }
        }
    }
}
