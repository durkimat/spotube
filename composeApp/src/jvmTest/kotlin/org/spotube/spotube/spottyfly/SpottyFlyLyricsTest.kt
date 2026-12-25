package org.spotube.spotube.spottyfly

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class SpottyFlyLyricsTest {
    private val asked = mutableListOf<String>()

    /** Answers are "synced", "plain", "none", "broken" or "hangs", after a source's number. */
    private suspend fun best(vararg sources: String) =
        firstBest(sources.toList(), best = 2, rank = { it: String -> if ("synced" in it) 2 else 1 }) { source ->
            asked += source
            when {
                "none" in source -> null
                "broken" in source -> error("unreachable")
                "hangs" in source -> { delay(60_000); source }
                else -> source
            }
        }

    @Test
    fun stopsAtTheFirstSynced() = runTest {
        assertEquals("1synced", best("1synced", "2synced"))
        assertEquals(listOf("1synced"), asked)
    }

    @Test
    fun laterSyncedBeatsEarlierPlain() = runTest {
        assertEquals("2synced", best("1plain", "2synced"))
    }

    @Test
    fun earlierPlainWinsATie() = runTest {
        assertEquals("1plain", best("1plain", "2plain"))
    }

    @Test
    fun passesOverMissingBrokenAndHanging() = runTest {
        assertEquals("4plain", best("1none", "2broken", "3hangs", "4plain"))
    }

    @Test
    fun failsOnlyWhenNobodyAnswered() = runTest {
        assertNull(best("1none", "2none"))
        assertFailsWith<IllegalStateException> { best("1broken", "2none") }
    }
}
