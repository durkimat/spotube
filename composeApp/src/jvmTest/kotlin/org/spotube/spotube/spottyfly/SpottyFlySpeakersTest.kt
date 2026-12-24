package org.spotube.spotube.spottyfly

import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SpottyFlySpeakersTest {
    @Test
    fun understandsAddressesAndSpotifyLinks() {
        assertEquals("http://10.0.0.2:8095", spottyFlyServerUrl(" 10.0.0.2 "))
        assertEquals("http://ha.local:1234", spottyFlyServerUrl("ha.local:1234/"))
        assertEquals("https://music.example", spottyFlyServerUrl("https://music.example/"))
        val id = "4cOdK2wGLETKBW3PvgPWqT"
        assertEquals("spotify://track/$id", spottyFlyDirectUri("https://open.spotify.com/intl-de/track/$id?si=x"))
        assertEquals("spotify://track/$id", spottyFlyDirectUri("spotify:track:$id"))
        assertNull(spottyFlyDirectUri("https://example.com/track/$id"))
    }

    private class Phone(val songs: List<SpottyFlySong>) : SpottyFlyPhonePlayer {
        override val current = MutableStateFlow<Pair<Any?, Boolean>>("a" to true)
        var from = 0
        override fun upcoming() = songs.drop(from)
        override suspend fun pause() {
            current.value = current.value.first to false
        }
    }

    /**
     * Runs against a real Music Assistant when SPOTTYFLY_MA_TOKEN_FILE names a token for the one on
     * this machine, holding "Sim Artist 1 Track 1" to "5". Skipped otherwise.
     */
    @Test
    fun playsOnARealServer() = runBlocking {
        val token = System.getenv("SPOTTYFLY_MA_TOKEN_FILE")?.let { File(it).readText().trim() } ?: return@runBlocking
        val assistant = SpottyFlyMusicAssistant(HttpClient()) { "localhost:8095" to token }
        val songs = (1..3).map { SpottyFlySong("Sim Artist 1 Track $it", listOf("Sim Artist 1"), null) } +
            SpottyFlySong("No Such Song", listOf("Nobody"), "spotify:track:4cOdK2wGLETKBW3PvgPWqT")
        val phone = Phone(songs)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val speakers = SpottyFlySpeakers(assistant, phone, scope, settleMillis = 100)
        suspend fun until(check: (SpottyFlySpeakersState) -> Boolean) = withTimeout(30_000) {
            while (!check(speakers.state.value)) {
                speakers.refresh()
                delay(300)
            }
        }
        try {
            speakers.refresh()
            val speaker = speakers.state.value.speakers.first().id
            speakers.playOn(speaker)
            until { it.activeSpeaker?.playing == true && it.missing == 1 }
            assertEquals(false, phone.current.value.second)
            assertEquals("Sim Artist 1 Track 1 - Sim Artist 1", speakers.state.value.activeSpeaker?.nowPlaying)

            // The phone's play button pauses the speaker.
            phone.current.value = "a" to true
            until { it.activeSpeaker?.playing == false }
            speakers.playPause()
            until { it.activeSpeaker?.playing == true }
            speakers.next()
            until { it.activeSpeaker?.nowPlaying?.startsWith("Sim Artist 1 Track 2") == true }
            speakers.changeVolume(-10)

            // Choosing another song on the phone sends it over.
            phone.from = 2
            phone.current.value = "c" to true
            until { it.activeSpeaker?.nowPlaying?.startsWith("Sim Artist 1 Track 3") == true }

            speakers.backToPhone()
            assertNull(speakers.state.value.active)
            until { s -> s.speakers.first { it.id == speaker }.playing == false }

            val refused = SpottyFlySpeakers(SpottyFlyMusicAssistant(HttpClient()) { "localhost" to "wrong" }, phone, scope)
            refused.refresh()
            assertEquals(SpottyFlySpeakerProblem.Refused, refused.state.value.problem)
            val gone = SpottyFlySpeakers(SpottyFlyMusicAssistant(HttpClient()) { "localhost:1" to token }, phone, scope)
            gone.playOn(speaker)
            assertNull(gone.state.value.active)
            assertEquals(SpottyFlySpeakerProblem.Unreachable, gone.state.value.problem)
        } finally {
            scope.cancel()
        }
    }
}
