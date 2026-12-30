package org.spotube.spotube.spottyfly

import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.modules.search.matching
import kotlin.test.Test
import kotlin.test.assertEquals
import org.spotube.plugin_interfaces.plugin_apis.metadata.artist.MetadataArtist

class SpottyFlyPhoneSearchTest {
    private fun song(title: String, artist: String) = MetadataTrack(
        id = title, title = title, durationMs = 1, trackNumber = null, discNumber = null,
        artists = listOf(MetadataArtist.Basic(id = artist, name = artist, thumbnails = emptyList(), externalUri = "")),
        album = null, thumbnails = null, explicit = null, popularity = null, isrcCode = null, externalUri = null,
    )

    @Test
    fun everyWordInTheTitleOrArtistAndEachSongOnce() {
        val songs = listOf(song("Heroes", "David Bowie"), song("Heroes", "David Bowie"), song("Changes", "David Bowie"))
        assertEquals(listOf("Heroes"), matching(songs, "bowie HERO").map { it.title })
        assertEquals(emptyList(), matching(songs, "queen"))
        assertEquals(emptyList(), matching(songs, "  "))
    }
}
