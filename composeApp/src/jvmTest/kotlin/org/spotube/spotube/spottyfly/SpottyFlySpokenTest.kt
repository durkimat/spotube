/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json

class SpottyFlySpokenTest {
    @Test
    fun `one file with chapters inside is split into them`() {
        val parts = spokenParts(
            listOf(Triple("Book", "a", 3_000L)),
            mapOf("a" to listOf(Mark("One", 0, 1_000), Mark("Two", 1_000, 3_000))),
        )
        assertEquals(listOf("One", "Two"), parts.map { it.title })
        assertEquals(0, partAt(parts, 0, 400))
        assertEquals(1, partAt(parts, 0, 1_200))
        assertEquals(-1, partAt(parts, 1, 0))
    }

    @Test
    fun `files without chapters inside are a chapter each`() {
        val parts = spokenParts(listOf(Triple("One", "a", 10L), Triple("Two", "b", 20L)), emptyMap())
        assertEquals(listOf(Part(0, "One", 0, 10), Part(1, "Two", 0, 20)), parts)
    }

    @Test
    fun `the server's chapters are placed in the files they fall in`() {
        val item = Json.parseToJsonElement(
            """{"media":{"tracks":[{"ino":"1","title":"a.mp3","duration":100,"startOffset":0},
            {"ino":"2","title":"b.mp3","duration":100,"startOffset":100}],
            "chapters":[{"title":"One","start":0,"end":60},{"title":"Two","start":60,"end":101},
            {"title":"Three","start":101,"end":200}]}}"""
        )
        val files = parseShelfTracks(item, "x/", "Book")
        assertEquals(listOf(Mark("One", 0, 60_000), Mark("Two", 60_000, 100_000)), files[0].marks)
        // The second of Two that runs over is not a chapter of its own.
        assertEquals(listOf(Mark("Three", 1_000, 100_000)), files[1].marks)
    }

    @Test
    fun `a longer break steps further back, and never past the start`() {
        assertEquals(0, rewindFor(5_000))
        assertEquals(3_000, rewindFor(30_000))
        assertEquals(30_000, rewindFor(3 * 24 * 60 * 60_000L))
        val place = Place("a", "A", 2_000, 100_000, at = 1_000)
        assertEquals(0, rewound(place, true, now = 1_000 + 24 * 60 * 60_000L))
        assertEquals(2_000, rewound(place, false, now = 10_000_000))
        // A place kept before the time was noted is taken as it is.
        assertEquals(2_000, rewound(place.copy(at = 0), true, now = 10_000_000))
    }
}
