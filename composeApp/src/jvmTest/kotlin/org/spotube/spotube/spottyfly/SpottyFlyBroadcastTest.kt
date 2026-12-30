package org.spotube.spotube.spottyfly

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpottyFlyBroadcastTest {
    @Test
    fun feedGivesPlayableEpisodesOnly() {
        val xml = """<rss><channel><title>Show</title>
            <item><title><![CDATA[One & only]]></title><pubDate>Fri, 25 Dec 2026 06:00:00 +0000</pubDate>
              <enclosure url="https://example.test/1.mp3?a=1&amp;b=2" type="audio/mpeg"/><itunes:duration>1:02:03</itunes:duration></item>
            <item><title>No audio</title></item>
            <item><title>Two &amp; three</title><enclosure type="audio/mpeg" url='https://example.test/2.mp3'/><itunes:duration>90</itunes:duration></item>
        </channel></rss>"""
        val episodes = parseFeed(xml, 10)
        assertEquals(listOf("One & only", "Two & three"), episodes.map { it.title })
        assertEquals("https://example.test/1.mp3?a=1&b=2", episodes[0].url)
        assertEquals(3723, episodes[0].seconds)
        assertEquals("25 Dec 2026", episodes[0].date)
        assertEquals(90, episodes[1].seconds)
        assertEquals(1, parseFeed(xml, 1).size)
    }

    @Test
    fun aFeedAddedByItsAddressDescribesItself() {
        val xml = """<rss><channel><title>A Clue &amp; Co</title><itunes:author>Someone</itunes:author>
            <image><url>https://example.org/small.png</url><title>x</title></image>
            <itunes:image href="https://example.org/art.png"/>
            <item><title>One</title><enclosure url="https://example.org/1.mp3" type="audio/mpeg"/></item></channel></rss>"""
        val show = parseShow(xml, "https://example.org/feed")
        assertEquals(Show("A Clue & Co", "Someone", "https://example.org/feed", "https://example.org/art.png", true), show)
        assertNull(parseShow("<html><title>A web page</title></html>", "https://example.org"))
    }

    @Test
    fun aFeedAddressAsPasted() {
        assertEquals("https://example.org/rss", feedAddress("  example.org/rss "))
        assertEquals("https://example.org/rss", feedAddress("feed://example.org/rss"))
        assertEquals("http://example.org/rss", feedAddress("feed:http://example.org/rss"))
        assertNull(feedAddress("ftp://example.org/rss"))
        assertNull(feedAddress("two words"))
        assertEquals("example.org", feedHost("https://key@example.org/private/abc?token=1"))
    }

    @Test
    fun onlySecureStationsOnce() {
        val json = """[{"name":" A ","url":"http://a.test","url_resolved":"https://a.test/s","countrycode":"GB","codec":"MP3","bitrate":128},
            {"name":"a","url_resolved":"https://a2.test"},{"name":"B","url_resolved":"ftp://b.test"}]"""
        val stations = parseStations(json)
        assertEquals(listOf(Station("A", "GB  MP3  128k", "https://a.test/s")), stations)
        assertTrue(parseStations("<html>").isEmpty())
    }

    @Test
    fun numbersMatchEitherWay() {
        assertEquals(listOf("BBC Radio 2", "BBC Radio two"), numberSpellings("BBC Radio 2"))
        assertEquals(listOf("radio Three", "radio 3"), numberSpellings("radio Three"))
        assertEquals(listOf("jazz"), numberSpellings("jazz"))
        assertEquals(listOf("Radio 1Xtra 100"), numberSpellings("Radio 1Xtra 100"))
    }

    @Test
    fun oneStationForEachNamePreferringSecure() {
        val digits = """[{"name":"Radio 2","url":"http://two.test","clickcount":50},{"name":"Radio 3","url":"http://three.test","clickcount":90}]"""
        val words = """[{"name":"Radio Two","url":"https://two.test","clickcount":5}]"""
        assertEquals(listOf("http://three.test", "https://two.test"), mergeStations(listOf(digits, words)).map { it.url })
    }

    @Test
    fun stationPictureComesFromAnyListingOfIt() {
        val answer = """[{"name":"Radio 2","url":"https://two.test","favicon":""},{"name":"Radio Two","url":"http://two.test","favicon":"http://two.test/icon.png"},{"name":"Other","url":"http://o.test","favicon":"data:image/png;base64,AA"}]"""
        assertEquals(listOf("http://two.test/icon.png", ""), mergeStations(listOf(answer)).map { it.art })
    }

    @Test
    fun chaptersAndBooks() {
        val books = parseArchiveBooks("""{"response":{"docs":[{"identifier":"treasure","title":"Treasure Island","creator":["Robert Louis Stevenson"],"runtime":"7:30:08"}]}}""")
        assertEquals("Robert Louis Stevenson" to "7:30:08", books.single().author to books.single().length)
        // Each word anywhere in the title or author, and nothing typed gets into the query as a command.
        assertEquals("(title:treasure* OR creator:treasure*) AND (title:isl* OR creator:isl*)", archiveWords(" Treasure isl"))
        assertEquals("(title:or* OR creator:or*)", archiveWords("\":) OR *"))
        assertEquals(null, archiveWords(" ?! "))
        val chapters = parseChapters("""{"books":[{"sections":[{"title":"Chapters 1-2 ","listen_url":"http://www.archive.org/x.mp3","playtime":"1520"}]}]}""")
        assertEquals(Episode("Chapters 1-2", "https://www.archive.org/x.mp3", 1520), chapters.single())
        assertTrue(parseArchiveBooks("{}").isEmpty())
    }

    @Test
    fun aStationLikedFromThePlayerIsTheOneInTheList() {
        for (station in listOf(Station("Harbour FM", "GB  MP3", "http://a.test", "https://a.test/icon.png"), Station("City Sound", "", "http://b.test"))) {
            assertEquals(station, stationOf(radioEntry(station)))
        }
    }
}
