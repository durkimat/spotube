/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.ui.geometry.Offset
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpottyFlyDjVisitTest {
    private val width = 1080f
    private val height = 2400f
    private val margin = 200f

    private fun outside(at: Offset) = at.x < 0f || at.x > width || at.y < 0f || at.y > height

    private fun flights(count: Int): List<DjFlight> {
        var style: DjFlightStyle? = null
        val random = Random(7)
        return List(count) {
            style = djFlightStyle(style, random)
            DjFlight(width, height, margin, random, style!!)
        }
    }

    @Test
    fun `a visit comes from off the screen and leaves it again, and soon`() {
        for (flight in flights(300)) {
            assertTrue(outside(flight.at(0f).at), "starts outside: ${flight.style}")
            assertTrue(outside(flight.at(flight.seconds).at), "ends outside: ${flight.style}")
            assertTrue(flight.seconds in 2f..20f, "${flight.style} lasts ${flight.seconds}")
        }
    }

    @Test
    fun `it flies without jumps`() {
        for (flight in flights(100)) {
            var before = flight.at(0f).at
            var time = 0f
            while (time < flight.seconds) {
                time += 1f / 60f
                val here = flight.at(time).at
                // A sixtieth of a second never moves it more than a twentieth of the screen's width.
                assertTrue((here - before).getDistance() < width / 20f, "${flight.style} jumped at $time")
                before = here
            }
        }
    }

    @Test
    fun `no two visits are the same, and a style never follows itself`() {
        val all = flights(60)
        assertEquals(all.size, all.map { it.at(it.seconds / 2).at }.distinct().size)
        all.zipWithNext().forEach { (a, b) -> assertNotEquals(a.style, b.style) }
        assertEquals(DjFlightStyle.entries.toSet(), all.mapTo(HashSet()) { it.style })
    }

    @Test
    fun `visits are minutes apart, the first one sooner`() {
        val random = Random(3)
        repeat(100) {
            assertTrue(djVisitWait(true, random) in 20_000L..40_000L)
            assertTrue(djVisitWait(false, random) in 120_000L..300_000L)
        }
    }

    @Test
    fun `a change of record starts and ends at rest`() {
        assertNull(djMove(DJ_MOVE_SECONDS))
        val start = assertNotNull(djMove(0f))
        assertEquals(DjPose().right, start.right)
        val end = assertNotNull(djMove(DJ_MOVE_SECONDS - 0.01f))
        assertTrue((end.right - DjPose().right).getDistance() < 1f)
    }

    @Test
    fun `a tone lights its own bar of the analyser`() {
        val rate = 44_100
        val levels = SpottyFlySpectrum.analyse(DoubleArray(2048) { sin(2 * PI * 1000 * it / rate) * 0.1 }, rate)
        // 1 kHz is a little past halfway from 30 Hz to 18 kHz by pitch.
        assertEquals(13, levels.indices.maxBy { levels[it] })
        assertTrue(levels[2] < 0.01f && levels[22] < 0.01f)
    }
}
