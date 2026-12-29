/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** Makes lossless downloads into AAC with the phone's own codecs. */
class AndroidSpottyFlyConverter(private val context: Context) : SpottyFlyConverter {
    // One at a time: phones have only so many codecs, and this is heavy work.
    private val turn = Mutex()

    private fun open(location: String): MediaExtractor = MediaExtractor().apply {
        if (location.startsWith("content:")) setDataSource(context, location.toUri(), null)
        else setDataSource(location)
    }

    override fun isLossless(location: String): Boolean = runCatching {
        val extractor = open(location)
        try {
            (0 until extractor.trackCount).any {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) in
                    setOf("audio/flac", "audio/raw", "audio/alac")
            }
        } finally {
            extractor.release()
        }
    }.getOrDefault(false)

    override fun cover(location: String): ByteArray? = runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            if (location.startsWith("content:")) retriever.setDataSource(context, location.toUri())
            else retriever.setDataSource(location)
            retriever.embeddedPicture
        } finally {
            retriever.release()
        }
    }.getOrNull()

    override suspend fun toAac(input: String, output: String, bitrate: Int) = turn.withLock {
        withContext(Dispatchers.IO) {
            var done = false
            try {
                encode(input, output, bitrate) { ensureActive() }
                done = true
            } finally {
                if (!done) File(output).delete()
            }
        }
    }

    private fun encode(input: String, output: String, bitrate: Int, going: () -> Unit) {
        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var into = -1
        var decimator: SpottyFlyDecimator? = null
        var rate = 0
        var channels = 0
        var samples = 0L
        val info = MediaCodec.BufferInfo()
        val expected: Long
        val extractor = open(input)
        try {
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: error("No audio in the file")
            val source = extractor.getTrackFormat(track)
            extractor.selectTrack(track)
            expected = if (source.containsKey(MediaFormat.KEY_DURATION)) source.getLong(MediaFormat.KEY_DURATION) else 0

            val out = MediaMuxer(output, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).also { muxer = it }
            fun drain(toEnd: Boolean) {
                val encoder = codec ?: return
                while (true) {
                    going()
                    val slot = encoder.dequeueOutputBuffer(info, if (toEnd) 5_000 else 0)
                    if (slot == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        into = out.addTrack(encoder.outputFormat)
                        out.start()
                        continue
                    }
                    if (slot == MediaCodec.INFO_TRY_AGAIN_LATER) if (toEnd) continue else return
                    if (slot < 0) continue
                    val settings = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (info.size > 0 && !settings) out.writeSampleData(into, encoder.getOutputBuffer(slot)!!, info)
                    encoder.releaseOutputBuffer(slot, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
            fun feed(bytes: ByteArray, end: Boolean) {
                val encoder = codec!!
                var at = 0
                while (at < bytes.size || end) {
                    going()
                    val slot = encoder.dequeueInputBuffer(5_000)
                    if (slot >= 0) {
                        val space = encoder.getInputBuffer(slot)!!
                        space.clear()
                        val size = minOf(space.remaining(), bytes.size - at)
                        space.put(bytes, at, size)
                        val time = samples * 1_000_000 / rate
                        samples += size / (2 * channels)
                        at += size
                        encoder.queueInputBuffer(slot, 0, size, time, if (end) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                        if (end) return
                    }
                    drain(false)
                }
            }
            decodeSong(extractor, source) { bytes, from, count ->
                if (codec == null) {
                    check(count <= 2) { "AAC isn't made from $count channels here" }
                    channels = count
                    val factor = spottyFlyDecimation(from)
                    rate = from / factor
                    if (factor > 1) decimator = SpottyFlyDecimator(factor, count)
                    val wanted = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, count)
                    wanted.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                    wanted.setInteger(MediaFormat.KEY_BIT_RATE, if (count == 1) minOf(bitrate, 192_000) else bitrate)
                    wanted.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).also {
                        it.configure(wanted, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                        it.start()
                    }
                }
                feed(decimator?.feed(bytes) ?: bytes, false)
                drain(false)
            }
            check(codec != null) { "Nothing could be decoded" }
            // The original is deleted afterwards, so a song that stopped part way must not pass.
            check(samples * 1_000_000 / rate >= expected - expected / 50) { "Only part of the song could be read" }
            feed(ByteArray(0), true)
            drain(true)
            out.stop()
        } finally {
            codec?.release()
            muxer?.release()
            extractor.release()
        }
    }
}
