/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.plugin_interfaces.plugin_apis.metadata.artist.MetadataArtist
import org.spotube.plugin_interfaces.plugin_apis.metadata.playlist.MetadataPlaylist
import org.spotube.plugin_interfaces.plugin_apis.metadata.search.MetadataSearchResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpottyFlySearcherTest {
    private fun artist(source: String, id: String, name: String) =
        Hit(source, MetadataSearchResult.Artist(MetadataArtist.Basic(id, name, emptyList(), null)))

    @Test
    fun laterAnswersGoBelowAndRepeatsAreLeftOut() {
        val first = listOf(artist("a", "1", "Queen"))
        val both = withNew(first, listOf(artist("b", "2", "queen!"), artist("b", "3", "Queens of the Stone Age")))
        assertEquals(listOf("1", "3"), both.map { (it.result as MetadataSearchResult.Artist).data.id })
        assertEquals("a", both.first().source)
    }

    @Test
    fun theBestMatchIsAnArtistOfThatNameBeforeAnythingElse() {
        val found = listOf(artist("a", "1", "Queens of the Stone Age"), artist("a", "2", "Queen"))
        assertEquals("Queen", bestMatch("queen", found)?.result?.name)
        assertEquals("Queens of the Stone Age", bestMatch("stone age", found)?.result?.name)
        assertEquals(null, bestMatch("queen", emptyList()))
    }

    @Test
    fun everyTypedWordMustBeInTheName() {
        assertTrue(nameHas("Queen road trip", "trip queen"))
        assertTrue(!nameHas("Queen road trip", "queen sleep"))
    }
}
