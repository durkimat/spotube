/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.plugin_interfaces.plugin_apis.metadata.artist.MetadataArtist
import org.spotube.plugin_interfaces.plugin_apis.metadata.search.MetadataSearchResult
import kotlin.test.Test
import kotlin.test.assertEquals

class SpottyFlySearchMergeTest {
    private fun artist(source: String, id: String, name: String) =
        Hit(source, MetadataSearchResult.Artist(MetadataArtist.Basic(id, name, emptyList(), null)))

    @Test
    fun aSecondAnswerIsNotedOnTheFirst() {
        val found = withNew(listOf(artist("a", "1", "Jungle")), listOf(artist("b", "2", "JUNGLE"), artist("b", "3", "Forest")))
        assertEquals(listOf("Jungle", "Forest"), found.map { it.result.name })
        assertEquals(listOf("b"), found[0].also)
        assertEquals(listOf("b"), withNew(found, listOf(artist("b", "2", "Jungle")))[0].also)
    }
}
