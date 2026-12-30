/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.spotube.spottyfly.library.CombinedLibrary
import org.spotube.spotube.spottyfly.library.SpottyFlyCollection
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.server.application.ApplicationCall
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.receiveText
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.head
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.coroutines.CoroutineScope
import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.plugin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.ui.component.previewTracks
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpottyFlyHolyArrsTest {
    private fun song(title: String, album: String, millis: Long, artist: String = "The Example Band", id: String = title): MetadataTrack {
        val base = previewTracks().first { it.album != null && it.artists.isNotEmpty() }
        val by = listOf(base.artists.first().copy(name = artist))
        return base.copy(
            id = id, title = title, durationMs = millis, artists = by,
            album = base.album!!.copy(title = album, artists = by, releaseDate = "2001"),
        )
    }

    @Test
    fun `names are matched past accents, credits and editions but not past another recording`() {
        assertEquals(holySong("Déjà Vu (feat. Someone)"), holySong("Deja vu"))
        assertEquals(holySong("Song - 2011 Remaster"), holySong("Song"))
        assertEquals(holySong("Don’t Stop"), holySong("Don't Stop"))
        assertTrue(holySong("Song (Live)") != holySong("Song"))
        assertTrue(holySong("Song - Acoustic") != holySong("Song"))
        assertTrue(sameAlbum("Album (Deluxe Edition)", "Album"))
        assertTrue(!sameAlbum("Album II", "Album"))
        assertEquals("example band", holyArtist("The Example Band"))
        assertEquals("the", holyArtist("The"))
        assertEquals("???", holyPlain("???"))
    }

    @Test
    fun `a song is taken from another album only when its length agrees and it isn't a live one`() {
        val own = HolyAlbum("a", "First")
        val hits = HolyAlbum("b", "Greatest Hits")
        val live = HolyAlbum("c", "At the Hall", kinds = setOf("Album", "Live"))
        val song = song("Tune", "First", 200_000)
        assertNotNull(holyFind(song, own, listOf(HolyTrack("Tune", 206_000, 1)), "First"))
        assertNull(holyFind(song, own, listOf(HolyTrack("Tune", 260_000, 1)), "First"))
        assertNotNull(holyFind(song, hits, listOf(HolyTrack("Tune", 201_000, 1)), "First"))
        assertNull(holyFind(song, hits, listOf(HolyTrack("Tune", 206_000, 1)), "First"))
        assertNull(holyFind(song, live, listOf(HolyTrack("Tune", 200_000, 1)), "First"))
        assertNull(holyFind(song, hits, listOf(HolyTrack("Tune", 0, 1)), "First"))
    }

    @Test
    fun `an album named after its single is told apart by its year`() {
        val single = HolyAlbum("s", "Name", kinds = setOf("single"), year = 1999)
        val album = HolyAlbum("a", "Name", kinds = setOf("album"), year = 2001)
        assertEquals("a", holyAlbum("Name", 2001, listOf(single, album))?.mbid)
        assertEquals("s", holyAlbum("Name", 1999, listOf(single, album))?.mbid)
        assertEquals("a", holyAlbum("Name (Deluxe)", null, listOf(single, album))?.mbid)
        assertNull(holyAlbum("Other", null, listOf(single, album)))
    }

    /** A server with one artist, whose second album comes only once it has been asked for. */
    private class Library {
        val asked = mutableListOf<String>()
        var titleCalls = 0
        var arrived = false
        var limit = false
        var down = false
        val sound = ByteArray(1_000) { it.toByte() }
        /** How a file is described; HolyArrs sends the kinds it has no name for as plain bytes. */
        var kind = ContentType("audio", "flac")
        var named: String? = null

        private suspend fun ApplicationCall.json(text: String) {
            if (down) return respond(HttpStatusCode.ServiceUnavailable)
            if (request.headers["X-Api-Key"] != "right") return respond(HttpStatusCode.Unauthorized)
            respondText(text, ContentType.Application.Json)
        }

        val server: EmbeddedServer<*, *> = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
            routing {
                get("/api/v1/auth/me") { call.json("""{"role":"member","perms":["ask","auto_approve","save_files"]}""") }
                get("/api/v1/titles") { titleCalls++; call.json("""{"titles":[{"id":5,"name":"Example Band","artwork":["/api/v1/artwork/face.webp"]}]}""") }
                get("/api/v1/titles/5/albums") {
                    val second = if (arrived) """"in_library":2,"missing":0""" else """"in_library":0,"missing":2"""
                    call.json(
                        """{"albums":[{"id":1,"mbid":"one","name":"First","type":"album","in_library":1,"missing":0},
                        {"id":2,"mbid":"two","name":"Second","type":"album",$second}]}"""
                    )
                }
                get("/api/v1/albums/1/tracks") {
                    call.json("""{"tracks":[{"name":"Tune","length_ms":200000,"slots":[{"state":"in_library","file_id":11}]}]}""")
                }
                get("/api/v1/albums/2/tracks") {
                    val slot = if (arrived) """{"file_id":12}""" else "{}"
                    call.json("""{"tracks":[{"disc":1,"number":1,"name":"Rare","length_ms":100000,"slots":[$slot]},{"disc":1,"number":2,"name":"Common","length_ms":90000,"slots":[$slot]}]}""")
                }
                get("/api/v1/albums/1/cover") {
                    if (call.request.headers["X-Api-Key"] != "right") return@get call.respond(HttpStatusCode.Unauthorized)
                    call.respondBytes(sound.copyOf(10), ContentType("image", "webp"))
                }
                get("/api/v1/artists/lookup") {
                    if (call.parameters["term"] == "mbid:band") call.json(
                        """{"artists":[{"mbid":"band","ask_albums":[{"mbid":"one","name":"First"},{"mbid":"two","name":"Second"},
                        {"mbid":"three","name":"Live Thing","left_out":true}]}]}"""
                    ) else call.json("""{"artists":[{"mbid":"other","name":"Example Bandits"},{"mbid":"band","name":"The Example Band"}]}""")
                }
                get("/api/v1/music/albums/{mbid}") {
                    call.json("""{"tracks":[{"name":"Rare","length_ms":100000},{"name":"Common","length_ms":90000}]}""")
                }
                post("/api/v1/asks") {
                    if (limit) {
                        call.response.headers.append("Retry-After", "3600")
                        return@post call.respond(HttpStatusCode.TooManyRequests)
                    }
                    asked += call.receiveText()
                    call.json("""{"ask":{"id":1}}""")
                }
                val file: suspend (ApplicationCall) -> Unit = file@{ call ->
                    if (call.request.headers["X-Api-Key"] != "right") return@file call.respond(HttpStatusCode.Unauthorized)
                    val from = call.request.headers["Range"]?.removePrefix("bytes=")?.substringBefore('-')?.toInt() ?: 0
                    named?.let { call.response.headers.append("Content-Disposition", it) }
                    call.respondBytes(
                        sound.copyOfRange(from, sound.size), kind,
                        if (from > 0) HttpStatusCode.PartialContent else HttpStatusCode.OK,
                    )
                }
                get("/api/v1/titles/5/files/{id}/save") { file(call) }
                head("/api/v1/titles/5/files/{id}/save") {
                    if (call.request.headers["X-Api-Key"] != "right") return@head call.respond(HttpStatusCode.Unauthorized)
                    named?.let { call.response.headers.append("Content-Disposition", it) }
                    call.respond(object : OutgoingContent.NoContent() {
                        override val contentType = kind
                        override val contentLength = sound.size.toLong()
                    })
                }
            }
        }

        suspend fun address(): String {
            server.start(wait = false)
            return "http://127.0.0.1:${server.engine.resolvedConnectors().first().port}"
        }
    }

    private val library = Library()
    private val dir = Files.createTempDirectory("holyarrs").toOkioPath()
    private val client = HttpClient { install(HttpTimeout) { connectTimeoutMillis = 2_000 } }
    private var time = 1_000_000L
    private fun holyArrs() =
        SpottyFlyHolyArrs(client, dir, CoroutineScope(Dispatchers.Default), preferredPort = 0, now = { time })

    private fun run(what: suspend (SpottyFlyHolyArrs) -> Unit) = runBlocking {
        val address = library.address()
        try {
            val holyArrs = holyArrs()
            assertEquals(HolyCheck.Refused, holyArrs.connect(address, "wrong"))
            assertTrue(!holyArrs.account.value.ready)
            assertEquals(HolyCheck.Ok, holyArrs.connect(address, "right"))
            what(holyArrs)
        } finally {
            library.server.stop(0, 0)
            client.close()
        }
    }

    @Test
    fun `a song in the library plays through the phone without giving the key away`() = run { holyArrs ->
        val found = assertNotNull(holyArrs.find(song("Tune", "First", 200_000)))
        assertEquals("flac", found.copy.codec)
        assertEquals(HOLYARRS_ID, found.copy.pluginId)
        assertTrue(found.copy.lossless)
        // What a cached copy is held against, to know whose it is.
        assertEquals(1_000, found.bytes)
        assertTrue("right" !in found.url)
        assertEquals(1_000, client.get(found.url).bodyAsBytes().size)
        val part = client.get(found.url) { header("Range", "bytes=900-") }
        assertEquals(HttpStatusCode.PartialContent, part.status)
        assertEquals(100, part.bodyAsBytes().size)
        // Without this phone's own part of the address there is nothing to be had.
        assertEquals(HttpStatusCode.NotFound, client.get(found.url.replace(Regex("/[0-9a-f]{32}/"), "/guess/")).status)
    }

    @Test
    fun `its library is listed, pictures and all, and what is picked from it plays`() = run { holyArrs ->
        val scope = CoroutineScope(Dispatchers.Default)
        val shelf = SpottyFlyCollection(dir / "shelf", { listOf(HOLYARRS_ID) }, { holyArrs.library() }, scope)
        shelf.sync()
        val held = assertNotNull(shelf.current())
        // Not the album it only wants.
        assertEquals(listOf("First"), held.albums.map { it.album.title })
        assertEquals(listOf("Example Band"), held.artists.map { it.name })
        assertEquals(1, held.albumsByArtist(held.artists.single().id).size)
        val tune = held.albums.single().tracks.single()
        assertTrue(ofHolyArrs(tune.id) && ofHolyArrs(tune.album!!.id) && ofHolyArrs(tune.artists.single().id))
        assertEquals(HOLYARRS_ID, held.ownerOf(tune.id))
        assertTrue(assertNotNull(holyArrs.find(tune)).url.endsWith("/song/5/11"))
        assertTrue(holyArrs.reachable.value)

        val cover = tune.album!!.thumbnails.single().url
        assertTrue("right" !in cover)
        assertEquals(10, client.get(cover).bodyAsBytes().size)
        assertEquals(HttpStatusCode.NotFound, client.get(cover.replace(Regex("/[0-9a-f]{32}/"), "/guess/")).status)

        library.arrived = true
        shelf.sync(force = true)
        assertEquals(listOf("Tune", "Rare", "Common"), shelf.current()!!.albums.flatMap { it.tracks }.map { it.title })

        // Out of reach, the list stays, here and after the app has been closed.
        library.down = true
        holyArrs.refresh()
        shelf.sync(force = true)
        assertEquals(2, shelf.current()!!.albums.size)
        assertEquals(2, SpottyFlyCollection(dir / "shelf", { listOf(HOLYARRS_ID) }, { null }, scope).current()!!.albums.size)
    }

    @Test
    fun `a file HolyArrs has no type for is told by its name`() = run { holyArrs ->
        library.kind = ContentType.Application.OctetStream
        library.named = "attachment; filename=\"01 Tune.ogg\""
        val found = assertNotNull(holyArrs.find(song("Tune", "First", 200_000)))
        assertEquals("ogg", found.container)
        assertEquals("audio/ogg", client.get(found.url).headers["Content-Type"])
        // A name with other letters than plain ones is written another way.
        library.named = "attachment; filename*=utf-8''01%20T%C3%BCne.opus"
        assertEquals("ogg", assertNotNull(holyArrs.find(song("Tune", "First", 200_000))).container)
        library.named = "attachment; filename=\"01 Tune.wma\""
        assertNull(holyArrs.find(song("Tune", "First", 200_000)))
    }

    @Test
    fun `a file whose name gives nothing away is told by how it begins`() = run { holyArrs ->
        library.kind = ContentType.Application.OctetStream
        library.named = "attachment; filename=\"01 Tune\""
        assertNull(holyArrs.find(song("Tune", "First", 200_000)))
        "fLaC".encodeToByteArray().copyInto(library.sound)
        val found = assertNotNull(holyArrs.find(song("Tune", "First", 200_000)))
        assertEquals("flac", found.copy.codec)
        assertEquals("audio/flac", client.get(found.url).headers["Content-Type"])
    }

    @Test
    fun `files are known by their first bytes`() {
        fun of(vararg bytes: Int) = sniffedType(ByteArray(bytes.size) { bytes[it].toByte() })
        assertEquals("audio/mpeg", of(0xff, 0xfb, 0x90, 0))
        assertEquals("audio/aac", of(0xff, 0xf1, 0x50, 0))
        assertEquals("audio/mp4", sniffedType("\u0000\u0000\u0000 ftypM4A ".encodeToByteArray()))
        // Windows Media, which this phone can't play.
        assertNull(of(0x30, 0x26, 0xb2, 0x75))
        assertNull(of())
    }

    @Test
    fun `ids given to its songs say where they are`() {
        assertEquals(null, holyPlace("holyarrs:album:3"))
        assertEquals(null, holyPlace("4uLU6hMCjMI75M1A2tKUQC"))
        val place = assertNotNull(holyPlace("holyarrs:song:5:1:2:7"))
        assertEquals(listOf(5, 1, "2:7"), listOf(place.artist, place.album, place.at))
        val nothing: CombinedLibrary? = null
        assertEquals(HOLYARRS_ID, nothing.holderOf("holyarrs:song:5:1:2:7"))
        assertEquals(null, nothing.holderOf("spotify"))
    }

    @Test
    fun `nothing is asked about an artist it hasn't got or while it is away`() = run { holyArrs ->
        assertNull(holyArrs.find(song("Tune", "First", 200_000, artist = "Somebody Else")))
        assertNull(holyArrs.find(song("Rare", "Second", 100_000)))
        library.down = true
        assertTrue(!holyArrs.refresh())
        val before = library.titleCalls
        assertNull(holyArrs.find(song("Tune", "First", 200_000)))
        assertEquals(before, library.titleCalls)
        assertTrue(library.asked.isEmpty())
    }

    @Test
    fun `a missing song has its album asked for once and is handed over when it comes`() = run { holyArrs ->
        val came = mutableListOf<String>()
        holyArrs.onArrived = { songs, _ -> came += songs.map { it.id } }
        holyArrs.wish(song("Rare", "Second (Deluxe Edition)", 100_000))
        holyArrs.wish(song("Common", "Second (Deluxe Edition)", 90_000))
        holyArrs.step()
        assertEquals(1, library.asked.size)
        assertTrue("\"mbid:band\"" in library.asked.single() && "[\"two\"]" in library.asked.single())
        assertEquals(HolyStage.Waiting, holyArrs.wishes.value.single().stage)
        assertEquals(setOf("Rare", "Common"), holyArrs.awaited())
        holyArrs.step()
        assertEquals(emptyList(), came)

        // Still being waited for after the app has been closed.
        assertEquals(setOf("Rare", "Common"), holyArrs().awaited())

        library.arrived = true
        holyArrs.step()
        assertEquals(listOf("Rare", "Common"), came)
        assertEquals(HolyStage.Arrived, holyArrs.wishes.value.single().stage)
        assertEquals(emptySet(), holyArrs.awaited())
        assertNotNull(holyArrs.find(song("Rare", "Second (Deluxe Edition)", 100_000)))
        holyArrs.step()
        assertEquals(2, came.size)
        assertEquals(1, library.asked.size)

        // It stays in the list for a week after coming.
        time += 6 * 24 * 60 * 60_000L
        holyArrs.step()
        assertEquals(1, holyArrs.wishes.value.size)
        time += 2 * 24 * 60 * 60_000L
        holyArrs.step()
        assertEquals(emptyList(), holyArrs.wishes.value)
    }

    @Test
    fun `what can't be matched is said and not asked for`() = run { holyArrs ->
        holyArrs.wish(song("Unheard", "Nowhere", 200_000))
        holyArrs.wish(song("Other", "Second", 123_000))
        holyArrs.wish(song("Anything", "Album", 100_000, artist = "Nobody"))
        holyArrs.step()
        holyArrs.wishAlbum("The Example Band", "Live Thing", "", null)
        holyArrs.step()
        assertEquals(
            mapOf("Album" to HolySnag.NoArtist, "Nowhere" to HolySnag.NoAlbum, "Second" to HolySnag.NoSong, "Live Thing" to HolySnag.LeftOut),
            holyArrs.wishes.value.associate { it.album to it.snag },
        )
        assertTrue(library.asked.isEmpty())
        assertEquals(emptySet(), holyArrs.awaited())
    }

    @Test
    fun `the weekly limit puts requests off rather than losing them`() = run { holyArrs ->
        library.limit = true
        holyArrs.wish(song("Rare", "Second", 100_000))
        holyArrs.step()
        assertEquals(HolySnag.Limit, holyArrs.wishes.value.single().snag)
        library.limit = false
        holyArrs.step()
        assertTrue(library.asked.isEmpty())
        time += 3_600_001
        holyArrs.step()
        assertEquals(1, library.asked.size)
    }

    /** Against a real server, when one is given: HOLYARRS_URL, and HOLYARRS_KEY_FILE holding its key. */
    @Test
    fun `it works with a real HolyArrs`() = runBlocking {
        val address = System.getenv("HOLYARRS_URL") ?: return@runBlocking
        val key = java.io.File(System.getenv("HOLYARRS_KEY_FILE")).readText().trim()
        val holyArrs = holyArrs()
        println("LIVE connect ${holyArrs.connect(address, key)}")
        val by = "Kevin MacLeod"
        for ((title, millis) in listOf("Double Polka" to 222_000L, "Dvorak Polka" to 105_000L, "Glee Club Polka" to 207_000L)) {
            val start = System.nanoTime()
            val found = holyArrs.find(song(title, "Polka! Polka! Polka!", millis, by))
            val took = (System.nanoTime() - start) / 1_000_000
            println("LIVE $title: ${found?.copy} in $took ms, ${found?.let { client.get(it.url).bodyAsBytes().size }} bytes")
        }
        val album = System.getenv("HOLYARRS_ALBUM") ?: return@runBlocking
        holyArrs.wishAlbum(by, album, "", null)
        holyArrs.step()
        println("LIVE asked ${holyArrs.wishes.value.map { listOf(it.album, it.stage, it.snag, it.mbid, it.held, it.total) }}")
        holyArrs.step()
        println("LIVE looked ${holyArrs.wishes.value.map { listOf(it.album, it.stage, it.snag, it.held, it.total) }}")
    }

    /** Stands in for the network: whatever goes by way of it arrives at the library. */
    private fun tailnet(address: String): SpottyFlyTailnet {
        val engine = object : SpottyFlyTailnetEngine {
            override val joined = true
            override fun start(authKey: String) = object : SpottyFlyTailnetEngine.Link {
                override fun proxy(target: String) = 1
                override fun stop() {}
            }
            override fun forget() {}
        }
        return SpottyFlyTailnet(engine) {
            HttpClient().apply {
                plugin(HttpSend).intercept { request ->
                    request.url.port = address.substringAfterLast(':').toInt()
                    execute(request)
                }
            }
        }
    }

    @Test
    fun `out of reach directly, it is reached over Tailscale`() = runBlocking<Unit> {
        val address = library.address()
        try {
            val holyArrs = SpottyFlyHolyArrs(
                client, dir, CoroutineScope(Dispatchers.Default), preferredPort = 0, away = tailnet(address),
            )
            // Nothing listens there, as with a home address once away from home.
            assertEquals(HolyCheck.Ok, holyArrs.connect("http://127.0.0.1:1", "right"))
            assertTrue(holyArrs.reachable.value)
            assertTrue(holyArrs.overTailscale.value)
            assertNotNull(holyArrs.find(song("Tune", "First", 200_000)))
            // Home again: the direct way answers, and is taken.
            assertEquals(HolyCheck.Ok, holyArrs.connect(address, "right"))
            assertEquals(false, holyArrs.overTailscale.value)
        } finally {
            library.server.stop(0, 0)
        }
    }
}
