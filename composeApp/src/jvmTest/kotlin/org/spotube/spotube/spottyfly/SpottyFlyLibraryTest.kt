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

    @Test
    fun requestsAreShownWithAlbumsOnceThereAreAny() {
        fun wheres(what: SpottyFlyWhat, holyArrs: Boolean = true, requested: Boolean = true) =
            spottyFlyWheres(what, false, false, holyArrs, requested)
        assertEquals(SpottyFlyWhere.Requested, wheres(SpottyFlyWhat.Albums)[3])
        assertFalse(SpottyFlyWhere.Requested in wheres(SpottyFlyWhat.Songs))
        assertFalse(SpottyFlyWhere.Requested in wheres(SpottyFlyWhat.Albums, requested = false))
        assertFalse(SpottyFlyWhere.Requested in wheres(SpottyFlyWhat.Albums, holyArrs = false))
        val stages = listOf(HolyStage.Arrived, HolyStage.Queued, HolyStage.Unmatched, HolyStage.Waiting)
        assertEquals(
            listOf(HolyStage.Unmatched, HolyStage.Waiting, HolyStage.Queued, HolyStage.Arrived),
            spottyFlyRequested(stages.map { HolyWish(it.name, "", "", stage = it) }).map { it.stage },
        )
    }
}
