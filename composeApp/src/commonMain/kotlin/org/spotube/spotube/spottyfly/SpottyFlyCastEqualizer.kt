/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.spotube.core.audioplayer.equalizer.EqualizerCurve
import org.spotube.spotube.core.audioplayer.equalizer.EqualizerDsp
import kotlin.concurrent.Volatile
import kotlin.math.roundToInt

/**
 * The equaliser for sound the phone decodes and sends on itself (AirPlay), which never passes through the
 * phone's player. [curve] is whatever the player was last given, so both always sound alike.
 */
internal class SpottyFlyCastEqualizer {
    private var dsp: EqualizerDsp? = null
    private var set: EqualizerCurve? = null

    /** Changes [samples], stereo at [rate], in place. Each piece of a song is to be given once. */
    fun apply(samples: ShortArray, rate: Int) {
        val now = curve
        var dsp = dsp?.takeIf { it.sampleRate == rate }
        if (dsp == null || now !== set) {
            dsp = dsp ?: EqualizerDsp(rate, 2).also { this.dsp = it }
            dsp.setCurve(now)
            set = now
        }
        if (dsp.isBypassed) return
        for (at in samples.indices) {
            samples[at] = (dsp.process(samples[at] / 32768f, at and 1) * 32767f).roundToInt().toShort()
        }
    }

    companion object {
        @Volatile var curve: EqualizerCurve? = null
    }
}
