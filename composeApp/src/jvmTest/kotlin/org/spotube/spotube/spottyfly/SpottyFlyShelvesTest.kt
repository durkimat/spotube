package org.spotube.spotube.spottyfly

import okio.FileSystem
import org.spotube.spotube.core.audioplayer.QueueCollectionEntry
import kotlin.test.Test
import kotlin.test.assertEquals

class SpottyFlyShelvesTest {
    private val dir = (FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "spottyfly-shelves-${kotlin.random.Random.nextLong()}")
    private fun shelves() = SpottyFlyShelves(dir)
    private fun playlist(id: String, title: String) = SpottyFlyItem(SpottyFlyItemKind.Playlist, id, title)

    private fun arranged(shelves: SpottyFlyShelves) =
        spottyFlyArrange(listOf("c", "a", "b"), shelves.state.value, { "Playlist:$it" }, { it })

    @Test
    fun whatWasPlayedLeadsAndPinsLeadThat() {
        val shelves = shelves()
        assertEquals(listOf("c", "a", "b"), arranged(shelves))
        shelves.describe(playlist("b", "B"))
        shelves.played(QueueCollectionEntry.Playlist("b"))
        assertEquals(listOf("b", "c", "a"), arranged(shelves))
        shelves.togglePin("Playlist:a")
        assertEquals(listOf("a", "b", "c"), arranged(shelves))
        shelves.togglePin("Playlist:a")
        shelves.setSort(SpottyFlySort.Alphabetical)
        assertEquals(listOf("a", "b", "c"), arranged(shelves))
    }

    @Test
    fun aListNeverSeenIsNotListedAsPlayed() {
        val shelves = shelves()
        shelves.played(QueueCollectionEntry.Playlist("unknown"))
        assertEquals(emptyList(), shelves.state.value.recents)
    }

    @Test
    fun foldersMoveAndSurviveARestart() {
        val first = shelves()
        first.file("Playlist:a", "Running")
        first.file("Playlist:b", "Running")
        first.file("Playlist:a", "Cooking")
        assertEquals(listOf(SpottyFlyFolder("Running", listOf("Playlist:b")), SpottyFlyFolder("Cooking", listOf("Playlist:a"))),
            shelves().state.value.folders)
        first.file("Playlist:b", null)
        first.deleteFolder("Cooking")
        assertEquals(listOf(SpottyFlyFolder("Running")), shelves().state.value.folders)
    }
}
