package org.spotube.spotube.spottyfly

import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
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
    fun onlySecureStationsOnce() {
        val json = """[{"name":" A ","url":"http://a.test","url_resolved":"https://a.test/s","countrycode":"GB","codec":"MP3","bitrate":128},
            {"name":"a","url_resolved":"https://a2.test"},{"name":"B","url_resolved":"http://b.test"}]"""
        val stations = parseStations(json)
        assertEquals(listOf(Station("A", "GB  MP3  128k", "https://a.test/s")), stations)
        assertTrue(parseStations("<html>").isEmpty())
    }

    @Test
    fun chaptersAndBooks() {
        val books = parseBooks("""{"books":[{"id":"449","title":"Treasure Island","totaltime":"7:30:08","authors":[{"first_name":"Robert Louis","last_name":"Stevenson"}]}]}""")
        assertEquals("Robert Louis Stevenson", books.single().author)
        val chapters = parseChapters("""{"books":[{"sections":[{"title":"Chapters 1-2 ","listen_url":"http://www.archive.org/x.mp3","playtime":"1520"}]}]}""")
        assertEquals(Episode("Chapters 1-2", "https://www.archive.org/x.mp3", 1520), chapters.single())
        assertTrue(parseBooks("{}").isEmpty())
    }

    @Test
    fun aToneLightsItsOwnBar() {
        val rate = 44_100
        val levels = SpottyFlySpectrum.analyse(DoubleArray(1024) { sin(2 * PI * 1000 * it / rate) * 0.5 }, rate)
        // 1 kHz is a little past halfway from 50 Hz to 16 kHz by pitch.
        assertEquals(12, levels.indices.maxBy { levels[it] })
        assertTrue(levels[2] < 0.01f && levels[22] < 0.01f)
    }
}
