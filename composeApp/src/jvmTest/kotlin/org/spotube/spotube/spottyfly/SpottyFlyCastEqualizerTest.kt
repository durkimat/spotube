/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.spotube.core.audioplayer.equalizer.EqualizerCurve
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertTrue

class SpottyFlyCastEqualizerTest {
    private fun tone() = ShortArray(8_820) { (sin(2 * PI * 1000 * (it / 2) / 44_100) * 8_000).toInt().toShort() }

    private fun loudest(samples: ShortArray) = samples.drop(samples.size / 2).maxOf { abs(it.toInt()) }

    @AfterTest
    fun flat() { SpottyFlyCastEqualizer.curve = null }

    @Test
    fun soundIsChangedOnlyWhileThereIsACurve() {
        val equalizer = SpottyFlyCastEqualizer()
        val plain = tone().also { equalizer.apply(it, 44_100) }
        assertContentEquals(tone(), plain)
        SpottyFlyCastEqualizer.curve = EqualizerCurve(bandGainsDb = List(10) { -12f }, preampDb = 0f)
        val cut = tone().also { equalizer.apply(it, 44_100) }
        assertTrue(loudest(cut) < loudest(plain) / 2)
        SpottyFlyCastEqualizer.curve = null
        assertContentEquals(tone(), tone().also { equalizer.apply(it, 44_100) })
    }
}
