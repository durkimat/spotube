package org.spotube.spotube.spottyfly

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SpottyFlyBuzzTest {
    private fun bytes(value: Int, count: Int) = ByteArray(count) { (value shr (8 * it)).toByte() }

    private fun wav(vararg samples: Short, channels: Int = 1): ByteArray {
        val data = samples.fold(ByteArray(0)) { all, one -> all + bytes(one.toInt(), 2) }
        val format = bytes(1, 2) + bytes(channels, 2) + bytes(22_050, 4) + bytes(44_100 * channels, 4) +
            bytes(2 * channels, 2) + bytes(16, 2)
        val body = "WAVE".encodeToByteArray() + "fmt ".encodeToByteArray() + bytes(format.size, 4) + format +
            "data".encodeToByteArray() + bytes(data.size, 4) + data
        return "RIFF".encodeToByteArray() + bytes(body.size, 4) + body
    }

    @Test
    fun readsTheFirstChannel() {
        val sound = readWav(wav(1, -2, 300, -400, channels = 2))!!
        assertEquals(22_050, sound.sampleRate)
        assertContentEquals(shortArrayOf(1, 300), sound.samples)
    }

    @Test
    fun anythingElseIsRefused() {
        assertNull(readWav(ByteArray(0)))
        assertNull(readWav("not a sound file at all".encodeToByteArray()))
    }

    @Test
    fun theWingsDipTheLoudnessAndComeBack() {
        val out = wingbeat(ShortArray(100) { 1_000 }, sampleRate = 100, beats = 1f, depth = 0.5f)
        assertEquals(1_000, out[0])
        assertEquals(500, out[50])
    }
}
