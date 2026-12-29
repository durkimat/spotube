/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** What to divide a sample rate by to bring it to one AAC is made at: 96 kHz becomes 48. */
internal fun spottyFlyDecimation(rate: Int): Int {
    var factor = 1
    while (rate / factor > 48_000) factor *= 2
    return factor
}

/**
 * Brings 16-bit sound down to a [factor]th of its rate, taking out first what the lower rate
 * couldn't hold. Fed a piece at a time.
 */
internal class SpottyFlyDecimator(private val factor: Int, private val channels: Int) {
    // A windowed sinc, cutting off a little below half the new rate.
    private val taps = FloatArray(32 * factor + 1).also { taps ->
        val middle = taps.size / 2
        val cutoff = 0.46 / factor
        var sum = 0.0
        for (i in taps.indices) {
            val x = (i - middle).toDouble()
            val sinc = if (x == 0.0) 2 * cutoff else sin(2 * PI * cutoff * x) / (PI * x)
            val window = 0.42 - 0.5 * cos(2 * PI * i / (taps.size - 1)) + 0.08 * cos(4 * PI * i / (taps.size - 1))
            taps[i] = (sinc * window).toFloat()
            sum += taps[i]
        }
        for (i in taps.indices) taps[i] = (taps[i] / sum).toFloat()
    }

    /** The last frames seen, so that one piece runs on into the next. */
    private val history = Array(channels) { FloatArray(taps.size) }
    private var at = 0
    private var due = 0

    /** [bytes] are little-endian frames. */
    fun feed(bytes: ByteArray): ByteArray {
        val frames = bytes.size / (2 * channels)
        val out = ByteArray((frames / factor + 1) * 2 * channels)
        var written = 0
        for (frame in 0 until frames) {
            for (channel in 0 until channels) {
                val i = (frame * channels + channel) * 2
                history[channel][at] = ((bytes[i + 1].toInt() shl 8) or (bytes[i].toInt() and 0xFF)).toFloat()
            }
            at = (at + 1) % taps.size
            if (due == 0) for (channel in 0 until channels) {
                val held = history[channel]
                var sum = 0f
                var from = at
                for (tap in taps) {
                    sum += tap * held[from]
                    from++
                    if (from == held.size) from = 0
                }
                val value = sum.roundToInt().coerceIn(-32768, 32767)
                out[written++] = value.toByte()
                out[written++] = (value shr 8).toByte()
            }
            due = (due + 1) % factor
        }
        return out.copyOf(written)
    }
}
