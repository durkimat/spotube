package org.spotube.spotube.spottyfly

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import okio.Path.Companion.toPath
import org.spotube.plugin_interfaces.plugin_apis.metadata.artist.MetadataArtist
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.audioplayer.QueueCollectionEntry
import org.spotube.spotube.core.audioplayer.QueueEntry

class SpottyFlyHomeTest {
    private val dir = kotlin.io.path.createTempDirectory("home").toString().toPath()
    private val day = 1.days.inWholeMilliseconds

    @Test
    fun sectionsKeepTheListenersOrderAndNewOnesGoBesideTheirNeighbour() {
        assertEquals(listOf(HOME_TILES, HOME_RECENTS, HOME_FOR_YOU, HOME_SUGGESTIONS), homeSections(HomeLayout()))
        val arranged = HomeLayout(order = listOf(HOME_SUGGESTIONS, HOME_TILES, HOME_RECENTS, HOME_FOR_YOU), categories = listOf("Jazz"))
        assertEquals(
            listOf("cat:Jazz", HOME_SUGGESTIONS, HOME_TILES, HOME_RECENTS, HOME_FOR_YOU), homeSections(arranged),
        )
        // A category that was taken off leaves no trace.
        assertEquals(4, homeSections(HomeLayout(order = listOf("cat:Gone", HOME_TILES))).size)
    }

    @Test
    fun theLayoutIsSavedAndReadBack() {
        val files = okio.FileSystem.SYSTEM
        val store = SpottyFlyHomeStore(dir, files) { HomeLayout(categories = listOf("Pop")) }
        store.show(HOME_FOR_YOU, false)
        store.toggleCategory("Rock")
        store.toggleCategory("pop")
        store.showRow("Charts", false)
        val again = SpottyFlyHomeStore(dir, files)
        assertEquals(listOf("Rock"), again.layout.value.categories)
        assertEquals(setOf(HOME_FOR_YOU), again.layout.value.hidden)
        assertEquals(setOf("Charts"), again.layout.value.hiddenRows)
    }

    @Test
    fun aDraggedSectionScrollsOnlyNearTheEdges() {
        fun speed(finger: Float) = edgeScrollSpeed(finger, 0f, 1000f, 100f, 600f)
        assertEquals(0f, speed(500f))
        assertEquals(-600f, speed(0f))
        assertEquals(600f, speed(1200f))
        assertEquals(150f, speed(950f))
        assertEquals(0f, edgeScrollSpeed(0f, 0f, 0f, 100f, 600f))
    }

    @Test
    fun rowsAreTakenInTurnAndVideosLeftOut() {
        assertEquals(listOf(1, 3, 2, 4, 5), inTurn(listOf(listOf(1, 2), listOf(3, 4, 5))))
        assertTrue(isVideoRow("Music videos for you"))
        assertTrue(!isVideoRow("Video game soundtracks".replace("Video", "Videl")))
    }

    @Test
    fun tilesAreEightWithoutRepeats() {
        val tiles = homeTiles("liked", listOf("a", "b"), listOf("b", "c"), listOf("d"), (1..9).map { "l$it" }) { it }
        assertEquals(listOf("liked", "a", "b", "c", "d", "l1", "l2", "l3"), tiles)
    }

    private fun song(id: String, artist: String = "Band") = MetadataTrack(
        id = id, title = id, durationMs = 1, trackNumber = null, discNumber = null,
        artists = listOf(MetadataArtist.Basic(id = artist, name = artist, thumbnails = emptyList(), externalUri = "")),
        album = null, thumbnails = null, explicit = null, popularity = null, isrcCode = null, externalUri = "",
    )

    @Test
    fun theSameGoIsCountedOnceAndTwoGoesMakeAFavourite() {
        val item = Played(PlayedKind.Album, "1", "One")
        var held = chosen(emptyList(), item, 0)
        held = chosen(held, item, 1.minutes.inWholeMilliseconds)
        assertTrue(mostPlayed(held, day).isEmpty())
        held = chosen(held, item, day)
        assertEquals(listOf("Album:1"), mostPlayed(held, day).map { it.key })
        assertTrue(mostPlayed(held, 100 * day).isEmpty())
    }

    @Test
    fun whatIsQueuedIsNotedAsWhatWasChosen() {
        val played = SpottyFlyPlayed(dir, now = { day })
        val choices = SpottyFlyChoices(
            played,
            list = { SpottyFlyItem(SpottyFlyItemKind.Playlist, "p", "Mine") },
            station = { false }, origin = { null },
            launch = { block -> kotlinx.coroutines.runBlocking { block() } },
        )
        val entries = listOf(QueueEntry.StreamingTrack(song("s"), ""))
        choices.queued(entries, 0, null)
        choices.queued(entries, 0, QueueCollectionEntry.Playlist("p"))
        choices.skipNext()
        choices.queued(listOf(QueueEntry.StreamingTrack(song("shuffled"), "")), 0, null)
        assertEquals(listOf("Playlist:p", "Song:s"), played.items.value.map { it.key })
    }

    @Test
    fun mixesAreMadeFromWhatWasHeard() {
        val songs = (1..6).map { song("$it") }
        val plays = songs.flatMap { track -> (1..3).map { Play(at = it * day, song = track.id) } }
        val history = History(songs = songs.associate { it.id to HeardSong(it) }, plays = plays)
        assertEquals(6, notHeardLately(history, 100 * day).size)
        assertTrue(notHeardLately(history, 30 * day).isEmpty())
        assertEquals("Band", favouriteArtists(history, 30 * day).single().artist)
        assertTrue(favouriteArtists(history, 100 * day).isEmpty())
    }

    @Test
    fun whereSomethingCameFromIsKeptAndPassedOn() {
        val files = okio.FileSystem.SYSTEM
        val first = SpottyFlyForeign(dir, files, selected = { "a" }, start = { null })
        first.note(listOf("list"), "b")
        first.noteTracks("list", listOf(song("s", "Singer")))
        val again = SpottyFlyForeign(dir, files, selected = { "a" }, start = { null })
        assertEquals("b", again.sourceOf("Singer"))
        assertNull(again.sourceOf("s"))
    }

    @Test
    fun onlyMyMixesIsCarriedOver() {
        assertTrue(onlyMixes("""{"listener":{"name":"sam"},"hideShared":true}"""))
        assertTrue(!onlyMixes("""{"hideShared":true}"""))
        assertTrue(!onlyMixes(""))
    }
}
