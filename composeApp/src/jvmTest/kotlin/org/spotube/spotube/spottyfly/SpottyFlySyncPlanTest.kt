package org.spotube.spotube.spottyfly

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpottyFlySyncPlanTest {
    @Test
    fun firstSyncKeepsEverythingFromBothSides() {
        val plan = syncPlan(base = emptyList(), here = listOf("a", "b"), there = listOf("b", "c"))
        assertEquals(SyncPlan(addThere = listOf("a"), addHere = listOf("c")), plan)
    }

    @Test
    fun changesOnEitherSideCarryAcross() {
        val plan = syncPlan(base = listOf("a", "b", "c"), here = listOf("a", "c", "d"), there = listOf("a", "b", "e"))
        assertEquals(listOf("d"), plan.addThere)
        assertEquals(listOf("b"), plan.removeThere)
        assertEquals(listOf("e"), plan.addHere)
        assertEquals(listOf("c"), plan.removeHere)
    }

    @Test
    fun nothingToDoWhenBothMatch() {
        assertTrue(syncPlan(listOf("a"), listOf("a"), listOf("a")).isEmpty)
    }

    @Test
    fun removedOnBothSidesIsLeftAlone() {
        assertTrue(syncPlan(listOf("a", "b"), listOf("a"), listOf("a")).isEmpty)
    }

    @Test
    fun anEmptyAnswerRemovesNothing() {
        assertTrue(syncPlan(listOf("a", "b"), listOf("a", "b"), emptyList()).isEmpty)
    }
}
