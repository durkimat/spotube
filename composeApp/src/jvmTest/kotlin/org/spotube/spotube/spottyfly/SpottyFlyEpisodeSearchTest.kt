/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toOkioPath
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val APPLE_EPISODES = """{"results":[
  {"collectionName":"Show A","feedUrl":"https://example.org/a.xml","episodeUrl":"https://cdn.example.org/1.mp3?from=apple",
   "trackName":"A chat","trackTimeMillis":1800000,"releaseDate":"2026-12-05T06:00:00Z","description":"With Joe Lycett about gardens."},
  {"collectionName":"Show B","feedUrl":"https://example.org/b.xml","episodeUrl":"https://cdn.example.org/2.mp3",
   "trackName":"Joe Lycett returns","description":"Again."},
  {"collectionName":"No file","feedUrl":"https://example.org/c.xml","trackName":"Lycett"}
]}"""

private const val INDEX_EPISODES = """{"items":[
  {"feedTitle":"Show A","feedUrl":"http://example.org/a","enclosureUrl":"https://cdn.example.org/1.mp3","title":"A chat"},
  {"feedTitle":"Show D","feedUrl":"https://example.org/d.xml","feedAuthor":"Dee","enclosureUrl":"https://cdn.example.org/4.mp3",
   "title":"Episode four","description":"<p>Guest: Lycett</p>","datePublished":1780000000,"duration":60,"season":2,"episode":3}
]}"""

class SpottyFlyEpisodeSearchTest {
    private fun dir() = Files.createTempDirectory("sf-episodes").toOkioPath()

    @Test
    fun bothDirectoriesAnswersAreRead() {
        val apple = parseAppleEpisodes(APPLE_EPISODES)
        assertEquals(listOf("A chat", "Joe Lycett returns"), apple.map { it.episode.title })
        assertEquals("05 Dec 2026", apple[0].episode.date)
        assertEquals(1800, apple[0].episode.seconds)
        // Apple names no author, so the podcast's name stands in.
        assertEquals("Show A", apple[0].show.author)

        val index = parseIndexEpisodes(INDEX_EPISODES)
        assertEquals("Dee", index[1].show.author)
        assertEquals("Guest: Lycett", index[1].episode.about)
        assertEquals("28 May 2026", index[1].episode.date)
        assertEquals(2 to 3, index[1].episode.season to index[1].episode.number)
        assertEquals(emptyList(), parseIndexEpisodes("not json"))
    }

    @Test
    fun matchesInTheNameComeFirstAndRepeatsGo() {
        val apple = parseAppleEpisodes(APPLE_EPISODES)
        val index = parseIndexEpisodes(INDEX_EPISODES)
        assertEquals(
            listOf("Joe Lycett returns", "A chat", "Episode four"),
            rankFinds("lycett", emptyList(), listOf(apple, index)).map { it.episode.title },
        )
        // What is on the phone stands for the same one found in a directory.
        val own = listOf(index[0])
        val ranked = rankFinds("lycett", own, listOf(apple))
        assertEquals(1, ranked.count { it.episode.title == "A chat" })
        assertEquals("http://example.org/a", ranked.first { it.episode.title == "A chat" }.show.feed)
    }

    @Test
    fun theWordsAroundAMatchAreShownWhereTheNameDoesNot() {
        val long = "In this one we talk for a very long while about many things, and then Joe Lycett arrives to " +
            "discuss his garden, the council and a great many other matters at considerable length."
        val shown = snippet(Episode("A chat", "u", 0, about = long), "lycett")
        assertTrue(shown.startsWith("…") && shown.endsWith("…") && "Lycett" in shown, shown)
        assertEquals("", snippet(Episode("Lycett", "u", 0, about = long), "lycett"))
        assertEquals("", snippet(Episode("A chat", "u", 0, about = "Nothing here."), "lycett"))
    }

    @Test
    fun episodesAreAskedOfEveryDirectorySwitchedOn() = runTest {
        val folder = dir()
        val asked = mutableListOf<Url>()
        var appleDown = false
        val client = HttpClient(MockEngine { request ->
            asked += request.url
            when {
                request.url.host == "api.podcastindex.org" -> respond(INDEX_EPISODES)
                appleDown -> respond("", HttpStatusCode.InternalServerError)
                else -> respond(APPLE_EPISODES)
            }
        })
        val index = SpottyFlyPodcastIndex(client, folder / "podcastindex.json")
        val broadcast = SpottyFlyBroadcast(client, folder / "broadcast.json", index = index)
        index.connect("key", "secret")
        asked.clear()

        assertEquals(listOf(2, 2), broadcast.episodesAbout("lycett")?.map { it.size })
        assertEquals("podcastEpisode", asked.single { it.host == "itunes.apple.com" }.parameters["entity"])
        assertEquals("/api/1.0/search/byperson", asked.single { it.host == "api.podcastindex.org" }.encodedPath)

        appleDown = true
        assertEquals(listOf(2), broadcast.episodesAbout("lycett")?.map { it.size })
        broadcast.searchPodcastIndex(false)
        assertNull(broadcast.episodesAbout("lycett"))
    }

    @Test
    fun aPodcastIsDescribedByItsFeedNotItsEpisodes() {
        fun item(date: String, n: Int) = "<item><description>Episode words</description><pubDate>Mon, $date 06:00:00 GMT</pubDate>" +
            "<enclosure url=\"https://example.org/$n.mp3\"/></item>"
        val feed = "<rss><channel><title>T</title><description><![CDATA[<p>All about gardens.</p>]]></description>" +
            item("01 Jan 2026", 1) + item("05 Dec 2026", 2) + "</channel></rss>"
        assertEquals(ShowAbout("All about gardens.", 2, "05 Dec 2026"), parseAbout(feed))
        // Described only after its episodes, or not at all.
        val late = "<rss><channel>" + item("01 Jan 2026", 1) + "<itunes:summary>Late words</itunes:summary></channel></rss>"
        assertEquals("Late words", parseAbout(late).text)
        assertEquals("", parseAbout("<rss><channel>" + item("01 Jan 2026", 1) + "</channel></rss>").text)
    }
}
