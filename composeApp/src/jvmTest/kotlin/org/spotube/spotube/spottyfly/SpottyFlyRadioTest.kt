/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.plugin_interfaces.plugin_apis.metadata.artist.MetadataArtist
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import kotlin.test.Test
import kotlin.test.assertEquals

class SpottyFlyRadioTest {
    private fun song(id: String, artist: String = "a") = MetadataTrack(
        id = id, title = id, durationMs = 1000, trackNumber = null, discNumber = null,
        artists = listOf(MetadataArtist.Basic(artist, artist, emptyList(), null)),
        album = null, thumbnails = emptyList(), explicit = null, popularity = null, isrcCode = null, externalUri = null,
    )

    @Test
    fun `leaves out the song itself, repeats, queued songs and blocked ones`() {
        val picked = spottyFlyRadioPick(
            seed = song("seed"),
            found = listOf(song("seed"), song("1"), song("1"), song("2"), song("3"), song("4", "bad"), song("5"), song("6")),
            queued = setOf("2"),
            blockedTracks = setOf("3"),
            blockedArtists = setOf("bad"),
            length = 2,
        )
        assertEquals(listOf("1", "5"), picked.map { it.id })
    }
}
