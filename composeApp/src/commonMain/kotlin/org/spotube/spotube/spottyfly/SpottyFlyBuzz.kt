package org.spotube.spotube.spottyfly

import kotlin.math.PI
import kotlin.math.cos

/** One channel of sound, sixteen bits a sample. */
internal class SpottyFlySound(val sampleRate: Int, val samples: ShortArray)

/** The sound in [file], or null if it isn't a sixteen bit WAV. Only the first channel is kept. */
internal fun readWav(file: ByteArray): SpottyFlySound? {
    fun number(at: Int, bytes: Int) = (0 until bytes).sumOf { (file[at + it].toInt() and 0xff) shl (8 * it) }
    fun name(at: Int) = file.decodeToString(at, at + 4)
    if (file.size < 12 || name(0) != "RIFF" || name(8) != "WAVE") return null
    var at = 12
    var channels = 0
    var rate = 0
    while (at + 8 <= file.size) {
        val length = number(at + 4, 4)
        val from = at + 8
        if (name(at) == "fmt " && from + 16 <= file.size) {
            if (number(from, 2) != 1 || number(from + 14, 2) != 16) return null
            channels = number(from + 2, 2)
            rate = number(from + 4, 4)
        } else if (name(at) == "data") {
            if (channels < 1 || rate < 1) return null
            // Some writers leave the length unfilled.
            val bytes = if (length <= 0 || length > file.size - from) file.size - from else length
            val samples = ShortArray(bytes / (2 * channels)) { number(from + it * 2 * channels, 2).toShort() }
            return if (samples.isEmpty()) null else SpottyFlySound(rate, samples)
        }
        if (length < 0) return null
        at = from + length + length % 2
    }
    return null
}

/** [samples] with their loudness fluttering, as if the speaker's wings were going. */
internal fun wingbeat(samples: ShortArray, sampleRate: Int, beats: Float = 32f, depth: Float = 0.35f): ShortArray =
    ShortArray(samples.size) { at ->
        val dip = depth * (0.5 - 0.5 * cos(2 * PI * beats * at / sampleRate))
        (samples[at] * (1 - dip)).toInt().toShort()
    }
