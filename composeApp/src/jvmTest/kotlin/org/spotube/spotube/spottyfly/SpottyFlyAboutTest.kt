/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SpottyFlyAboutTest {
    private val search = Json.parseToJsonElement(
        """{"query":{"pages":{
          "1":{"index":2,"title":"Muse (band)","extract":"Muse are an English rock band."},
          "2":{"index":1,"title":"Muse","extract":"The Muses are goddesses of inspiration."},
          "3":{"index":3,"title":"Starlight (Muse song)","extract":"\"Starlight\" is a song by the English rock band Muse."}
        }}}"""
    )

    @Test
    fun onlyAMatchingMusicArticleIsUsed() {
        assertEquals("Muse are an English rock band.", spottyFlyArtistArticle(search, "Muse"))
        assertNull(spottyFlyArtistArticle(search, "Mused"))
        assertEquals(
            "\"Starlight\" is a song by the English rock band Muse.",
            spottyFlySongArticle(search, "Starlight - Remastered 2012", "Muse"),
        )
        assertNull(spottyFlySongArticle(search, "Starlight", "Taylor Swift"))
    }

    @Test
    fun titlesLoseTheirDecorations() {
        assertEquals("Song", spottyFlyPlainTitle("Song (feat. Someone) - 2011 Remaster"))
        assertEquals("Live and Let Die", spottyFlyPlainTitle("Live and Let Die"))
    }

    @Test
    fun creditsListWritersSamplesAndPlayers() {
        val recording = Json.parseToJsonElement(
            """{"relations":[
              {"type":"producer","artist":{"name":"Pat"}},
              {"type":"instrument","attributes":["bass guitar"],"artist":{"name":"Sam"}},
              {"type":"samples material","direction":"forward","recording":{"title":"Old Tune"}},
              {"type":"performance","attributes":["cover"],"work":{"title":"The Work","relations":[
                {"type":"composer","artist":{"name":"Alex"}}]}}
            ]}"""
        )
        assertEquals(
            listOf("Cover of" to "The Work", "Composer" to "Alex", "Producer" to "Pat", "Bass guitar" to "Sam", "Samples" to "Old Tune"),
            spottyFlyCredits(recording).map { it.role to it.names.joinToString() },
        )
    }

    @Test
    fun countsAreGrouped() {
        assertEquals("1,234,567", spottyFlyCount(1234567))
        assertEquals("999", spottyFlyCount(999))
    }
}
