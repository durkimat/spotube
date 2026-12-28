/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class SpottyFlyLibraryTest {
    @Test
    fun missingIsOnlyOfferedWhenSomethingIs() {
        assertFalse(SpottyFlyWhere.Missing in spottyFlyWheres(SpottyFlyWhat.Albums, false, false))
        assertEquals(SpottyFlyWhere.Missing, spottyFlyWheres(SpottyFlyWhat.Albums, false, true).last())
        assertFalse(SpottyFlyWhere.Missing in spottyFlyWheres(SpottyFlyWhat.Artists, false, true))
    }

    @Test
    fun onlyWhatIsHereIsOfferedWithoutAConnection() {
        assertEquals(
            listOf(SpottyFlyWhere.Downloaded, SpottyFlyWhere.Phone),
            spottyFlyWheres(SpottyFlyWhat.Songs, offline = true, missing = false),
        )
    }

    @Test
    fun holyArrsIsOnlyOfferedOnceItIsSetUp() {
        assertFalse(SpottyFlyWhere.HolyArrs in spottyFlyWheres(SpottyFlyWhat.Albums, false, false))
        for (what in listOf(SpottyFlyWhat.Albums, SpottyFlyWhat.Artists, SpottyFlyWhat.Songs)) {
            assertEquals(SpottyFlyWhere.HolyArrs, spottyFlyWheres(what, false, false, holyArrs = true)[2])
        }
        assertFalse(SpottyFlyWhere.HolyArrs in spottyFlyWheres(SpottyFlyWhat.Playlists, false, false, holyArrs = true))
    }

    @Test
    fun aSongStillToComeSaysWhetherItFailed() {
        assertEquals(SpottyFlySongWait.Failed, spottyFlySongWait(null, "No source had it"))
        assertEquals(SpottyFlySongWait.Queued, spottyFlySongWait(null, null))
    }

    @Test
    fun aSongIsMarkedWithWhereItsSoundComesFrom() {
        assertEquals("audio", spottyFlyAudioSource(true, "audio", "other", null))
        // Fetched before that was noted: what last played it.
        assertEquals("other", spottyFlyAudioSource(true, null, "other", "listing"))
        assertEquals("other", spottyFlyAudioSource(false, "audio", "other", null))
        assertEquals("", spottyFlyAudioSource(false, null, null, null))
        // A download with no note: where it is listed says nothing about where the sound came from.
        assertEquals("", spottyFlyAudioSource(true, null, null, "listing"))
        assertEquals("listing", spottyFlyAudioSource(false, null, null, "listing"))
    }
}
