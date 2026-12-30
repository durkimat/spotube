package org.spotube.spotube.spottyfly

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class SpottyFlySuggestionsTest {
    @Test
    fun theServiceLeadsUntilToldOtherwise() {
        assertEquals(listOf(RADIO_SERVICE, BRAINZ_ID), radioOrder(null).map { it.id })
        val mine = listOf(SpottyFlySource(BRAINZ_ID, true), SpottyFlySource("gone", true), SpottyFlySource(RADIO_SERVICE, false))
        assertEquals(listOf(SpottyFlySource(BRAINZ_ID, true), SpottyFlySource(RADIO_SERVICE, false)), radioOrder(mine))
    }

    @Test
    fun theNextSourceIsAskedOnlyWhenThereIsTooLittle() = runTest {
        var asked = 0
        val many: suspend () -> List<Int> = { asked++; listOf(1, 2, 3, 4, 5) }
        val few: suspend () -> List<Int> = { asked++; listOf(9) }
        assertEquals(listOf(1, 2, 3, 4, 5), untilEnough(listOf(many, few)))
        assertEquals(1, asked)
        assertEquals(listOf(9, 1, 2, 3, 4, 5), untilEnough(listOf(few, many)))
    }
}
