/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.spotube.spottyfly.cast.volumeLadder
import org.spotube.spotube.spottyfly.cast.volumeStepped
import org.spotube.spotube.spottyfly.cast.audioType
import org.spotube.spotube.spottyfly.cast.spelled
import org.spotube.spotube.spottyfly.cast.castLadder
import org.spotube.spotube.spottyfly.cast.SpottyFlyCastChoices
import org.spotube.spotube.spottyfly.cast.SpottyFlyCastFormat
import org.spotube.spotube.spottyfly.cast.indexFirst
import org.spotube.spotube.spottyfly.cast.isFragmentedMp4
import org.spotube.spotube.spottyfly.cast.SpottyFlyWholeFiles
import kotlin.test.assertContentEquals
import okio.SYSTEM
import okio.FileSystem
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.head
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.receiveText
import io.ktor.server.response.header
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.head
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.spotube.spotube.spottyfly.cast.DlnaRenderer
import org.spotube.spotube.spottyfly.cast.SpottyFlyCastPlatform
import org.spotube.spotube.spottyfly.cast.SpottyFlyCastRelay
import org.spotube.spotube.spottyfly.cast.SpottyFlyDirectSpeakers
import org.spotube.spotube.spottyfly.cast.SpottyFlyReceiver
import org.spotube.spotube.spottyfly.cast.SpottyFlyReceiverFinder
import org.spotube.spotube.spottyfly.cast.SpottyFlyReceiverPosition
import org.spotube.spotube.spottyfly.cast.SpottyFlyReceiverState
import org.spotube.spotube.spottyfly.cast.SpottyFlyRenderer
import org.spotube.spotube.spottyfly.cast.dlnaDevice
import org.spotube.spotube.spottyfly.cast.seconds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val SONG = "0123456789"

/** Answers as the app's own song server does, ranges included. */
private suspend fun ApplicationCall.song(head: Boolean) {
    val from = request.headers[HttpHeaders.Range]?.removePrefix("bytes=")?.substringBefore('-')?.toInt()
    response.header(HttpHeaders.AcceptRanges, "bytes")
    val body = SONG.substring(from ?: 0).encodeToByteArray()
    if (from != null) response.header(HttpHeaders.ContentRange, "bytes $from-9/10")
    val status = if (from == null) HttpStatusCode.OK else HttpStatusCode.PartialContent
    respondBytes(if (head) ByteArray(0) else body, ContentType.parse("audio/x-m4a"), status)
}

private fun device(control: String = "/control") = """<?xml version="1.0"?>
<root xmlns="urn:schemas-upnp-org:device-1-0"><device><friendlyName>Kitchen &amp; Diner</friendlyName><UDN>uuid:1</UDN>
<serviceList><service><serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
<controlURL>$control</controlURL></service></serviceList></device></root>"""

private class FakeRenderer : SpottyFlyRenderer {
    override val localAddress = "127.0.0.1"
    val loaded = mutableListOf<String>()
    var now = SpottyFlyReceiverState.Playing
    var stopped = false
    var at = 0L
    val sought = mutableListOf<Long>()
    override suspend fun seek(positionMs: Long) { sought += positionMs; at = positionMs }
    override suspend fun position() = SpottyFlyReceiverPosition(at, 200_000)
    override suspend fun load(url: String, contentType: String, title: String, artist: String, artwork: String?) {
        loaded += url
        now = SpottyFlyReceiverState.Playing
    }
    override suspend fun play() { now = SpottyFlyReceiverState.Playing }
    override suspend fun pause() { now = SpottyFlyReceiverState.Paused }
    override suspend fun stop() { stopped = true }
    override suspend fun state() = now
    override suspend fun volume() = 40
    override suspend fun setVolume(volume: Int) = Unit
    override suspend fun close() = Unit
}

class SpottyFlyCastTest {
    private val client = HttpClient()

    private fun server(block: suspend (String, MutableList<String>) -> Unit) = runBlocking {
        val asked = mutableListOf<String>()
        var state = "PLAYING"
        var at = "0:00:10"
        val server = embeddedServer(CIO, port = 0) {
            routing {
                get("/stream/a") { call.song(head = false) }
                head("/stream/a") { call.song(head = true) }
                // Like many radio servers: a real request only.
                get("/radio") { call.respondBytes("ID3".encodeToByteArray(), ContentType.parse("audio/mpeg")) }
                get("/set/{state}/{at}") {
                    state = call.parameters["state"]!!
                    at = "0:" + call.parameters["at"]!!.replace('-', ':')
                    call.respondText("")
                }
                post("/control") {
                    val action = call.request.headers["SOAPAction"]!!.substringAfter('#').trim('"')
                    asked += "$action ${call.receiveText()}"
                    val inside = when (action) {
                        "GetTransportInfo" -> "<CurrentTransportState>$state</CurrentTransportState>"
                        "GetPositionInfo" -> "<TrackDuration>0:03:00</TrackDuration><RelTime>$at</RelTime>"
                        else -> ""
                    }
                    call.respondText("<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\"><s:Body>$inside</s:Body></s:Envelope>")
                }
            }
        }.start(wait = false)
        try {
            block("http://127.0.0.1:${server.engine.resolvedConnectors().first().port}", asked)
        } finally {
            server.stop(0, 0)
        }
    }

    @Test
    fun `the relay serves a song, in parts too, and nothing else`() = server { base, _ ->
        val relay = SpottyFlyCastRelay(client)
        assertEquals("audio/mp4", relay.contentType("$base/stream/a"))
        assertNull(relay.contentType("$base/nothing"))
        val address = relay.address("127.0.0.1", "$base/stream/a", "audio/mp4")
        assertTrue(address.endsWith(".m4a"))
        assertEquals(SONG, client.get(address).bodyAsText())
        val part = client.get(address) { header(HttpHeaders.Range, "bytes=4-") }
        assertEquals(HttpStatusCode.PartialContent, part.status)
        assertEquals("456789", part.bodyAsText())
        assertEquals("bytes 4-9/10", part.headers[HttpHeaders.ContentRange])
        assertEquals("audio/mp4", client.head(address).headers[HttpHeaders.ContentType]?.substringBefore(';'))
        assertEquals(HttpStatusCode.NotFound, client.get(address.substringBefore("/cast/") + "/cast/guess.m4a").status)
        assertEquals(HttpStatusCode.NotFound, client.get(address.substringBefore("/cast/") + "/stream/a").status)
        // Only this song and the one before keep their addresses.
        val second = relay.address("127.0.0.1", "$base/stream/a", "audio/mp4")
        relay.address("127.0.0.1", "$base/stream/a", "audio/mp4")
        assertEquals(HttpStatusCode.NotFound, client.get(address).status)
        assertEquals(HttpStatusCode.OK, client.get(second).status)
        relay.stop()
    }

    @Test
    fun `a description is only trusted to point at itself`() {
        val found = dlnaDevice(device(), "http://192.168.1.9:80/description.xml")!!
        assertEquals("Kitchen & Diner", found.name)
        assertEquals("http://192.168.1.9:80/control", found.transport)
        assertNull(dlnaDevice(device("http://10.0.0.1/control"), "http://192.168.1.9/description.xml"))
        assertEquals(205, seconds("0:03:25.000"))
        assertEquals(0, seconds("NOT_IMPLEMENTED"))
    }

    @Test
    fun `a DLNA player is told the song, and stopping it early isn't the end`() = server { base, asked ->
        val renderer = DlnaRenderer(client, dlnaDevice(device(), "$base/d.xml")!!, "127.0.0.1")
        renderer.load("http://phone/cast/x.mp3?a=1&b=2", "audio/mpeg", "Tom & Jerry", "A <B>", null)
        val set = asked.first { it.startsWith("SetAVTransportURI") }
        assertTrue("<CurrentURI>http://phone/cast/x.mp3?a=1&amp;b=2</CurrentURI>" in set)
        assertTrue("Tom &amp;amp; Jerry" in set)
        assertEquals("Play", asked.last().substringBefore(' '))

        assertEquals(SpottyFlyReceiverState.Playing, renderer.state())
        assertEquals(SpottyFlyReceiverPosition(10_000, 180_000), renderer.position())
        renderer.seek(65_000)
        assertTrue("<Target>0:01:05</Target>" in asked.last())
        client.get("$base/set/STOPPED/00-10")
        assertEquals(SpottyFlyReceiverState.Failed, renderer.state())
        client.get("$base/set/PLAYING/02-58")
        renderer.state()
        client.get("$base/set/STOPPED/00-00")
        assertEquals(SpottyFlyReceiverState.Idle, renderer.state())
    }

    @Test
    fun `a player that can't take Opus is sent another copy`() = server { base, _ ->
        val dlna = DlnaRenderer(client, dlnaDevice(device(), "$base/d.xml")!!, "127.0.0.1")
        assertFalse(dlna.plays("audio/webm"))
        assertTrue(dlna.plays("audio/mp4"))
        val renderer = object : SpottyFlyRenderer by FakeRenderer() {
            override fun plays(contentType: String) = contentType != "audio/mp4"
        }
        val platform = object : SpottyFlyCastPlatform {
            override val finders = listOf(object : SpottyFlyReceiverFinder {
                override val prefix = "fake:"
                override suspend fun find() = emptyList<SpottyFlyReceiver>()
                override suspend fun open(id: String) = renderer
            })
            override fun keepAwake(on: Boolean) = Unit
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val song = SpottyFlySong("One", listOf("Band"), null, source = "$base/stream/a")
        val asked = mutableListOf<String>()
        val direct = SpottyFlyDirectSpeakers(platform, SpottyFlyCastRelay(client), scope, plainCopy = { asked += it; null })
        // With no copy it can take, nothing is sent.
        assertFalse(direct.play("fake:tv", song))
        assertEquals(listOf("$base/stream/a"), asked)
        direct.stop()
        scope.cancel()
    }

    @Test
    fun `picking a speaker while the phone plays doesn't pause the speaker`() = server { base, _ ->
        var pauses = 0
        val renderer = object : SpottyFlyRenderer by FakeRenderer() {
            override suspend fun pause() { pauses++ }
        }
        val platform = object : SpottyFlyCastPlatform {
            override val finders = listOf(object : SpottyFlyReceiverFinder {
                override val prefix = "fake:"
                override suspend fun find() = emptyList<SpottyFlyReceiver>()
                override suspend fun open(id: String) = renderer
            })
            override fun keepAwake(on: Boolean) = Unit
        }
        // The real player says it is still playing for a moment after being told to pause.
        val phone = object : SpottyFlyPhonePlayer {
            override val current = MutableStateFlow<Pair<Any?, Boolean>>("One" to true)
            override fun upcoming() = listOf(SpottyFlySong("One", listOf("Band"), null, source = "$base/stream/a"))
            override suspend fun pause() {
                CoroutineScope(Dispatchers.Default).launch { delay(50); current.value = "One" to false }
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val direct = SpottyFlyDirectSpeakers(platform, SpottyFlyCastRelay(client), scope, pollMillis = 20)
        val speakers = SpottyFlySpeakers(
            SpottyFlyMusicAssistant(client) { "" to "" }, phone, scope, settleMillis = 20,
            direct = direct, assistantReady = { false },
        )
        speakers.playOn("fake:tv")
        delay(300)
        assertEquals(0, pauses)
        speakers.playOn("fake:tv")
        direct.stop()
        scope.cancel()
    }

    @Test
    fun `a fragmented song is remade on the phone and served in parts`() = server { base, _ ->
        val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "spottyfly-cast-test-${System.nanoTime()}"
        var remade = 0
        val fragmented = mp4("ftyp", "dash".encodeToByteArray()) + mp4("moof", ByteArray(4)) + mp4("mdat", SONG.encodeToByteArray())
        assertTrue(isFragmentedMp4(fragmented))
        assertFalse(isFragmentedMp4(SONG.encodeToByteArray()))
        val source = embeddedServer(io.ktor.server.cio.CIO, host = "127.0.0.1", port = 0) {
            routing { get("/song") { call.respondBytes(fragmented) } }
        }.start(wait = false)
        try {
            val address = "http://127.0.0.1:${source.engine.resolvedConnectors().first().port}/song"
            val files = SpottyFlyWholeFiles(client, dir, convert = { input, output, _ ->
                assertEquals(fragmented.size.toLong(), FileSystem.SYSTEM.metadata(input).size)
                remade++
                FileSystem.SYSTEM.write(output) { writeUtf8(SONG) }
            })
            val file = files.fileFor(address, SpottyFlyCastFormat.M4a)!!
            assertNull(files.fileFor("$base/stream/a", SpottyFlyCastFormat.M4a), "an ordinary song is sent as it comes")
            assertEquals(1, remade)

            val relay = SpottyFlyCastRelay(client)
            val served = relay.address("127.0.0.1", file, "audio/mp4")
            assertEquals(SONG, client.get(served).bodyAsText())
            assertEquals("10", client.head(served).headers[HttpHeaders.ContentLength])
            val part = client.get(served) { header(HttpHeaders.Range, "bytes=2-5") }
            assertEquals(HttpStatusCode.PartialContent, part.status)
            assertEquals("2345", part.bodyAsText())
            assertEquals("bytes 2-5/10", part.headers[HttpHeaders.ContentRange])
            assertEquals("789", client.get(served) { header(HttpHeaders.Range, "bytes=-3") }.bodyAsText())
            assertEquals(
                HttpStatusCode.RequestedRangeNotSatisfiable,
                client.get(served) { header(HttpHeaders.Range, "bytes=50-") }.status,
            )
            relay.stop()
        } finally {
            source.stop(0, 0)
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun `an index at the end of an MP4 is moved to the front`() {
        fun number(n: Int) = byteArrayOf((n shr 24).toByte(), (n shr 16).toByte(), (n shr 8).toByte(), n.toByte())
        fun index(offset: Int) = mp4(
            "moov",
            mp4("trak", mp4("mdia", mp4("minf", mp4("stbl", mp4("stco", number(0) + number(1) + number(offset)))))),
        )
        val start = mp4("ftyp", "M4A ".encodeToByteArray())
        val audio = mp4("mdat", SONG.encodeToByteArray())
        val moved = indexFirst(start + audio + index(start.size + 8))
        // The one offset still points at the first byte of the audio.
        assertContentEquals(start + index(start.size + index(0).size + 8) + audio, moved)
        assertContentEquals(moved, indexFirst(moved))
    }

    @Test
    fun `only what a player lists is tried, best first`() {
        assertEquals(
            listOf(SpottyFlyCastFormat.M4a, SpottyFlyCastFormat.Aac, SpottyFlyCastFormat.Flac, SpottyFlyCastFormat.Wav, SpottyFlyCastFormat.SmallAac),
            castLadder("audio/mp4", emptyList()),
        )
        assertEquals(listOf(SpottyFlyCastFormat.Flac, SpottyFlyCastFormat.Wav), castLadder("audio/mp4", listOf("audio/x-wav", "audio/mpeg", "audio/x-flac")))
        assertEquals(listOf(SpottyFlyCastFormat.Original, SpottyFlyCastFormat.Wav), castLadder("audio/mpeg", listOf("audio/mp3", "audio/wav")))
        assertEquals(SpottyFlyCastFormat.Original, castLadder("audio/mp4", listOf("audio/mp4"), takesFragmented = true).first())
        assertEquals("audio/x-flac", spelled("audio/flac", listOf("audio/x-flac")))
        assertEquals("audio/mpeg", spelled("audio/mpeg", emptyList()))
    }

    @Test
    fun `a player that gives up on a song is sent it another way, and the way is remembered`() = server { base, _ ->
        val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "spottyfly-ladder-${System.nanoTime()}"
        val sent = mutableListOf<String>()
        // Takes anything, but only ever plays FLAC; otherwise it buffers and stops, as the Revo did.
        val renderer = object : SpottyFlyRenderer by FakeRenderer() {
            var asked = 0
            override val converts = true
            override suspend fun formats() = listOf("audio/mp4", "audio/x-flac")
            override suspend fun load(url: String, contentType: String, title: String, artist: String, artwork: String?) {
                sent += contentType
                asked = 0
            }
            override suspend fun state() = when {
                sent.last() == "audio/x-flac" -> SpottyFlyReceiverState.Playing
                asked++ == 0 -> SpottyFlyReceiverState.Loading
                else -> SpottyFlyReceiverState.Idle
            }
        }
        val platform = object : SpottyFlyCastPlatform {
            override val finders = listOf(object : SpottyFlyReceiverFinder {
                override val prefix = "fake:"
                override suspend fun find() = emptyList<SpottyFlyReceiver>()
                override suspend fun open(id: String) = renderer
            })
            override fun keepAwake(on: Boolean) = Unit
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val choices = SpottyFlyCastChoices.InMemory()
        val files = SpottyFlyWholeFiles(client, dir, convert = { _, output, _ -> FileSystem.SYSTEM.write(output) { writeUtf8(SONG) } })
        val direct = SpottyFlyDirectSpeakers(platform, SpottyFlyCastRelay(client), scope, pollMillis = 10, wholeFiles = files, choices = choices)
        val song = SpottyFlySong("One", listOf("Band"), null, source = "$base/stream/a")
        try {
            assertTrue(direct.play("fake:revo", song))
            withTimeout(3_000) { while (direct.playback.value?.playing != true) delay(10) }
            assertEquals(listOf("audio/mp4", "audio/x-flac"), sent)
            assertEquals(SpottyFlyCastFormat.Flac, choices.get("fake:revo"))
            sent.clear()
            assertTrue(direct.play("fake:revo", song))
            assertEquals(listOf("audio/x-flac"), sent)
        } finally {
            direct.stop()
            scope.cancel()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun `a file on the phone is told apart by its first bytes and served in parts`() = runBlocking {
        val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "spottyfly-cast-own-${System.nanoTime()}"
        FileSystem.SYSTEM.createDirectories(dir)
        val file = dir / "song"
        FileSystem.SYSTEM.write(file) { writeUtf8("ID3 the listener's own song") }
        val relay = SpottyFlyCastRelay(client)
        assertEquals("audio/mpeg", relay.contentType(file.toString()))
        assertEquals(null, relay.contentType((dir / "gone").toString()))
        val address = relay.address("127.0.0.1", file.toString(), "audio/mpeg")
        assertEquals("ID3 the listener's own song", client.get(address).bodyAsText())
        assertEquals("the", client.get(address) { header("Range", "bytes=4-6") }.bodyAsText())
        relay.stop()
        FileSystem.SYSTEM.deleteRecursively(dir)
    }

    @Test
    fun `a song with no type given is known by its first bytes`() {
        assertEquals("audio/mp4", audioType(byteArrayOf(0, 0, 0, 24) + "ftypdash".encodeToByteArray()))
        assertEquals("audio/webm", audioType(byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte())))
        assertEquals("audio/flac", audioType("fLaC".encodeToByteArray()))
        assertEquals("audio/mpeg", audioType("ID3".encodeToByteArray()))
        assertEquals("audio/aac", audioType(byteArrayOf(0xFF.toByte(), 0xF1.toByte())))
        assertNull(audioType("0123".encodeToByteArray()))
    }

    @Test
    fun `radio is sent as it comes, and a part-heard episode is moved on to its place`() = server { base, _ ->
        val sent = mutableListOf<String>()
        val moved = mutableListOf<Long>()
        val levels = mutableListOf<Int>()
        val renderer = object : SpottyFlyRenderer by FakeRenderer() {
            // Left at 40.
            override suspend fun setVolume(volume: Int) { levels += volume }
            override val converts = true
            override suspend fun formats(): List<String> = error("A live broadcast isn't to be converted")
            override suspend fun load(url: String, contentType: String, title: String, artist: String, artwork: String?) {
                sent += contentType
            }
            override suspend fun seek(positionMs: Long) { moved += positionMs }
        }
        val platform = object : SpottyFlyCastPlatform {
            override val finders = listOf(object : SpottyFlyReceiverFinder {
                override val prefix = "fake:"
                override suspend fun find() = emptyList<SpottyFlyReceiver>()
                override suspend fun open(id: String) = renderer
            })
            override fun keepAwake(on: Boolean) = Unit
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val files = SpottyFlyWholeFiles(client, FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "unused", convert = { _, _, _ -> error("No") })
        val direct = SpottyFlyDirectSpeakers(platform, SpottyFlyCastRelay(client), scope, pollMillis = 10, wholeFiles = files)
        val radio = SpottyFlySong("Station", listOf("Radio"), null, source = "$base/radio", live = true)
        try {
            assertTrue(direct.play("fake:revo", radio))
            assertEquals(listOf("audio/mpeg"), sent)
            assertEquals(listOf(15), levels)
            direct.stop()
            assertTrue(direct.play("fake:revo", radio.copy(startMs = 90_000)))
            withTimeout(3_000) { while (moved.isEmpty()) delay(10) }
            delay(50)
            assertEquals(listOf(90_000L), moved)
        } finally {
            direct.stop()
            scope.cancel()
        }
    }

    /** Plays the song before until the next is ready, as AirPlay does. */
    private class HandingOver(private val fake: FakeRenderer = FakeRenderer()) : SpottyFlyRenderer by fake {
        override val handsOver = true
        var refuses = false
        override suspend fun load(url: String, contentType: String, title: String, artist: String, artwork: String?) {
            check(!refuses) { "No" }
            fake.load(url, contentType, title, artist, artwork)
        }
        val loaded get() = fake.loaded
        val stopped get() = fake.stopped
        var now by fake::now
    }

    private fun platform(renderer: SpottyFlyRenderer) = object : SpottyFlyCastPlatform {
        override val finders = listOf(object : SpottyFlyReceiverFinder {
            override val prefix = "fake:"
            override suspend fun find() = emptyList<SpottyFlyReceiver>()
            override suspend fun open(id: String) = renderer
        })
        override fun keepAwake(on: Boolean) = Unit
    }

    @Test
    fun `the old song plays on until the new one is ready, and carries on if it can't be had`() = server { base, _ ->
        val renderer = HandingOver()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val direct = SpottyFlyDirectSpeakers(platform(renderer), SpottyFlyCastRelay(client), scope, pollMillis = 10)
        val song = SpottyFlySong("One", listOf("Band"), null, source = "$base/stream/a")
        try {
            assertTrue(direct.play("fake:air", song))
            assertTrue(direct.play("fake:air", song.copy(title = "Two")))
            assertFalse(renderer.stopped, "the speaker isn't silenced between songs")

            // No such song: the one playing is left alone.
            assertFalse(direct.play("fake:air", song.copy(title = "Three", source = "$base/nothing")))
            assertTrue(direct.carriedOn)
            assertFalse(renderer.stopped)
            withTimeout(3_000) { while (direct.playback.value?.playing != true) delay(10) }

            // Nor one that the speaker won't open.
            renderer.refuses = true
            assertTrue(runCatching { direct.play("fake:air", song.copy(title = "Four")) }.isFailure)
            assertTrue(direct.carriedOn)
            direct.playPause()
            assertEquals(SpottyFlyReceiverState.Paused, renderer.now)

            direct.abandon()
            assertTrue(renderer.stopped)
            assertFalse(direct.playback.value!!.playing)
        } finally {
            direct.stop()
            scope.cancel()
        }
    }

    @Test
    fun `a song that can't be cast puts the queue back to the one still playing`() = server { base, _ ->
        val renderer = HandingOver()
        val songs = mapOf(
            "One" to SpottyFlySong("One", listOf("Band"), null, source = "$base/stream/a"),
            "Two" to SpottyFlySong("Two", listOf("Band"), null, source = "$base/nothing"),
        )
        val returns = mutableListOf<Any>()
        val phone = object : SpottyFlyPhonePlayer {
            override val current = MutableStateFlow<Pair<Any?, Boolean>>("One" to false)
            override fun upcoming() = listOf(songs.getValue(current.value.first as String))
            override suspend fun pause() = Unit
            override suspend fun returnTo(key: Any): Boolean {
                returns += key
                current.value = key to false
                return true
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val direct = SpottyFlyDirectSpeakers(platform(renderer), SpottyFlyCastRelay(client), scope, pollMillis = 10)
        val speakers = SpottyFlySpeakers(
            SpottyFlyMusicAssistant(client) { "" to "" }, phone, scope, settleMillis = 10,
            direct = direct, assistantReady = { false },
        )
        val told = mutableListOf<String>()
        val listening = scope.launch { speakers.kept.collect { told += it } }
        try {
            speakers.playOn("fake:air")
            delay(100)
            phone.current.value = "Two" to false
            withTimeout(3_000) { while (told.isEmpty()) delay(10) }
            delay(100)
            assertEquals(listOf<Any>("One"), returns)
            assertEquals(listOf("Two"), told)
            // Going back isn't a new choice: the song isn't sent again.
            assertEquals(1, renderer.loaded.size)
            assertFalse(renderer.stopped)
        } finally {
            listening.cancel()
            direct.stop()
            scope.cancel()
        }
    }

    @Test
    fun `play after a speaker has dropped out connects again and takes the song up where it was`() = server { base, _ ->
        val opened = mutableListOf<FakeRenderer>()
        val platform = object : SpottyFlyCastPlatform {
            override val finders = listOf(object : SpottyFlyReceiverFinder {
                override val prefix = "fake:"
                override suspend fun find() = emptyList<SpottyFlyReceiver>()
                override suspend fun open(id: String) = FakeRenderer().also { opened += it }
            })
            override fun keepAwake(on: Boolean) = Unit
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val direct = SpottyFlyDirectSpeakers(platform, SpottyFlyCastRelay(client), scope, pollMillis = 10)
        try {
            assertTrue(direct.play("fake:air", SpottyFlySong("One", listOf("Band"), null, source = "$base/stream/a")))
            opened[0].at = 42_000
            withTimeout(3_000) { while (direct.playback.value?.positionMs != 42_000L) delay(10) }
            opened[0].now = SpottyFlyReceiverState.Failed
            withTimeout(3_000) { while (direct.playback.value?.playing != false) delay(10) }
            direct.playPause()
            assertEquals(2, opened.size)
            assertEquals(1, opened[1].loaded.size)
            withTimeout(3_000) { while (opened[1].sought.isEmpty()) delay(10) }
            assertEquals(listOf(42_000L), opened[1].sought)
            withTimeout(3_000) { while (direct.playback.value?.playing != true) delay(10) }
        } finally {
            direct.stop()
            scope.cancel()
        }
    }

    @Test
    fun `the volume has single steps when quiet, and every step counts on a short scale`() {
        assertEquals((0..20).toList(), volumeLadder().take(21))
        assertEquals(11, volumeStepped(10, 1))
        assertEquals(9, volumeStepped(10, -1))
        assertEquals(46, volumeStepped(43, 1))
        assertEquals(100, volumeStepped(100, 1))
        assertEquals(0, volumeStepped(0, -1))
        // A radio with 32 steps: each rung is a different one of them.
        val own = volumeLadder(32).map { (it * 32 + 50) / 100 }
        assertEquals(own.distinct(), own)
        assertEquals((0..6).toList(), own.take(7))
    }

    @Test
    fun `a new song that can't be sent doesn't leave the old one playing`() = server { base, _ ->
        val renderer = FakeRenderer()
        val platform = object : SpottyFlyCastPlatform {
            override val finders = listOf(object : SpottyFlyReceiverFinder {
                override val prefix = "fake:"
                override suspend fun find() = emptyList<SpottyFlyReceiver>()
                override suspend fun open(id: String) = renderer
            })
            override fun keepAwake(on: Boolean) = Unit
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val direct = SpottyFlyDirectSpeakers(platform, SpottyFlyCastRelay(client), scope, pollMillis = 20)
        fun song(address: String) = SpottyFlySong(address, listOf("Band"), null, source = "$base/$address")
        assertTrue(direct.play("fake:tv", song("stream/a")))
        assertFalse(renderer.stopped)
        assertFalse(direct.play("fake:tv", song("nothing")))
        assertTrue(renderer.stopped)
        assertEquals(false, direct.playback.value?.playing)
        // Nor does the play button bring the old one back.
        renderer.now = SpottyFlyReceiverState.Idle
        direct.playPause()
        assertEquals(SpottyFlyReceiverState.Idle, renderer.now)
        direct.stop()
        scope.cancel()
    }

    @Test
    fun `a finished song moves the phone's queue on and sends the next`() = server { base, _ ->
        val renderer = FakeRenderer()
        val awake = mutableListOf<Boolean>()
        val platform = object : SpottyFlyCastPlatform {
            override val finders = listOf(object : SpottyFlyReceiverFinder {
                override val prefix = "fake:"
                override suspend fun find() = listOf(SpottyFlyReceiver("fake:tv", "Telly", "DLNA"))
                override suspend fun open(id: String) = renderer
            })
            override fun keepAwake(on: Boolean) { awake += on }
        }
        val queue = listOf("One", "Two").map { SpottyFlySong(it, listOf("Band"), null, source = "$base/stream/a") }
        val at = MutableStateFlow(0)
        val phone = object : SpottyFlyPhonePlayer {
            var paused = 0
            var repeats = false
            override fun repeatsCurrent() = repeats
            override fun upcoming() = queue.drop(at.value)
            override val current = MutableStateFlow<Pair<Any?, Boolean>>("One" to false)
            override suspend fun pause() { paused++ }
            override suspend fun skip(forward: Boolean) {
                at.value = 1
                current.value = "Two" to false
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val direct = SpottyFlyDirectSpeakers(platform, SpottyFlyCastRelay(client), scope, pollMillis = 20)
        val speakers = SpottyFlySpeakers(
            SpottyFlyMusicAssistant(client) { "" to "" }, phone, scope, settleMillis = 20,
            direct = direct, assistantReady = { false },
        )
        speakers.scan()
        speakers.playOn("fake:tv")
        assertEquals("fake:tv", speakers.state.value.active)
        assertEquals(1, renderer.loaded.size)
        delay(100)
        assertTrue(phone.paused > 0)
        // The phone's player shows the receiver: playing, then paused, and where it was sent to.
        assertEquals(true, speakers.remote.value?.playing)
        speakers.playPause()
        assertEquals(false, speakers.remote.value?.playing)
        speakers.playPause()

        // A change of source: sent again from the same place, and nothing is paused or left stopped.
        speakers.changeSource {}
        assertEquals(2, renderer.loaded.size)
        assertEquals("fake:tv", speakers.state.value.active)
        assertEquals(false, speakers.remote.value?.playing == false && !speakers.remote.value!!.loading)

        renderer.now = SpottyFlyReceiverState.Finished
        withTimeout(3_000) { while (renderer.loaded.size < 3) delay(10) }
        speakers.refresh()
        assertEquals("Two", speakers.state.value.activeSpeaker?.nowPlaying)
        assertFalse(speakers.state.value.castFailed)

        // Repeating one: the same song is sent again, from its start, and the queue stays where it is.
        phone.repeats = true
        withTimeout(3_000) { while (speakers.remote.value?.playing != true) delay(10) }
        renderer.now = SpottyFlyReceiverState.Finished
        withTimeout(3_000) { while (renderer.loaded.size < 4) delay(10) }
        speakers.refresh()
        assertEquals("Two", speakers.state.value.activeSpeaker?.nowPlaying)
        assertEquals("Two", phone.current.value.first)
        assertEquals("Two", speakers.nowPlaying.value?.title)
        phone.repeats = false

        // Stopped from the receiver's own remote: the phone's play button starts it again.
        withTimeout(3_000) { while (speakers.remote.value?.playing != true) delay(10) }
        renderer.now = SpottyFlyReceiverState.Failed
        withTimeout(3_000) { while (speakers.remote.value?.playing != false) delay(10) }
        speakers.playPause()
        assertEquals(SpottyFlyReceiverState.Playing, renderer.now)

        speakers.backToPhone()
        assertNull(speakers.state.value.active)
        assertNull(speakers.remote.value)
        assertTrue(renderer.stopped)
        assertEquals(false, awake.last())
        scope.cancel()
    }

    @Test
    fun `the song carries on from the same place, to the player and back`() = server { base, _ ->
        val renderer = FakeRenderer()
        val platform = object : SpottyFlyCastPlatform {
            override val finders = listOf(object : SpottyFlyReceiverFinder {
                override val prefix = "fake:"
                override suspend fun find() = emptyList<SpottyFlyReceiver>()
                override suspend fun open(id: String) = renderer
            })

            override suspend fun localFile(location: String): String? = null
            override fun keepAwake(on: Boolean) = Unit
        }
        var phoneAt = 42_000L
        var resumed = false
        val phone = object : SpottyFlyPhonePlayer {
            override val current = MutableStateFlow<Pair<Any?, Boolean>>("One" to true)
            override fun upcoming() = listOf(SpottyFlySong("One", listOf("Band"), null, source = "$base/stream/a"))
            override suspend fun pause() { current.value = "One" to false }
            override suspend fun play() { resumed = true }
            override fun positionMs() = phoneAt
            override suspend fun seek(positionMs: Long) { phoneAt = positionMs }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val direct = SpottyFlyDirectSpeakers(platform, SpottyFlyCastRelay(client), scope, pollMillis = 20)
        val speakers = SpottyFlySpeakers(
            SpottyFlyMusicAssistant(client) { "" to "" }, phone, scope, settleMillis = 20,
            direct = direct, assistantReady = { false },
        )
        speakers.playOn("fake:tv")
        withTimeout(3_000) { while (renderer.sought.isEmpty()) delay(10) }
        assertEquals(listOf(42_000L), renderer.sought)
        renderer.at = 90_000
        withTimeout(3_000) { while (speakers.remote.value?.positionMs != 90_000L) delay(10) }
        speakers.backToPhone()
        assertEquals(90_000L, phoneAt)
        assertTrue(resumed)
        scope.cancel()
    }

    private fun mp4(type: String, body: ByteArray): ByteArray {
        val size = body.size + 8
        return byteArrayOf((size shr 24).toByte(), (size shr 16).toByte(), (size shr 8).toByte(), size.toByte()) +
            type.encodeToByteArray() + body
    }

}
