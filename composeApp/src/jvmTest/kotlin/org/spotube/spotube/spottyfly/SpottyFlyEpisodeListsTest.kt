package org.spotube.spotube.spottyfly

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import okio.FileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpottyFlyEpisodeListsTest {
    private fun episode(n: Int, season: Int = 0, date: String = "", title: String = "E$n", about: String = "") =
        Episode(title, "https://example.org/$n.mp3", 60, date, season = season, about = about)

    @Test
    fun aFeedSaysWhatAnEpisodeIs() {
        val xml = """<rss><channel><item><title>One</title>
            <description><![CDATA[<p>With <b>Jo &amp; Sam</b>.</p><ul><li>Cake</li></ul>]]></description>
            <itunes:season>86</itunes:season><itunes:episode>3</itunes:episode>
            <enclosure url="https://example.org/1.mp3" length="5000000" type="audio/mpeg"/></item>
            <item><title>Two</title><itunes:summary>&lt;p&gt;Plain&amp;nbsp;words&lt;/p&gt;</itunes:summary>
            <enclosure length="1" url="https://example.org/2.mp3"/></item></channel></rss>"""
        val (one, two) = parseFeed(xml, 10)
        assertEquals("With Jo & Sam.\n• Cake", one.about.replace("\n\n", "\n"))
        assertEquals(listOf(86, 3), listOf(one.season, one.number))
        assertEquals(5_000_000, one.bytes)
        assertEquals("Plain words", two.about)
        // A token length is no size.
        assertEquals(0, two.bytes)
    }

    @Test
    fun seriesAreInOrderWithExtrasLast() {
        val list = listOf(episode(1), episode(2, 2), episode(3, 2), episode(4, 1))
        assertEquals(listOf(2, 1, 0), groupEpisodes(list, false).map { it.season })
        assertEquals(listOf(1, 2, 0), groupEpisodes(list.reversed(), true).map { it.season })
    }

    @Test
    fun aLongListWithoutSeriesGoesUnderYears() {
        val list = (1..30).map { episode(it, date = "${it % 28 + 1} Jan ${if (it <= 10) 2026 else 2025}") }
        assertEquals(listOf("2026", "2025"), groupEpisodes(list, false).map { it.year })
        assertEquals(1, groupEpisodes(list.take(15), false).size)
        assertEquals(20261225, dateKey("25 Dec 2026"))
        assertEquals(0, dateKey("soon"))
    }

    @Test
    fun searchingLooksAtTheNameAndWhatIsSaid() {
        val one = episode(1, title = "The Cake Round", about = "With Sam.")
        assertTrue(matches(one, "cake sam"))
        assertTrue(!matches(one, "cake jo"))
    }

    @Test
    fun aLongArchiveIsQueuedInPart() {
        assertEquals(0 until 20, queueWindow(20, 19))
        assertEquals(0 until 500, queueWindow(2_000, 0))
        assertEquals(900 until 1400, queueWindow(2_000, 1_000))
        assertEquals(1500 until 2000, queueWindow(2_000, 1_999))
    }

    @Test
    fun withNoRoomNothingWaits() {
        val folder = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "sf-episodes-${kotlin.random.Random.nextLong()}"
        val saving = SpottyFlyEpisodes(
            HttpClient(MockEngine { respond("sound") }), folder, CoroutineScope(Dispatchers.Unconfined), room = { false },
        )
        saving.keepAll(Origin(false, "feed", "Show", ""), listOf(episode(1) to 0, episode(2) to 1))
        assertEquals(emptyMap(), saving.fetching.value)
        assertEquals(0, saving.bytes())
    }
}
