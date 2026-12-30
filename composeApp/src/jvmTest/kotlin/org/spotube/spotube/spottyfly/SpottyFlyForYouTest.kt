package org.spotube.spotube.spottyfly

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.spotube.plugin_interfaces.plugin_apis.metadata.artist.MetadataArtist
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack

class SpottyFlyForYouTest {
    @Test
    fun newestOfEachKind() {
        val body = """{"playlists":[
          {"playlist":{"title":"Weekly Jams for sam, week of 2026-12-14","date":"2026-12-14","identifier":"https://listenbrainz.org/playlist/old"}},
          {"playlist":{"title":"Weekly Jams for sam, week of 2026-12-21","date":"2026-12-21","identifier":"https://listenbrainz.org/playlist/new"}},
          {"playlist":{"title":"Weekly Exploration for sam, week of 2026-12-21","date":"2026-12-20","identifier":"https://listenbrainz.org/playlist/explore/"}}
        ]}"""
        assertEquals(listOf("Weekly Jams" to "new", "Weekly Exploration" to "explore"), parseMadeFor(body))
    }

    @Test
    fun songsAreReadByName() {
        assertEquals(
            listOf(Wanted("Song", "Band")),
            parsePlaylist("""{"playlist":{"track":[{"title":"Song","creator":"Band"},{"title":"","creator":"x"}]}}"""),
        )
        assertEquals(
            listOf(Wanted("Song", "Band")),
            parseTopRecordings("""{"payload":{"recordings":[{"track_name":"Song","artist_name":"Band","listen_count":3}]}}"""),
        )
    }

    private fun song(title: String, vararg artists: String) = MetadataTrack(
        id = title, title = title, durationMs = 1, trackNumber = null, discNumber = null,
        artists = artists.map { MetadataArtist.Basic(id = it, name = it, thumbnails = emptyList(), externalUri = "") },
        album = null, thumbnails = null, explicit = null, popularity = null, isrcCode = null, externalUri = null,
    )

    @Test
    fun aSongIsMatchedByTitleAndArtist() {
        val found = listOf(song("Heroes", "Somebody Else"), song("Heroes - 2017 Remaster", "David Bowie"))
        assertEquals("Heroes - 2017 Remaster", matchSong(Wanted("Heroes", "David Bowie"), found)?.title)
        assertNull(matchSong(Wanted("Changes", "David Bowie"), found))
        val pair = listOf(song("Under Pressure", "Queen", "David Bowie"))
        assertEquals("Under Pressure", matchSong(Wanted("Under Pressure", "Queen & David Bowie"), pair)?.title)
    }

    @Test
    fun theBundledPluginsSignInGivesNameAndServer() {
        val saved = """{"token":"x","username":"sam","lbUrl":"https://api.listenbrainz.org/1","mbUrl":"y"}"""
        assertEquals(Listener("sam", "https://api.listenbrainz.org"), parseListener(saved))
        assertNull(parseListener("""{"token":"x"}"""))
        assertNull(parseListener("not json"))
    }
}
