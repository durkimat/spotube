package org.spotube.spotube.spottyfly

import org.spotube.plugin_interfaces.plugin_apis.audio.AudioSource
import org.spotube.plugin_interfaces.plugin_apis.metadata.artist.MetadataArtist
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.server.HlsPlan
import org.spotube.spotube.core.server.hlsPlan
import org.spotube.spotube.core.server.isPlaylistType
import org.spotube.spotube.core.server.trusted
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpottyFlyPlaybackTest {
    private val there = { uri: String -> "https://example.test/$uri" }

    @Test
    fun aPlaylistOfPiecesIsReadInOrder() {
        val text = "#EXTM3U\n#EXT-X-MAP:URI=\"init.mp4\"\n#EXTINF:10,\na.m4s\n#EXTINF:10,\nb.m4s\n#EXT-X-ENDLIST"
        assertEquals(HlsPlan(pieces = listOf("init.mp4", "a.m4s", "b.m4s").map(there)), hlsPlan(text, there))
    }

    @Test
    fun theBestVariantIsTakenAndWhatCannotBeJoinedIsLeft() {
        val master = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=96000\nlow.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=160000\nhigh.m3u8"
        assertEquals(there("high.m3u8"), hlsPlan(master, there)?.variant)
        assertNull(hlsPlan("#EXTM3U\n#EXTINF:10,\nlive.ts", there))
        assertNull(hlsPlan("#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"k\"\n#EXTINF:10,\na.ts\n#EXT-X-ENDLIST", there))
        assertTrue(isPlaylistType("application/vnd.apple.mpegurl"))
        assertFalse(isPlaylistType("audio/mpeg"))
    }

    @Test
    fun oldGuessesAreForgottenAndHandPicksKept() {
        val track = MetadataTrack(
            "1", "Thinking Of You", 246_000, 1, 1,
            listOf(MetadataArtist.Basic("a", "Katy Perry", emptyList(), null)),
            null, null, false, null, null, null,
        )
        fun source(title: String, by: String, confidence: Float) =
            AudioSource.Basic("v", title, by, null, emptyList(), null, confidence)
        assertFalse(trusted(source("Resilient", "Katy Perry", 0.3f), track))
        assertFalse(trusted(source("Thinking Of You", "Pembers", 0.65f), track))
        assertTrue(trusted(source("Thinking Of You (Official)", "Katy Perry", 0.75f), track))
        assertTrue(trusted(source("Anything", "Anyone", 1f), track))
    }
}
