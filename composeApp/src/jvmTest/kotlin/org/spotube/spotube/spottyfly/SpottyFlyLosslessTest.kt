/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.SYSTEM
import org.spotube.plugin_interfaces.plugin_apis.audio.AudioStream

private val flac = AudioStream.Lossless(url = "", codec = "flac", container = "flac", sampleRate = 44_100, channels = 2)
private fun mp3(kbps: Int) = AudioStream.Lossy(url = "", codec = "mp3", bitrate = kbps * 1_000, container = "mp3")

private class Converter(var lossless: Boolean = true, var broken: Boolean = false) : SpottyFlyConverter {
    override fun isLossless(location: String) = lossless
    override fun cover(location: String): ByteArray? = null
    override suspend fun toAac(input: String, output: String, bitrate: Int) {
        if (broken) error("no")
        FileSystem.SYSTEM.write(output.toPath()) { writeUtf8("small") }
    }
}

class SpottyFlyLosslessTest {
    private val dir = (FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "spottyfly-lossless-${kotlin.random.Random.nextLong()}")
        .also { FileSystem.SYSTEM.createDirectories(it) }
    private val converter = Converter()
    private var level = SpottyFlyLevel.High
    private var choice = SpottyFlyLossless.Convert
    private val shrink = SpottyFlyShrink(converter, { level }, { choice })

    private fun staged() = (dir / "x_staged.flac").also { FileSystem.SYSTEM.write(it) { writeUtf8("big") } }

    @Test
    fun aLosslessFileIsConverted() = runTest {
        val from = staged()
        val made = shrink.apply(from)
        assertTrue(made.converted)
        assertEquals(320_000, made.bitrate)
        assertEquals("x_staged_small.m4a", made.file.name)
        assertFalse(FileSystem.SYSTEM.exists(from))
    }

    @Test
    fun itStaysAsItIsWhenWantedOrWhenItCannotBeDone() = runTest {
        choice = SpottyFlyLossless.Keep
        assertFalse(shrink.apply(staged()).converted)
        choice = SpottyFlyLossless.Convert
        level = SpottyFlyLevel.Lossless
        assertFalse(shrink.apply(staged()).converted)
        level = SpottyFlyLevel.High
        converter.lossless = false
        assertFalse(shrink.apply(staged()).converted)
        converter.lossless = true
        converter.broken = true
        val from = staged()
        assertEquals(from, shrink.apply(from).file)
        assertTrue(FileSystem.SYSTEM.exists(from))
    }

    @Test
    fun anUnwantedFileIsRefused() = runTest {
        choice = SpottyFlyLossless.Skip
        assertFailsWith<SpottyFlyUnwanted> { shrink.apply(staged()) }
    }

    @Test
    fun theRuleDecidesWhereALosslessCopyStands() {
        val high = SpottyFlyLevel.High
        // A ready copy of the right size is taken before one to be converted.
        val both = spottyFlyPick(listOf(flac, mp3(320)), high, lossless = SpottyFlyLossless.Convert)!!
        assertEquals("mp3", both.first.container)
        assertEquals(0, spottyFlyPick(listOf(flac, mp3(128)), high, lossless = SpottyFlyLossless.Convert)!!.second.tier)
        assertEquals("flac", spottyFlyPick(listOf(flac, mp3(128)), high, lossless = SpottyFlyLossless.Convert)!!.first.container)
        assertEquals("mp3", spottyFlyPick(listOf(flac, mp3(128)), high, lossless = SpottyFlyLossless.Keep)!!.first.container)
        assertNull(spottyFlyPick(listOf(flac), high, lossless = SpottyFlyLossless.Skip))
        assertEquals("flac", spottyFlyPick(listOf(flac), SpottyFlyLevel.Lossless, lossless = SpottyFlyLossless.Skip)!!.first.container)
        val owned = SpottyFlyCopy(HOLYARRS_ID, null, "flac")
        assertEquals(0, spottyFlyOwnRank(owned, high, SpottyFlyLossless.Convert).tier)
        assertEquals(2, spottyFlyOwnRank(owned, high, SpottyFlyLossless.Keep).tier)
        // Listening is not touched by the download rules.
        assertEquals(0, spottyFlyOwnRank(owned, high).tier)
    }

    @Test
    fun spaceRunsOutAtTheLimitOrWithAGigabyteLeft() = runTest {
        var limit = 0L
        var used = 3L shl 30
        var free = 50L shl 30
        val space = SpottyFlySpace({ limit }, { used }, { free })
        assertNull(space.check())
        limit = 5L shl 30
        assertNull(space.check())
        used = 5L shl 30
        assertEquals(SpottyFlyFull.Limit, space.check())
        limit = 0
        free = 500_000_000
        assertEquals(SpottyFlyFull.Phone, space.check())
    }

    @Test
    fun halvingTheRateKeepsTheMusicAndDropsWhatCannotBeHeld() {
        fun level(tone: Double): Double {
            val rate = 96_000
            val bytes = ByteArray(rate * 2)
            for (i in 0 until rate) {
                val value = (10_000 * sin(2 * PI * tone * i / rate)).toInt()
                bytes[2 * i] = value.toByte()
                bytes[2 * i + 1] = (value shr 8).toByte()
            }
            val out = SpottyFlyDecimator(2, 1)
            // In two pieces, as it arrives.
            val half = out.feed(bytes.copyOfRange(0, 50_002)) + out.feed(bytes.copyOfRange(50_002, bytes.size))
            assertTrue(abs(half.size / 2 - rate / 2) <= 1)
            return (200 until half.size / 2 - 200).maxOf {
                abs(((half[2 * it + 1].toInt() shl 8) or (half[2 * it].toInt() and 0xFF)).toDouble())
            }
        }
        assertTrue(level(1_000.0) in 9_500.0..10_500.0)
        assertTrue(level(40_000.0) < 100)
        assertEquals(1, spottyFlyDecimation(44_100))
        assertEquals(2, spottyFlyDecimation(88_200))
        assertEquals(4, spottyFlyDecimation(192_000))
    }
}
