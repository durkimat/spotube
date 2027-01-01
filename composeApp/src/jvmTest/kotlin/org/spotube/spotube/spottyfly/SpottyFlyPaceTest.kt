package org.spotube.spotube.spottyfly

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpottyFlyPaceTest {
    private fun style(speed: Float = 1f, swing: List<Float> = listOf(1f), names: List<String> = emptyList()) =
        SpottyFlyVoiceStyle("GB", 0, 1f, speed, swing, drifts = false, names = names)

    @Test
    fun noSentenceRunsAway() {
        val rates = spokenPhrases("One. Two. Three.", style(1.4f, listOf(1f, 1.4f, 0.2f))).map { it.rate }
        assertTrue(rates.all { it in 0.75f..1.08f }, rates.toString())
    }

    @Test
    fun namesAndSpelledWordsAreSlowerAndGivenRoom() {
        val said = spokenPhrases(
            "Hello there! Next, Passenger. It's M, E, E, E! HELLOOOO. Bye.", style(names = listOf("passenger")),
        )
        assertEquals(5, said.size)
        assertEquals(1f, said[0].rate)
        assertTrue(said[1].rate < 1f && said[1].pauseMs > said[0].pauseMs)
        assertTrue(said[2].rate < said[1].rate && said[3].rate < 1f)
        assertEquals(0L, said[4].pauseMs)
    }
}
