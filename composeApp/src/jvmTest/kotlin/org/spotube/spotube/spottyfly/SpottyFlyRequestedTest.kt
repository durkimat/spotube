package org.spotube.spotube.spottyfly

import org.spotube.plugin_interfaces.plugin_apis.metadata.album.MetadataAlbum
import org.spotube.plugin_interfaces.plugin_apis.metadata.album.MetadataAlbumType
import org.spotube.plugin_interfaces.plugin_apis.metadata.artist.MetadataArtist
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SpottyFlyRequestedTest {
    private fun album(id: String, title: String, artist: String) = MetadataAlbum.Detailed(
        releaseDate = null, genres = emptyList(), trackCount = 1, id = id, title = title, description = null,
        thumbnails = emptyList(), albumType = MetadataAlbumType.Album,
        artists = listOf(MetadataArtist.Basic("a", artist, emptyList(), null)), externalUri = null,
    )

    private val held = listOf(
        album("deluxe", "Appetite For Destruction (Deluxe Edition)", "Guns N' Roses"),
        album("plain", "Appetite for Destruction", "Guns N’ Roses"),
        album("other", "Greatest Hits", "Queen"),
    )

    private fun wish(artist: String, album: String) = HolyWish("id", artist, album)

    @Test
    fun anArrivedRequestFindsItsAlbum() {
        assertEquals("plain", spottyFlyArrivedAlbum(wish("Guns N' Roses", "Appetite for Destruction"), held)?.id)
        assertEquals("deluxe", spottyFlyArrivedAlbum(wish("Guns N' Roses", "Appetite for Destruction"), held.take(1))?.id)
    }

    @Test
    fun anotherArtistsAlbumOfTheSameNameIsNotIt() {
        assertNull(spottyFlyArrivedAlbum(wish("Abba", "Greatest Hits"), held))
    }
}
