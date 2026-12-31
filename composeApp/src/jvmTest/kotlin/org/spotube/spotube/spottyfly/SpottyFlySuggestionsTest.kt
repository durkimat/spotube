package org.spotube.spotube.spottyfly

import kotlinx.coroutines.test.runTest
import org.spotube.plugin_interfaces.plugin_apis.metadata.artist.MetadataArtist
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import kotlin.test.Test
import kotlin.test.assertEquals

class SpottyFlySuggestionsTest {
    private fun song(id: String, artist: String) = MetadataTrack(
        id = id, title = id, durationMs = 1000, trackNumber = null, discNumber = null,
        artists = listOf(MetadataArtist.Basic(artist, artist, emptyList(), null)),
        album = null, thumbnails = emptyList(), explicit = null, popularity = null, isrcCode = null, externalUri = null,
    )

    @Test
    fun theServiceLeadsUntilToldOtherwise() {
        assertEquals(listOf(RADIO_SERVICE, BRAINZ_ID), radioOrder(null).map { it.id })
        val mine = listOf(SpottyFlySource(BRAINZ_ID, true), SpottyFlySource("gone", true), SpottyFlySource(RADIO_SERVICE, false))
        assertEquals(listOf(SpottyFlySource(BRAINZ_ID, true), SpottyFlySource(RADIO_SERVICE, false)), radioOrder(mine))
    }

    @Test
    fun theNextSourceIsAskedOnlyWhenThereIsTooLittle() = runTest {
        var asked = 0
        val many: suspend () -> List<Int> = { asked++; listOf(1, 2, 3, 4, 5) }
        val few: suspend () -> List<Int> = { asked++; listOf(9) }
        assertEquals(listOf(1, 2, 3, 4, 5), untilEnough(listOf(many, few)))
        assertEquals(1, asked)
        assertEquals(listOf(9, 1, 2, 3, 4, 5), untilEnough(listOf(few, many)))
    }

    @Test
    fun aRadioHasOnlyAFewByTheSameArtist() {
        val seed = song("0", "Crowded House")
        val found = listOf(seed) + (1..8).map { song("$it", "crowded house") } + song("9", "Split Enz")
        assertEquals(listOf("1", "2", "9"), variedRadio(found, seed, most = 2).map { it.id })
    }
}
