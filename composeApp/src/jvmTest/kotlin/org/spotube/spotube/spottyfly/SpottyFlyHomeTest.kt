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

    private val usual = listOf(HOME_TILES, HOME_RECENTS, HOME_FOR_YOU) + HOME_GROUPS

    @Test
    fun sectionsKeepTheListenersOrderAndNewOnesGoBesideTheirNeighbour() {
        assertEquals(usual, homeSections(HomeLayout()))
        val arranged = HomeLayout(order = usual.reversed(), categories = listOf("Jazz"), own = listOf("Mine"))
        val sections = homeSections(arranged)
        assertEquals(usual.reversed(), sections.filter { it in usual })
        assertTrue(sections.containsAll(listOf("cat:Jazz", "own:Mine")))
        // A category that was taken off leaves no trace.
        assertEquals(usual.size, homeSections(HomeLayout(order = listOf("cat:Gone", HOME_TILES))).size)
    }

    @Test
    fun theOneBlockOfSuggestionsBecomesTheGroupsWhereItWas() {
        val old = HomeLayout(
            order = listOf(HOME_SUGGESTIONS, HOME_TILES, HOME_RECENTS, HOME_FOR_YOU), hidden = setOf(HOME_SUGGESTIONS),
        )
        val now = upgraded(old)
        assertEquals(HOME_GROUPS + listOf(HOME_TILES, HOME_RECENTS, HOME_FOR_YOU), homeSections(now))
        assertEquals(HOME_GROUPS.toSet(), now.hidden)
    }

    @Test
    fun rowsAreSortedIntoSectionsByName() {
        fun section(title: String) = usualSection(title)
        listOf("Made For abc123", "Your top mixes", "Mixed for you", "Song mixes", "Your daily discover",
            "Soundtrack your Thursday").forEach { assertEquals(HOME_FOR_YOU, section(it), it) }
        listOf("Featured playlists for you", "Albums for you", "Curated by SoundCloud", "From the community")
            .forEach { assertEquals(HOME_FEATURED, section(it), it) }
        listOf("New releases", "New & Hot", "Artists to watch out for").forEach { assertEquals(HOME_NEW, section(it), it) }
        listOf("Charts", "Top 50", "Trending by genre", "Trending songs for you", "Popular artists")
            .forEach { assertEquals(HOME_CHARTS, section(it), it) }
        listOf("Moods", "Music for any mood", "New Year's Eve", "NYE Party Essentials", "Pop")
            .forEach { assertEquals(HOME_MOODS, section(it), it) }
        listOf("Popular radio", "Recommended Stations", "More like Someone").forEach { assertEquals(HOME_RADIO, section(it), it) }
        listOf("Long listens", "Live performances", "Covers and remixes", "Exclusive Voice Notes", "A Singer")
            .forEach { assertEquals(HOME_OTHER, section(it), it) }
        listOf("Recently played", "Jump back in", "Forgotten favorites").forEach { assertNull(section(it), it) }
        assertEquals(HOME_FEATURED, usualSection("", featured = true))
    }

    @Test
    fun aRowStaysWhereItWasPutThoughItsNameChanges() {
        val store = SpottyFlyHomeStore(dir)
        assertTrue(store.addSection("Mine"))
        assertTrue(!store.addSection("mine "))
        val key = rowKey("a", "More like One")
        store.moveRow(key, ownSection("Mine"), HOME_RADIO)
        store.tickRow(rowKey("a", "Charts"), listOf("Charts"), false)
        val layout = SpottyFlyHomeStore(dir).layout.value
        assertEquals("own:Mine", sectionOfRow(layout, "a", "More like Two"))
        // Another service's row of the same name is its own.
        assertEquals(HOME_RADIO, sectionOfRow(layout, "b", "More like Two"))
        assertTrue(!rowOn(layout, "a", "Charts") && rowOn(layout, "b", "Charts"))
        store.removeSection("Mine")
        assertEquals(HOME_RADIO, sectionOfRow(store.layout.value, "a", "More like Two"))
    }

    @Test
    fun otherIsOffUntilAskedFor() {
        val store = SpottyFlyHomeStore(dir)
        assertTrue(!shows(store.layout.value, HOME_OTHER))
        store.show(HOME_OTHER, true)
        assertTrue(shows(store.layout.value, HOME_OTHER))
        store.show(HOME_OTHER, false)
        assertTrue(!shows(store.layout.value, HOME_OTHER))
    }

    @Test
    fun theLayoutIsSavedAndReadBack() {
        val files = okio.FileSystem.SYSTEM
        val store = SpottyFlyHomeStore(dir, files) { HomeLayout(categories = listOf("Pop"), hiddenRows = setOf("Charts")) }
        store.show(HOME_FOR_YOU, false)
        store.toggleCategory("Rock")
        store.toggleCategory("pop")
        val again = SpottyFlyHomeStore(dir, files).layout.value
        assertEquals(listOf("Rock"), again.categories)
        assertEquals(setOf(HOME_FOR_YOU), again.hidden)
        // One hidden in build 98 stays off, until ticked.
        assertTrue(!rowOn(again, "a", "Charts"))
        store.tickRow(rowKey("a", "Charts"), listOf("Charts"), true)
        assertTrue(rowOn(store.layout.value, "a", "Charts"))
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
