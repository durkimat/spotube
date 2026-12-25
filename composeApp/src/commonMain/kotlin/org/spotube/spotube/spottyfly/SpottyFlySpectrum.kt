/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 *
 * The analysis is from the same author's PhoneGuard: a Hann-windowed FFT, bands spaced by pitch,
 * the strongest bin in each, on a fixed scale so that a quiet song looks quiet.
 */

package org.spotube.spotube.spottyfly

import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Levels for the spectrum analyser, taken from the player's own decoded audio, so no microphone or
 * recording permission is needed and the phone's volume makes no difference. Work is only done while
 * something is drawing it.
 */
object SpottyFlySpectrum {
    const val BARS = 24
    private const val SIZE = 2048
    /** A new reading this often, so a long enough window for the bass doesn't make the bars sluggish. */
    private const val HOP = SIZE / 2
    private const val LOWEST = 30.0
    private const val HIGHEST = 18000.0
    private const val KEPT = 64

    /** The player decodes a little ahead of what is heard. */
    private val AHEAD = 250.milliseconds

    private class Frame(val due: Duration, val levels: FloatArray)

    private val start = TimeSource.Monotonic.markNow()
    private val frames = arrayOfNulls<Frame>(KEPT)

    @Volatile private var written = 0
    @Volatile private var lookedAt = Duration.ZERO
    private val pending = DoubleArray(SIZE)
    private var filled = 0
    private var lastDue = Duration.ZERO
    private val window = DoubleArray(SIZE) { 0.5 - 0.5 * cos(2 * PI * it / (SIZE - 1)) }

    /** Whether anything has drawn the analyser lately. */
    fun wanted(): Boolean = lookedAt > Duration.ZERO && start.elapsedNow() - lookedAt < 1.seconds

    /** One decoded sample, all channels mixed. Audio thread. */
    fun add(sample: Double, rateHz: Int) {
        pending[filled++] = sample
        if (filled < SIZE) return
        val length = (HOP * 1000.0 / rateHz).milliseconds
        val now = start.elapsedNow()
        // Audio arrives in bursts; its frames are laid out one after another from when it will be heard.
        lastDue = if (lastDue + length < now || lastDue > now + 2.seconds) now + AHEAD else lastDue + length
        frames[written % KEPT] = Frame(lastDue, analyse(pending, rateHz))
        written++
        pending.copyInto(pending, 0, HOP, SIZE)
        filled = SIZE - HOP
    }

    /** The levels, 0 to 1, for what is being heard now; null when nothing is playing here. */
    fun now(): FloatArray? {
        val now = start.elapsedNow()
        lookedAt = now
        var best: Frame? = null
        for (frame in frames) {
            if (frame != null && frame.due <= now && (best == null || frame.due > best.due)) best = frame
        }
        return best?.takeIf { now - it.due < 200.milliseconds }?.levels
    }

    private const val BOTTOM_DB = -52.0
    private const val TOP_DB = -10.0
    private const val GATE_DB = -60.0

    internal fun analyse(samples: DoubleArray, rateHz: Int): FloatArray {
        val n = samples.size
        val mean = samples.sum() / n
        val re = DoubleArray(n) { (samples[it] - mean) * window[it] }
        val im = DoubleArray(n)
        fft(re, im)
        val bins = n / 2
        val perBin = rateHz.toDouble() / n
        return FloatArray(BARS) { bar ->
            val low = LOWEST * (HIGHEST / LOWEST).pow(bar / BARS.toDouble())
            val high = LOWEST * (HIGHEST / LOWEST).pow((bar + 1) / BARS.toDouble())
            var from = (low / perBin).toInt().coerceIn(1, bins - 1)
            var to = (high / perBin).toInt().coerceIn(from, bins - 1)
            if (to == from) {
                from = ((low + high) / 2 / perBin).toInt().coerceIn(1, bins - 1)
                to = from
            }
            var top = 0.0
            for (k in from..to) top = max(top, re[k] * re[k] + im[k] * im[k])
            val db = 20 * log10(sqrt(top) / (n / 4.0) + 1e-6)
            // Music has far less energy up high, so each bar is lifted a little more than the last.
            val lifted = if (db < GATE_DB) -200.0 else db + bar * 0.7
            ((lifted - BOTTOM_DB) / (TOP_DB - BOTTOM_DB)).coerceIn(0.0, 1.0).pow(1.4).toFloat()
        }
    }

    /** In-place radix-2 FFT. */
    private fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                re[i] = re[j].also { re[j] = re[i] }
                im[i] = im[j].also { im[j] = im[i] }
            }
        }
        var length = 2
        while (length <= n) {
            val angle = -2 * PI / length
            val wr = cos(angle)
            val wi = sin(angle)
            var i = 0
            while (i < n) {
                var cr = 1.0
                var ci = 0.0
                for (k in 0 until length / 2) {
                    val a = i + k
                    val b = a + length / 2
                    val vr = re[b] * cr - im[b] * ci
                    val vi = re[b] * ci + im[b] * cr
                    re[b] = re[a] - vr
                    im[b] = im[a] - vi
                    re[a] += vr
                    im[a] += vi
                    val next = cr * wr - ci * wi
                    ci = cr * wi + ci * wr
                    cr = next
                }
                i += length
            }
            length = length shl 1
        }
    }
}
