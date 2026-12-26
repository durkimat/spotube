/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpottyFlyCopyDetailsTest {
    @Test
    fun aFilesBitRateComesFromItsSizeAndTheSongsLength() {
        val copy = spottyFlyFileCopy("audio/webm", 3_200_000, 200_000)
        assertEquals(128, copy.kbps)
        assertEquals("opus", copy.codec)
    }

    @Test
    fun flacIsLossless() {
        assertTrue(spottyFlyFileCopy("audio/flac", 25_000_000, 200_000).lossless)
    }

    @Test
    fun noCodecIsClaimedForAnOversizedMp4() {
        val copy = spottyFlyFileCopy("audio/mp4", 22_000_000, 200_000)
        assertNull(copy.codec)
        assertEquals(880, copy.kbps)
    }
}
