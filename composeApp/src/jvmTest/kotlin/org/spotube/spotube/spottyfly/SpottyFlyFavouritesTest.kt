package org.spotube.spotube.spottyfly

import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path.Companion.toPath
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SpottyFlyFavouritesTest {
    private fun song(id: String) = MetadataTrack(id, "Song $id", 1000, 1, 1, emptyList(), null, null, false, null, null, null)

    @Test
    fun startsEmptyAndKeepsWhatIsAdded() = runTest {
        val dir = Files.createTempDirectory("fav").toString().toPath()
        try {
            val first = SpottyFlyFavourites(dir)
            assertTrue(first.isNew)
            assertTrue(first.tracks.value.isEmpty())
            first.add(listOf(song("a")))
            first.add(listOf(song("b"), song("a")))
            assertEquals(listOf("b", "a"), first.tracks.value.map { it.id })
            val again = SpottyFlyFavourites(dir)
            assertFalse(again.isNew)
            again.remove(listOf("b"))
            assertEquals(listOf("a"), SpottyFlyFavourites(dir).tracks.value.map { it.id })
        } finally {
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }
}
