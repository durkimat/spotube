package org.spotube.spotube.spottyfly

import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SpottyFlyMatchTest {
    private fun same(title: String, artist: String, found: String, by: String?) =
        namesSong(title, listOf(artist), found, by)

    @Test
    fun aProgrammeAboutTheArtistIsNotTheSong() {
        assertFalse(same("The Station", "Passenger", "Chronique Enjoy Station - Passenger", "Julien56"))
    }

    @Test
    fun anotherSongOrRecordingIsNotTheSong() {
        assertFalse(same("You're Not Sorry", "Taylor Swift", "Illenium X Taylor Swift - You're Not Sorry (Soup Mashup)", "SOUP"))
        assertFalse(same("Yes and Amen", "Chris Tomlin", "Yes and Amen (Live)", "A Church Band"))
        assertFalse(same("Hello", "Adele", "Hello (Karaoke Version) - Adele", "Sing King"))
        assertFalse(same("Let Her Go", "Passenger", "Something Else", "Passenger"))
    }

    @Test
    fun theSongIsKnownHoweverItIsWritten() {
        assertTrue(same("The Station", "Passenger", "The Station", "Passenger"))
        assertTrue(same("The Station", "Passenger", "Passenger - The Station (Official Video)", "PassengerVEVO"))
        assertTrue(same("You’re Not Sorry (Taylor’s Version)", "Taylor Swift", "You're Not Sorry", "Taylor Swift - Topic"))
        assertTrue(same("Halo", "Beyoncé", "Halo", "Beyonce"))
        assertTrue(same("Mrs. Robinson - Remastered", "Simon & Garfunkel", "Mrs Robinson", "Simon and Garfunkel"))
        assertTrue(same("Help!", "The Beatles", "Help", "Beatles"))
        assertTrue(same("Faded Remix", "Someone", "Faded Remix", "Someone"))
    }

    @Test
    fun cachedSongsFromBackupSourcesAreForgottenOnce() = runTest {
        val marker = java.nio.file.Files.createTempDirectory("match").toString().toPath() / "checked"
        val suppliers = mapOf(
            "backup" to SpottyFlyCopy("other", 128), "main" to SpottyFlyCopy("main", 128), "own" to SpottyFlyCopy(null, null),
        )
        val gone = mutableListOf<String>()
        repeat(2) { forgetUncheckedSongs(marker, suppliers, "main", { gone += it }) }
        assertEquals(listOf("backup"), gone)
    }

    @Test
    fun onlyTheArtistsOwnAccountCounts() {
        fun by(uploader: String?, artist: String = "Justin Timberlake") = byTheArtist(listOf(artist), uploader)
        assertTrue(by("Justin Timberlake"))
        assertTrue(by("JustinTimberlakeVEVO"))
        assertTrue(by("Justin Timberlake Official"))
        assertTrue(by("\"Chance The Rapper\"", "Chance the Rapper"))
        assertTrue(by("AURORA", "AURORA, Someone Else"))
        assertFalse(by("Sample Nightcore"))
        assertFalse(by("Justin Timberlake Karaoke"))
        assertFalse(by("coldplay songs", "Coldplay"))
        assertFalse(by(null))
    }
}

