/*
 * Copyright (C) 2026 Kingkor Roy Tirtho and Spotube Contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package org.spotube.spotube.core.audioplayer.equalizer

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Ten peaking biquads (RBJ cookbook) at [EQUALIZER_BAND_FREQUENCIES] plus a preamp, for players
 * without a built-in equalizer (ExoPlayer on Android). Not thread safe: [setCurve] and [process]
 * must run on the same thread (the audio thread).
 */
class EqualizerDsp(val sampleRate: Int, val channelCount: Int) {
    private val b0 = DoubleArray(EQUALIZER_BAND_COUNT)
    private val b1 = DoubleArray(EQUALIZER_BAND_COUNT)
    private val b2 = DoubleArray(EQUALIZER_BAND_COUNT)
    private val a1 = DoubleArray(EQUALIZER_BAND_COUNT)
    private val a2 = DoubleArray(EQUALIZER_BAND_COUNT)
    private val active = BooleanArray(EQUALIZER_BAND_COUNT)

    /** Filter state, `[channel * EQUALIZER_BAND_COUNT + band]`. */
    private val z1 = DoubleArray(channelCount * EQUALIZER_BAND_COUNT)
    private val z2 = DoubleArray(channelCount * EQUALIZER_BAND_COUNT)

    private var preamp = 1.0

    private val limiter = PeakLimiter(sampleRate * channelCount)

    /** True when [process] returns its input unchanged. */
    var isBypassed: Boolean = true
        private set

    init {
        require(sampleRate > 0 && channelCount > 0) { "Invalid audio format: $sampleRate Hz, $channelCount channels" }
    }

    /**
     * Switches to [curve] (null bypasses). The state of bands that keep running is kept so the
     * change doesn't click; bands that start running begin from silence.
     */
    fun setCurve(curve: EqualizerCurve?) {
        if (curve == null) {
            active.fill(false)
            preamp = 1.0
            isBypassed = true
            return
        }
        preamp = 10.0.pow(curve.preampDb / 20.0)
        var anyBand = false
        for (band in 0 until EQUALIZER_BAND_COUNT) {
            val frequency = EQUALIZER_BAND_FREQUENCIES[band]
            val gain = curve.bandGainsDb.getOrElse(band) { 0f }.toDouble()
            // A band at or past Nyquist can't be realised; near it the filter turns unstable.
            val runs = abs(gain) >= EQUALIZER_SILENT_DB && frequency < sampleRate * 0.45
            if (runs && !active[band]) clearBandState(band)
            active[band] = runs
            if (!runs) continue
            anyBand = true
            setPeaking(band, frequency, gain, BAND_Q[band])
        }
        isBypassed = !anyBand && abs(preamp - 1.0) < 1e-4
    }

    /** Filters one sample of [channel]. The result stays within -1..1 (see [PeakLimiter]). */
    fun process(sample: Float, channel: Int): Float {
        if (isBypassed) return sample
        var x = sample * preamp
        val offset = channel * EQUALIZER_BAND_COUNT
        for (band in 0 until EQUALIZER_BAND_COUNT) {
            if (!active[band]) continue
            val state = offset + band
            val y = b0[band] * x + z1[state]
            z1[state] = b1[band] * x - a1[band] * y + z2[state]
            z2[state] = b2[band] * x - a2[band] * y
            x = y
        }
        return (x * limiter.gainFor(abs(x))).toFloat()
    }

    /** How much the bands raise or lower [frequency], in dB, leaving out the preamp. */
    internal fun responseDb(frequency: Double): Double {
        val w = 2.0 * PI * frequency / sampleRate
        var power = 1.0
        for (band in 0 until EQUALIZER_BAND_COUNT) {
            if (!active[band]) continue
            fun squared(c0: Double, c1: Double, c2: Double): Double {
                val real = c0 + c1 * cos(w) + c2 * cos(2 * w)
                val imaginary = c1 * sin(w) + c2 * sin(2 * w)
                return real * real + imaginary * imaginary
            }
            power *= squared(b0[band], b1[band], b2[band]) / squared(1.0, a1[band], a2[band])
        }
        return 10.0 * kotlin.math.log10(power)
    }

    /** Forgets the filter history, e.g. after a seek. */
    fun reset() {
        z1.fill(0.0)
        z2.fill(0.0)
        limiter.reset()
    }

    private fun clearBandState(band: Int) {
        for (channel in 0 until channelCount) {
            z1[channel * EQUALIZER_BAND_COUNT + band] = 0.0
            z2[channel * EQUALIZER_BAND_COUNT + band] = 0.0
        }
    }

    private fun setPeaking(band: Int, frequency: Double, gainDb: Double, q: Double) {
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * frequency / sampleRate
        val alpha = sin(w0) / (2.0 * q)
        val cosW0 = cos(w0)
        val a0 = 1.0 + alpha / a
        b0[band] = (1.0 + alpha * a) / a0
        b1[band] = (-2.0 * cosW0) / a0
        b2[band] = (1.0 - alpha * a) / a0
        a1[band] = (-2.0 * cosW0) / a0
        a2[band] = (1.0 - alpha / a) / a0
    }

    private companion object {
        /**
         * Each band covers the span between the geometric midpoints to its neighbours (mirrored at
         * the ends): one octave for the ISO bands, Q ≈ 1.41, so neighbours neither gap nor pile up.
         */
        val BAND_Q: DoubleArray = DoubleArray(EQUALIZER_BAND_COUNT) { band ->
            val f = EQUALIZER_BAND_FREQUENCIES
            val upper = if (band < f.lastIndex) sqrt(f[band] * f[band + 1]) else f[band] * f[band] / sqrt(f[band] * f[band - 1])
            val lower = if (band > 0) sqrt(f[band] * f[band - 1]) else f[band] * f[band] / upper
            val ratio = 2.0.pow(log2(upper / lower))
            sqrt(ratio) / (ratio - 1.0)
        }
    }
}

/** The loudest a sample is let out at: just under full scale. */
private const val CEILING = 0.98
private const val HOLD_SECONDS = 0.05
private const val RELEASE_SECONDS = 0.2

/**
 * Turns the level down the moment a peak would pass full scale, holds it there briefly and lets it
 * back up slowly, so that the shape of the sound is kept rather than bent. [samplesPerSecond] counts
 * every channel: they share the one gain, so the stereo picture doesn't move.
 */
internal class PeakLimiter(samplesPerSecond: Int) {
    private val hold = (samplesPerSecond * HOLD_SECONDS).toInt()
    private val release = 1.0 - kotlin.math.exp(-1.0 / (samplesPerSecond * RELEASE_SECONDS))
    private var gain = 1.0
    private var held = 0

    /** The gain for the sample of this size, which it never lets past the ceiling. */
    fun gainFor(magnitude: Double): Double {
        val most = if (magnitude > CEILING) CEILING / magnitude else 1.0
        if (most < gain) {
            gain = most
            held = hold
        } else if (held > 0) {
            held--
        } else if (gain < 1.0) {
            gain = minOf(most, gain + (1.0 - gain) * release)
            if (gain > 0.9999) gain = 1.0
        }
        return gain
    }

    fun reset() {
        gain = 1.0
        held = 0
    }
}

/** The curve's largest boost over what can be heard, in dB; bands next to each other add up. Never below 0. */
internal fun peakBoostDb(bandGainsDb: List<Float>): Float {
    if (bandGainsDb.none { it >= EQUALIZER_SILENT_DB }) return 0f
    val dsp = EqualizerDsp(48_000, 1)
    dsp.setCurve(EqualizerCurve(0f, bandGainsDb))
    var most = 0.0
    // A twelfth of an octave apart from 20 Hz to 20 kHz.
    var frequency = 20.0
    while (frequency <= 20_000.0) {
        most = maxOf(most, dsp.responseDb(frequency))
        frequency *= 1.0594630943592953
    }
    return most.toFloat()
}
