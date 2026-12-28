/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import org.spotube.plugin_interfaces.plugin_apis.metadata.artist.MetadataArtist
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.plugin_interfaces.plugin_apis.scrobble.ScrobbleTrack
import org.spotube.spotube.core.audioplayer.QueueEntry
import org.spotube.spotube.core.audioplayer.StreamText

@OptIn(ExperimentalCoroutinesApi::class)
class SpottyFlyHistoryTest {
    private val folder = Files.createTempDirectory("history").toString().toPath()
    private var time = 1_000_000_000_000L

    private fun history() = SpottyFlyHistory(folder, now = { time })

    private fun track(title: String, artist: String = "Them") = MetadataTrack(
        id = title, title = title, durationMs = 200_000, trackNumber = null, discNumber = null,
        artists = listOf(MetadataArtist.Basic(id = artist, name = artist, thumbnails = emptyList(), externalUri = "")),
        album = null, thumbnails = null, explicit = null, popularity = null, isrcCode = null, externalUri = null,
    )

    private fun station(url: String = "http://radio.example/live") =
        QueueEntry.LocalTrack(name = "Harbour FM", artists = listOf("Radio"), album = LIVE_RADIO, url = url, duration = 0)

    @Test
    fun `plays are kept newest first, after a restart too, and for a year`() = runTest {
        val store = history()
        store.add(HeardSong(track("Old")))
        time += 366L * 24 * 60 * 60_000
        store.add(HeardSong(track("New")))
        assertEquals(listOf("New"), history().history.value.plays.map { it.song })
        assertEquals(setOf("New"), history().history.value.songs.keys)
        store.clear()
        assertEquals(History(), history().history.value)
    }

    @Test
    fun `hearing the same again soon after is one hearing, later it is another`() = runTest {
        val store = history()
        val first = store.add(HeardSong(track("A"), "jellyfin"))
        time += 60_000
        assertEquals(first, store.add(HeardSong(track("A"))))
        time += 11 * 60_000
        store.add(HeardSong(track("A")))
        assertEquals(2, store.history.value.plays.size)
        // A hearing that doesn't know its source keeps the known one.
        assertEquals("jellyfin", store.history.value.songs.getValue("A").source)
    }

    @Test
    fun `only songs are heard, and from the radio only a recognised one`() {
        val radio = station()
        assertNull(hearing(radio, null))
        assertNull(hearing(radio, OnAir(radio.url, radio.name, "Talk")))
        val heard = hearing(radio, OnAir(radio.url, radio.name, "Them - A", track("A")))!!
        assertEquals("Harbour FM" to "Them - A", heard.station to heard.said)
        // A podcast or a book is neither.
        assertNull(hearing(QueueEntry.LocalTrack("Ep", listOf("x"), album = "Show", url = "https://a/1.mp3", duration = 1), null))
        val file = hearing(QueueEntry.LocalTrack("Mine", listOf("Me"), album = "LP", url = "/music/a.mp3", duration = 1), null)!!
        assertEquals("file:/music/a.mp3", file.song.id)
    }

    @Test
    fun `a song counts after half a minute of playing, pauses not included`() = runTest {
        val store = history()
        val entry = MutableStateFlow<QueueEntry?>(QueueEntry.StreamingTrack(track("A"), ""))
        val playing = MutableStateFlow(true)
        SpottyFlyRecorder(
            entry, MutableStateFlow(null), playing, store, { "jellyfin" }, backgroundScope,
            clock = { testScheduler.currentTime },
        ).start()
        advanceTimeBy(20_000)
        playing.value = false
        advanceTimeBy(60_000)
        assertEquals(0, store.history.value.plays.size)
        playing.value = true
        advanceTimeBy(9_000)
        assertEquals(0, store.history.value.plays.size)
        advanceTimeBy(2_000)
        assertEquals(listOf("A"), store.history.value.plays.map { it.song })
        assertEquals("jellyfin", store.history.value.songs.getValue("A").source)
        // A skipped one never does.
        entry.value = QueueEntry.StreamingTrack(track("B"), "")
        advanceTimeBy(10_000)
        entry.value = QueueEntry.StreamingTrack(track("C"), "")
        advanceTimeBy(31_000)
        assertEquals(listOf("C", "A"), store.history.value.plays.map { it.song })
    }

    @Test
    fun `a station's words are read either way round`() {
        assertEquals(listOf(Wanted("B", "A"), Wanted("A", "B")), radioWanted("A - B"))
        assertEquals(emptyList(), radioWanted("The Breakfast Show"))
        assertEquals(emptyList(), radioWanted(""))
    }

    @Test
    fun `a station that gives an address is asked about its song`() {
        val link = "https://listenapi.planetradio.co.uk/api9.2/eventdata/12345"
        assertEquals(true, isSongDetails(link) && hasSong(link))
        assertEquals(false, hasSong("https://listenapi.planetradio.co.uk/api9.2/eventdata/-1"))
        assertEquals(false, isSongDetails("https://example.com/eventdata/1"))
        assertEquals(
            Wanted("Song", "Singer"),
            songDetails("""{"eventSongTitle":"Song","eventSongArtist":"Singer","eventType":"Song"}"""),
        )
        assertNull(songDetails("""{"eventSongTitle":"News","eventSongArtist":"","eventType":"Link"}"""))
        assertNull(songDetails("not json"))
    }

    @Test
    fun `what is on air follows the station's words, and remembers a correction`() = runTest {
        val radio = station()
        val entry = MutableStateFlow<QueueEntry?>(radio)
        val text = MutableStateFlow<StreamText?>(null)
        val onAir = SpottyFlyOnAir(
            entry, text, ask = { null },
            find = { wanted -> track("A").takeIf { wanted == Wanted("A", "Them") } },
            scope = backgroundScope,
        )
        onAir.start()
        runCurrent()
        assertEquals(OnAir(radio.url, "Harbour FM"), onAir.now.value)
        text.value = StreamText(radio.url, "Them - A")
        runCurrent()
        assertEquals("A", onAir.now.value?.match?.id)
        // Another station's words are never taken for this one's.
        text.value = StreamText("http://elsewhere", "Them - A")
        runCurrent()
        assertNull(onAir.now.value?.match)
        onAir.correct("Them - A", null)
        text.value = StreamText(radio.url, "Them - A")
        runCurrent()
        assertNull(onAir.now.value?.match)
        entry.value = null
        runCurrent()
        assertNull(onAir.now.value)
    }

    private fun bbc(title: String, artist: String) =
        """{"data":[{"segment_type":"music","titles":{"primary":"$artist","secondary":"$title"},"offset":{"now_playing":true}}]}"""

    @Test
    fun `a BBC station is asked while it plays, and speech shows no song`() = runTest {
        val radio = station("http://as-hls-ww-live.akamaized.net/pool_1/live/ww/bbc_radio_two/x.m3u8")
        assertEquals(true, bbcNowPlaying(radio.url)!!.contains("/bbc_radio_two/"))
        assertNull(bbcNowPlaying("https://elsewhere.example/bbc_radio_two"))
        assertNull(bbcSong("""{"data":[]}"""))
        assertNull(bbcSong("not json"))
        var answer: String? = bbc("A", "Them")
        var asked = 0
        val playing = MutableStateFlow(true)
        val onAir = SpottyFlyOnAir(
            MutableStateFlow<QueueEntry?>(radio), MutableStateFlow(null),
            ask = { asked++; answer }, find = { track("A").takeIf { _ -> it.title == "A" } },
            scope = backgroundScope, playing = playing,
        )
        onAir.start()
        runCurrent()
        assertEquals("A" to "Them - A", onAir.now.value?.match?.id to onAir.now.value?.said)
        // A failed request leaves the song showing.
        answer = null
        advanceTimeBy(46_000)
        assertEquals("A", onAir.now.value?.match?.id)
        answer = """{"data":[]}"""
        advanceTimeBy(45_000)
        assertEquals(OnAir(radio.url, radio.name), onAir.now.value)
        playing.value = false
        val before = asked
        advanceTimeBy(600_000)
        assertEquals(true, asked <= before + 1)
    }

    @Test
    fun `a radio song is sent once, only when kept, dated when it was heard`() = runTest {
        val store = history()
        val playlists = SpottyFlyPlaylists(folder, now = { time })
        val sent = mutableListOf<ScrobbleTrack>()
        val keeps = SpottyFlyRadioKeeps(store, playlists, { "jellyfin" }, { sent.add(it) }, null)
        val play = keeps.heard(track("A"), "Harbour FM", "Them - A")
        assertEquals(0, sent.size)
        time += 3_600_000
        keeps.like(play, "Liked on radio")
        keeps.kept(play)
        keeps.kept(play)
        assertEquals(listOf(play.at / 1000), sent.map { it.timestamp })
        val liked = playlists.find(RADIO_PLAYLIST_ID)!!
        assertEquals("Liked on radio", liked.name)
        assertEquals("Harbour FM", liked.songs.single().station)

        keeps.correct("A", "Them - A", track("Right"))
        assertEquals(listOf("Right"), playlists.find(RADIO_PLAYLIST_ID)!!.songs.map { it.track.id })
        assertEquals(listOf("Right"), store.history.value.plays.map { it.song })
        keeps.correct("Right", "Them - A", null)
        assertEquals(0, playlists.find(RADIO_PLAYLIST_ID)!!.songs.size)
        assertEquals(0, store.history.value.plays.size)
    }

    @Test
    fun `history can be narrowed to radio, music, liked, a station or some words`() {
        val history = History(
            mapOf("A" to HeardSong(track("A")), "B" to HeardSong(track("B", "Other"))),
            listOf(Play(2, "A", "Harbour FM"), Play(1, "B")),
        )
        fun shown(filter: HistoryFilter, station: String? = null, query: String = "") =
            historyShown(history, filter, station, setOf("B"), query).map { it.song }
        assertEquals(listOf("A", "B"), shown(HistoryFilter.All))
        assertEquals(listOf("B"), shown(HistoryFilter.Music))
        assertEquals(listOf("A"), shown(HistoryFilter.Radio))
        assertEquals(listOf("B"), shown(HistoryFilter.Liked))
        assertEquals(emptyList(), shown(HistoryFilter.Radio, station = "City Sound"))
        assertEquals(listOf("B"), shown(HistoryFilter.All, query = "other"))
    }
}
