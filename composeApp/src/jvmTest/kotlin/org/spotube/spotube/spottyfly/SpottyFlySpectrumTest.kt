/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import kotlin.time.Duration.Companion.seconds
import kotlin.time.Duration.Companion.milliseconds
import kotlin.test.assertEquals
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpottyFlySpectrumTest {
    @AfterTest
    fun forget() {
        SpottyFlySpectrum.heard = { null }
    }

    @Test
    fun aToneInEachBandLightsItsBar() {
        val rate = 44_100
        for (bar in 0 until SpottyFlySpectrum.BARS) {
            val hz = 30.0 * 600.0.pow((bar + 0.5) / SpottyFlySpectrum.BARS)
            val levels = SpottyFlySpectrum.analyse(DoubleArray(2048) { sin(2 * PI * hz * it / rate) * 0.35 }, rate)
            // The lowest bands are narrower than the analysis can separate, so neighbours light with them.
            assertTrue(levels[bar] >= levels.max() - 0.15f, "bar $bar at ${hz.toInt()} Hz: ${levels.toList()}")
        }
    }

    @Test
    fun audioShowsWhenItIsHeardAndNotWhenItIsDecoded() {
        var position: Long? = 100_000_000
        SpottyFlySpectrum.heard = { position }
        val rate = 44_100
        // Half a second of a tone, decoded before the listener has got to it.
        for (i in 0 until rate / 2) {
            SpottyFlySpectrum.add(sin(2 * PI * 1000 * i / rate) * 0.3, rate, 100_800_000 + i * 1_000_000L / rate)
        }
        assertNull(SpottyFlySpectrum.now())
        position = 101_000_000
        assertNotNull(SpottyFlySpectrum.now())
        // Well past it, and with nothing playing here, there is nothing to show.
        position = 102_000_000
        assertNull(SpottyFlySpectrum.now())
        position = null
        assertNull(SpottyFlySpectrum.now())
    }

    @Test
    fun keepsTimeBetweenThePlayersOwnUpdates() {
        val clock = PlayClock()
        // A player that moves its position on four times a second, looked at sixty times a second.
        val seen = (0..120).map { frame -> clock.at(position = frame / 15 * 250_000L, now = (frame * 1000 / 60).milliseconds) }
        seen.zipWithNext { before, after -> assertTrue(after - before in 10_000L..25_000L, "$before then $after") }
        // One that stops moving isn't run on for ever, and a seek is taken at once.
        assertEquals(2_500_000L, clock.at(2_000_000L, 60.seconds))
        assertEquals(9_000_000L, clock.at(9_000_000L, 61.seconds))
        clock.reset()
        assertEquals(9_000_000L, clock.at(9_000_000L, 90.seconds))
    }
}
