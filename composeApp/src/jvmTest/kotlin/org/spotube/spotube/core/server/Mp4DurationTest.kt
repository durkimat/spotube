/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.core.server

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Mp4DurationTest {
    private fun ints(vararg values: Int) = ByteArray(values.size * 4) { (values[it / 4] shr (24 - 8 * (it % 4))).toByte() }
    private fun box(type: String, vararg content: ByteArray): ByteArray {
        val body = content.fold(ByteArray(0)) { all, part -> all + part }
        return ints(body.size + 8) + type.encodeToByteArray() + body
    }

    /** Three pieces of ten seconds, under a header that says [seconds]. Sound is counted in thousandths. */
    private fun song(seconds: Int): ByteArray {
        val header = box(
            "moov",
            box("mvhd", ints(0, 0, 0, 1000, seconds * 1000)),
            box(
                "trak",
                box("tkhd", ints(0, 0, 0, 1, 0, seconds * 1000)),
                box("mdia", box("mdhd", ints(0, 0, 0, 1000, seconds * 1000))),
            ),
            box("mvex", box("trex", ints(0, 1, 1, 100, 0, 0))),
        )
        val pieces = (0..2).map {
            box(
                "moof",
                box("traf", box("tfhd", ints(0, 1)), box("tfdt", ints(0, it * 10_000)), box("trun", ints(0, 100))),
            ) + box("mdat", ByteArray(16))
        }
        return box("ftyp", ints(1, 2)) + header + pieces.fold(ByteArray(0)) { all, piece -> all + piece }
    }

    @Test
    fun givesTheWholeLengthInPlaceOfTheFirstPieces() {
        val bytes = song(10)
        assertTrue(mendMp4Duration(bytes))
        assertContentEquals(song(30), bytes)
    }

    @Test
    fun leavesARightLengthAndOtherFilesAlone() {
        assertFalse(mendMp4Duration(song(30)))
        assertFalse(mendMp4Duration("ID3 not an mp4 at all".encodeToByteArray()))
        val cut = song(10).copyOf(60)
        assertFalse(mendMp4Duration(cut))
        assertEquals(60, cut.size)
    }
}
