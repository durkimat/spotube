/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.spotube.spottyfly.cast.SpottyFlyCastFormat
import java.nio.ByteOrder
import java.io.RandomAccessFile
import java.io.FileOutputStream
import android.media.MediaCodecInfo
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.nio.ByteBuffer

/** Copies the audio of the file at [input] into an ordinary M4A at [output], without re-encoding it. */
fun remuxToM4a(input: String, output: String) {
    val extractor = MediaExtractor()
    var muxer: MediaMuxer? = null
    try {
        extractor.setDataSource(input)
        val track = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: error("No audio in the file")
        val format = extractor.getTrackFormat(track)
        extractor.selectTrack(track)
        val out = MediaMuxer(output, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).also { muxer = it }
        val into = out.addTrack(format)
        out.start()
        val buffer = ByteBuffer.allocate(1 shl 20)
        val info = MediaCodec.BufferInfo()
        while (true) {
            val size = extractor.readSampleData(buffer, 0)
            if (size < 0) break
            // Every frame of AAC stands on its own.
            info.set(0, size, extractor.sampleTime, MediaCodec.BUFFER_FLAG_KEY_FRAME)
            out.writeSampleData(into, buffer, info)
            extractor.advance()
        }
        out.stop()
    } finally {
        muxer?.release()
        extractor.release()
    }
}

/** Writes the song in the file at [input] to [output] in the form [format]. */
fun convertSong(input: String, output: String, format: SpottyFlyCastFormat) {
    when (format) {
        SpottyFlyCastFormat.Original -> error("Nothing to convert")
        SpottyFlyCastFormat.M4a -> remuxToM4a(input, output)
        // AAC is only unwrapped; anything else has to be encoded.
        SpottyFlyCastFormat.Aac -> if (!unwrapAac(input, output)) encode(input, output, MediaFormat.MIMETYPE_AUDIO_AAC, 192_000)
        SpottyFlyCastFormat.SmallAac -> encode(input, output, MediaFormat.MIMETYPE_AUDIO_AAC, 96_000)
        SpottyFlyCastFormat.Flac -> encode(input, output, MediaFormat.MIMETYPE_AUDIO_FLAC, 0)
        SpottyFlyCastFormat.Wav -> writeWav(input, output)
    }
}

private fun <T> withAudio(input: String, use: (MediaExtractor, MediaFormat) -> T): T {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(input)
        val track = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: error("No audio in the file")
        extractor.selectTrack(track)
        return use(extractor, extractor.getTrackFormat(track))
    } finally {
        extractor.release()
    }
}

private val AAC_RATES = listOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350)

/** The seven bytes that go before each frame of AAC-LC sent without a container. */
private fun adtsHeader(frame: Int, rateIndex: Int, channels: Int): ByteArray {
    val length = frame + 7
    return byteArrayOf(
        0xFF.toByte(), 0xF1.toByte(),
        ((1 shl 6) or (rateIndex shl 2) or (channels shr 2)).toByte(),
        (((channels and 3) shl 6) or (length shr 11)).toByte(),
        (length shr 3).toByte(),
        (((length and 7) shl 5) or 0x1F).toByte(),
        0xFC.toByte(),
    )
}

private fun unwrapAac(input: String, output: String): Boolean = withAudio(input) { extractor, format ->
    if (format.getString(MediaFormat.KEY_MIME) != MediaFormat.MIMETYPE_AUDIO_AAC) return@withAudio false
    // The first two bytes of the decoder's settings: kind (5 bits), rate (4), channels (4).
    val settings = format.getByteBuffer("csd-0") ?: return@withAudio false
    val bits = ((settings.get(0).toInt() and 0xFF) shl 8) or (settings.get(1).toInt() and 0xFF)
    val rateIndex = (bits shr 7) and 0xF
    val channels = (bits shr 3) and 0xF
    if (rateIndex >= AAC_RATES.size || channels !in 1..7) return@withAudio false
    FileOutputStream(output).buffered().use { out ->
        val buffer = ByteBuffer.allocate(1 shl 20)
        while (true) {
            val size = extractor.readSampleData(buffer, 0)
            if (size < 0) break
            out.write(adtsHeader(size, rateIndex, channels))
            out.write(buffer.array(), buffer.arrayOffset(), size)
            extractor.advance()
        }
    }
    true
}

/** Decodes to 16-bit sound, handing each piece to [piece] with its rate and channels. */
private fun decode(input: String, piece: (ByteArray, rate: Int, channels: Int) -> Unit) =
    withAudio(input) { extractor, format -> decodeSong(extractor, format, piece) }

/** The same for a file already open at its audio. */
internal fun decodeSong(extractor: MediaExtractor, format: MediaFormat, piece: (ByteArray, rate: Int, channels: Int) -> Unit) {
    val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
    try {
        codec.configure(format, null, null, 0)
        codec.start()
        var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        fun encodingOf(of: MediaFormat) =
            if (of.containsKey(MediaFormat.KEY_PCM_ENCODING)) of.getInteger(MediaFormat.KEY_PCM_ENCODING)
            else AudioFormat.ENCODING_PCM_16BIT
        // A WAV file's own samples come through as they are, so may be wider than 16 bits.
        var encoding = encodingOf(format)
        var fed = false
        val info = MediaCodec.BufferInfo()
        while (true) {
            if (!fed) {
                val slot = codec.dequeueInputBuffer(5_000)
                if (slot >= 0) {
                    val size = extractor.readSampleData(codec.getInputBuffer(slot)!!, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(slot, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        fed = true
                    } else {
                        codec.queueInputBuffer(slot, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val slot = codec.dequeueOutputBuffer(info, 5_000)
            if (slot == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val now = codec.outputFormat
                rate = now.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                channels = now.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                encoding = encodingOf(now)
            } else if (slot >= 0) {
                val data = codec.getOutputBuffer(slot)!!
                data.position(info.offset)
                data.limit(info.offset + info.size)
                data.order(ByteOrder.nativeOrder())
                val bytes = to16Bit(data, encoding)
                codec.releaseOutputBuffer(slot, false)
                if (bytes.isNotEmpty()) piece(bytes, rate, channels)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        }
    } finally {
        codec.release()
    }
}

/** [data] as 16-bit little-endian samples, whatever it came as. */
private fun to16Bit(data: ByteBuffer, encoding: Int): ByteArray {
    if (encoding == AudioFormat.ENCODING_PCM_16BIT) return ByteArray(data.remaining()).also { data.get(it) }
    // The wider whole-number forms keep their two most telling bytes last.
    val width = when (encoding) {
        AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.ENCODING_PCM_32BIT -> 4
        AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3
        else -> error("Sound of a kind not handled: $encoding")
    }
    val out = ByteBuffer.allocate(data.remaining() / width * 2).order(ByteOrder.LITTLE_ENDIAN)
    if (encoding == AudioFormat.ENCODING_PCM_FLOAT) {
        val all = data.asFloatBuffer()
        while (all.hasRemaining()) out.putShort((all.get().coerceIn(-1f, 1f) * 32767).toInt().toShort())
    } else {
        var at = data.position() + width - 2
        while (at + 1 < data.limit()) {
            out.put(data.get(at))
            out.put(data.get(at + 1))
            at += width
        }
    }
    return out.array()
}

private fun writeWav(input: String, output: String) {
    RandomAccessFile(output, "rw").use { file ->
        file.setLength(0)
        file.write(ByteArray(44))
        var rate = 0
        var channels = 0
        decode(input) { bytes, r, c ->
            rate = r
            channels = c
            file.write(bytes)
        }
        check(rate > 0) { "Nothing could be decoded" }
        val length = (file.length() - 44).toInt()
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray()).putInt(length + 36).put("WAVEfmt ".toByteArray()).putInt(16)
        header.putShort(1).putShort(channels.toShort()).putInt(rate).putInt(rate * channels * 2)
        header.putShort((channels * 2).toShort()).putShort(16).put("data".toByteArray()).putInt(length)
        file.seek(0)
        file.write(header.array())
    }
}

/** Decodes the song and encodes it again as FLAC, or as AAC at [bitRate]. */
private fun encode(input: String, output: String, type: String, bitRate: Int) {
    val flac = type == MediaFormat.MIMETYPE_AUDIO_FLAC
    var codec: MediaCodec? = null
    var rate = 0
    var channels = 0
    var samples = 0L
    val info = MediaCodec.BufferInfo()
    try {
        FileOutputStream(output).buffered().use { out ->
            fun drain(toEnd: Boolean) {
                val encoder = codec ?: return
                while (true) {
                    val slot = encoder.dequeueOutputBuffer(info, if (toEnd) 5_000 else 0)
                    if (slot == MediaCodec.INFO_TRY_AGAIN_LATER) if (toEnd) continue else return
                    if (slot < 0) continue
                    val data = encoder.getOutputBuffer(slot)!!
                    data.position(info.offset)
                    data.limit(info.offset + info.size)
                    val bytes = ByteArray(info.size).also { data.get(it) }
                    val settings = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    encoder.releaseOutputBuffer(slot, false)
                    if (bytes.isNotEmpty()) {
                        // FLAC's settings are the head of the file; AAC carries its own before each frame.
                        if (!flac && !settings) out.write(adtsHeader(bytes.size, AAC_RATES.indexOf(rate), channels))
                        if (flac || !settings) out.write(bytes)
                    }
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
            fun feed(bytes: ByteArray, end: Boolean) {
                val encoder = codec!!
                var at = 0
                while (at < bytes.size || end) {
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
            decode(input) { bytes, r, c ->
                if (codec == null) {
                    rate = r
                    channels = c
                    val wanted = MediaFormat.createAudioFormat(type, r, c)
                    wanted.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                    if (flac) wanted.setInteger(MediaFormat.KEY_FLAC_COMPRESSION_LEVEL, 5)
                    else {
                        check(r in AAC_RATES && c <= 2) { "AAC can't be made from $r Hz, $c channels" }
                        wanted.setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
                        wanted.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    }
                    codec = MediaCodec.createEncoderByType(type).also {
                        it.configure(wanted, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                        it.start()
                    }
                }
                feed(bytes, false)
                drain(false)
            }
            check(codec != null) { "Nothing could be decoded" }
            feed(ByteArray(0), true)
            drain(true)
        }
    } finally {
        codec?.release()
    }
    if (flac) noteLength(output, samples)
}

/** The encoder doesn't know the length when it writes FLAC's header; players use it to show how long is left. */
private fun noteLength(file: String, samples: Long) {
    RandomAccessFile(file, "rw").use {
        val head = ByteArray(26)
        it.readFully(head)
        if (head.decodeToString(0, 4) != "fLaC") return
        head[21] = ((head[21].toInt() and 0xF0) or ((samples shr 32).toInt() and 0x0F)).toByte()
        for (i in 0..3) head[22 + i] = (samples shr (8 * (3 - i))).toByte()
        it.seek(0)
        it.write(head)
    }
}
