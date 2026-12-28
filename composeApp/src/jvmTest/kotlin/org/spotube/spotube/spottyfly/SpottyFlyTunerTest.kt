package org.spotube.spotube.spottyfly

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.spotube.spotube.core.audioplayer.PlayerState
import org.spotube.spotube.core.audioplayer.QueueEntry
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SpottyFlyTunerTest {
    /** Seconds of sound when released after [releaseAfter] seconds, and the loudest sample. */
    private fun play(releaseAfter: Double): Pair<Double, Int> {
        val sound = TuningSound(Random(1))
        val chunk = ShortArray(TUNING_RATE / 100)
        var chunks = 0
        var loudest = 0
        do {
            if (chunks == (releaseAfter * 100).toInt()) sound.release(600)
            val more = sound.fill(chunk)
            loudest = maxOf(loudest, chunk.maxOf { abs(it.toInt()) })
            chunks++
        } while (more)
        return chunks / 100.0 to loudest
    }

    @Test
    fun theNoiseFadesOutOnceReleasedAndNeverClips() {
        val (seconds, loudest) = play(releaseAfter = 1.1)
        assertTrue(seconds in 1.69..1.72, "lasted $seconds")
        assertTrue(loudest in 3_000 until Short.MAX_VALUE, "peaked at $loudest")
    }

    @Test
    fun theNoiseStopsByItselfIfNothingReleasesIt() {
        assertTrue(play(releaseAfter = 1_000.0).first < 12.1)
    }

    private class Player {
        val state = MutableStateFlow(PlayerState.PLAYING)
        val levels = mutableListOf<Float>()
        val loaded = mutableListOf<String>()
        var sounds = 0
    }

    private fun station(url: String) = QueueEntry.LocalTrack(name = url, artists = emptyList(), duration = 0, album = null, url = url)

    private fun TestScope.tuner(player: Player, enabled: Boolean = true) = SpottyFlyTuner(
        state = player.state,
        duck = { player.levels += it },
        load = { player.loaded += it.url },
        current = { player.loaded.lastOrNull() },
        enabled = { enabled },
        elsewhere = { false },
        scope = this,
        play = { player.sounds++ },
    )

    @Test
    fun theOldStationFadesOutAndTheNewOneFadesIn() = runTest {
        val player = Player()
        tuner(player).tune(station("new"))
        advanceUntilIdle()
        assertEquals(listOf("new"), player.loaded)
        assertEquals(1, player.sounds)
        assertTrue(0f in player.levels)
        assertEquals(1f, player.levels.last())
        // The noise is released at 1.1 s at the soonest, and takes 0.6 s to go.
        assertTrue(currentTime >= 1_800, "took $currentTime")
    }

    @Test
    fun turningTheDialAgainKeepsItDownAndEndsAtFullVolume() = runTest {
        val player = Player()
        val tuner = tuner(player)
        tuner.tune(station("one"))
        advanceTimeBy(700)
        val before = player.levels.size
        tuner.tune(station("two"))
        advanceTimeBy(100)
        assertFalse(player.levels.drop(before).any { it == 1f })
        advanceUntilIdle()
        assertEquals("two", player.loaded.last())
        assertEquals(1f, player.levels.last())
    }

    @Test
    fun switchedOffItOnlyChangesStation() = runTest {
        val player = Player()
        tuner(player, enabled = false).tune(station("new"))
        advanceUntilIdle()
        assertEquals(listOf("new"), player.loaded)
        assertEquals(0, player.sounds)
        assertTrue(player.levels.isEmpty())
    }
}
