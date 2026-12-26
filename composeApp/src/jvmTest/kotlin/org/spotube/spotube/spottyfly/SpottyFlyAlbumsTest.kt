/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.spotube.core.ui.component.previewTracks
import org.spotube.spotube.modules.library.local.LocalMediaAlbum
import org.spotube.spotube.modules.library.local_tracks.media.LocalMediaTrack
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SpottyFlyAlbumsTest {
    private val sample = previewTracks().first()
    private val record = sample.album!!.copy(id = "record", title = "Record", trackCount = 3)
    private val songs = List(3) { sample.copy(id = "song$it", title = "Song $it", album = record) }

    private fun list(kind: SpottyFlyListKind, id: String, held: Int = 3) =
        SpottyFlyMarkedList(SpottyFlyListId(kind, id), songs.take(held), title = "Mine")

    private fun files(album: String, vararg names: String) = LocalMediaAlbum(
        album.lowercase(), album,
        names.map { LocalMediaTrack("/$album/$it", it, listOf(sample.artists.first().name), 1_000, album) },
        null,
    )

    @Test
    fun aPlaylistIsAnAlbumOnlyWhenItHoldsAllOfOne() {
        assertEquals("record", spottyFlyWholeAlbum(songs)?.id)
        assertNull(spottyFlyWholeAlbum(songs.take(2)))
        assertNull(spottyFlyWholeAlbum(songs.take(2) + sample.copy(id = "other")))
    }

    @Test
    fun downloadedAlbumsShowAndOrdinaryPlaylistsDoNot() {
        val albums = spottyFlyDownloadedAlbums(
            listOf(list(SpottyFlyListKind.Album, "a", held = 1), list(SpottyFlyListKind.Playlist, "p", held = 2))
        )
        assertEquals(listOf("a"), albums.map { it.id })
        assertEquals(listOf("record"), spottyFlyDownloadedAlbums(listOf(list(SpottyFlyListKind.Playlist, "p"))).map { it.id })
    }

    @Test
    fun downloadsAndLoneSongsMakeNoPhoneAlbum() {
        val albums = listOf(files("Record", "Song 0", "Song 1"), files("Single", "Alone"), files("Ripped", "One", "Two"))
        assertEquals(listOf("Ripped"), spottyFlyPhoneAlbums(albums, songs).map { it.name })
    }
}
