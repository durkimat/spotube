/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.spotube.core.audioplayer.QueueEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SpottyFlyLyricsSubjectTest {
    private fun song(name: String, artists: List<String>, url: String = "content://media/1", art: String? = null) =
        QueueEntry.LocalTrack(name = name, artists = artists, duration = 200_000, album = "Somewhere", url = url, art = art)

    @Test
    fun aPhoneSongIsAskedAboutByItsTags() {
        val track = spottyFlyLyricsTrack(song("Title", listOf("Artist")))!!
        assertEquals("Title", track.title)
        assertEquals(listOf("Artist"), track.artists.map { it.name })
        assertNull(track.album)
    }

    @Test
    fun anUntaggedFileNameGivesTheArtist() {
        val track = spottyFlyLyricsTrack(song("Some Band - Some Song", emptyList()))!!
        assertEquals("Some Song", track.title)
        assertEquals("Some Band", track.artists.single().name)
    }

    @Test
    fun radioPodcastsAndNamelessFilesAreLeftAlone() {
        assertNull(spottyFlyLyricsTrack(song("Station", listOf("BBC"), url = "https://example.test/live")))
        assertNull(spottyFlyLyricsTrack(song("Episode", listOf("Show"), url = "file:///e.mp3", art = "https://example.test/a.png")))
        assertNull(spottyFlyLyricsTrack(song("recording_0001", emptyList())))
    }
}
