package org.spotube.spotube.spottyfly

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import org.spotube.plugin_interfaces.plugin_apis.metadata.album.MetadataAlbum
import org.spotube.plugin_interfaces.plugin_apis.metadata.album.MetadataAlbumType
import org.spotube.plugin_interfaces.plugin_apis.metadata.artist.MetadataArtist
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack

class SpottyFlyDjTest {
    private fun song(id: String, title: String, by: String = "Band", plays: Int = 0) = DjSong(
        MetadataTrack(
            id, title, 200_000, null, null, listOf(MetadataArtist.Basic(by, by, emptyList(), null)),
            null, null, null, null, null, null,
        ),
        plays = plays,
    )

    @Test
    fun aLineIsNotSaidAgainUntilTheOthersHaveBeen() {
        val lines = DjLines(mapOf("p" to listOf("a", "b", "c", "d")), random = Random(1))
        assertEquals(setOf("a", "b", "c", "d"), List(4) { lines.pick("p")!! }.toSet())
        assertNotNull(lines.pick("p"))
    }

    @Test
    fun aLineWithAGapThatCannotBeFilledIsLeftOut() {
        val lines = DjLines(mapOf("p" to listOf("Here is {artist}", "{count} times")))
        assertEquals("Here is Queen", lines.pick("p", mapOf("artist" to "Queen")))
        assertNull(lines.pick("p"))
    }

    @Test
    fun runsVaryAndDoNotRepeatSongsWhileThereAreOthers() {
        val pool = (1..40).map { song("$it", "Song $it", "Band ${it % 6}", plays = it % 4) }
        val played = mutableSetOf<String>()
        val themes = mutableListOf<DjTheme>()
        repeat(6) {
            val run = djRun(pool, themes.takeLast(6), played, now = 1_000, hour = 12, random = Random(it))!!
            assertTrue(run.songs.size >= 3)
            assertTrue(run.songs.none { song -> song.track.id in played })
            assertTrue(run.theme !in themes || run.theme == DjTheme.Wildcard)
            played += run.songs.map { song -> song.track.id }
            themes += run.theme
        }
    }

    @Test
    fun tooFewSongsMakeNoRun() {
        assertNull(djRun(listOf(song("1", "One"), song("2", "Two")), emptyList(), emptySet(), 0, 0, Random(1)))
    }

    @Test
    fun betweenSongsTheNextOneIsNamedAndNothingUnknownIsLookedBackOn() {
        val lines = DjLines(
            mapOf("next_host" to listOf("Next, {song}!"), "back_shared" to listOf("That was {last}.")),
            random = Random(3),
        )
        val said = List(30) { lines.between(DjCharacter.Host, "Two", "Band", "One", "Band") }
        assertTrue(said.all { it.endsWith("Next, Two!") })
        assertTrue(said.any { it.startsWith("That was One.") })
        assertTrue(List(30) { lines.between(DjCharacter.Host, "Two", "Band", null, null) }.all { it == "Next, Two!" })
    }

    @Test
    fun onlySongsThatCanBePlayedAreKept() = runTest {
        val songs = listOf(song("1", "One"), song("2", "Two"), song("3", "Three"), song("4", "Four"))
        val good = playableOf(songs) {
            when (it.id) {
                "2" -> false
                "3" -> error("source broke")
                "4" -> awaitCancellation()
                else -> true
            }
        }
        assertEquals(listOf("1"), good.map { it.track.id })
    }

    @Test
    fun olderAndLivelierGoByTheSongPlaying() {
        fun dated(id: String, year: Int) = song(id, "Song $id", "Band $id").let {
            it.copy(track = it.track.copy(album = MetadataAlbum.Detailed(
                "$year-01-01", emptyList(), 1, "a$id", "A", null, emptyList(), MetadataAlbumType.Album, emptyList(), null,
            )))
        }
        val pool = listOf(dated("1", 1970), dated("2", 1980), dated("3", 2000), dated("4", 2010), dated("5", 2020))
        val playing = pool[2].track
        val older = moodRun(DjMood.Older, pool, playing, emptySet(), emptyMap(), Random(1))!!
        assertEquals(setOf("1", "2"), older.songs.map { it.track.id }.toSet())
        val newer = moodRun(DjMood.Newer, pool, playing, emptySet(), emptyMap(), Random(1))!!
        assertEquals(setOf("4", "5"), newer.songs.map { it.track.id }.toSet())
        // Half time counts as the same pace: 60 is felt as 120.
        val tempos = mapOf("1" to 60.0, "2" to 150.0, "3" to 100.0, "4" to 90.0, "5" to 80.0)
        val livelier = moodRun(DjMood.Livelier, pool, playing, emptySet(), tempos, Random(1))!!
        assertEquals(setOf("1", "2"), livelier.songs.map { it.track.id }.toSet())
        assertNull(moodRun(DjMood.Chilled, pool, playing, emptySet(), emptyMap(), Random(1)))
    }

    @Test
    fun titlesAreSaidWithoutTheirSmallPrint() {
        assertEquals("Song", spokenTitle("Song (feat. Someone) - Remastered 2011"))
        assertEquals("(Intro)", spokenTitle("(Intro)"))
    }
}
