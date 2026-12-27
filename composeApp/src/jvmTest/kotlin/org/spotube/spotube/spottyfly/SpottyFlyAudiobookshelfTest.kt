/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpottyFlyAudiobookshelfTest {
    @Test
    fun `a bare home address gets http and a name on the internet https`() {
        assertEquals("http://192.0.2.10:13378", serverAddress(" 192.0.2.10:13378/ "))
        assertEquals("http://books.local", serverAddress("books.local"))
        assertEquals("https://books.example.org/shelf", serverAddress("books.example.org/shelf"))
        assertEquals("http://books.example.org", serverAddress("http://books.example.org"))
    }

    @Test
    fun `the player is given a lasting address and a run out sign-in is renewed on the way`() = runBlocking {
        // A server whose sign-in can be made to run out.
        var current = "first"
        var renewals = 0
        val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
            routing {
                post("/login") {
                    call.respondText("""{"user":{"accessToken":"first","refreshToken":"again"}}""", ContentType.Application.Json)
                }
                post("/auth/refresh") {
                    renewals++
                    current = "second"
                    call.respondText("""{"user":{"accessToken":"second","refreshToken":"once more"}}""", ContentType.Application.Json)
                }
                get("/api/items/{id}") {
                    if (call.request.headers["Authorization"] != "Bearer $current") return@get call.respond(HttpStatusCode.Unauthorized)
                    call.respondText(
                        """{"media":{"tracks":[{"ino":"7","title":"01 - Start.mp3","duration":90.5},{"ino":"8","title":"02 - End.mp3","duration":60}]}}""",
                        ContentType.Application.Json,
                    )
                }
                get("/api/items/{id}/file/{ino}") {
                    if (call.request.headers["Authorization"] != "Bearer $current") return@get call.respond(HttpStatusCode.Unauthorized)
                    call.respondText("sound ${call.parameters["ino"]} ${call.request.headers["Range"]}")
                }
            }
        }
        server.start(wait = false)
        val address = "http://127.0.0.1:${server.engine.resolvedConnectors().first().port}"
        val dir = Files.createTempDirectory("shelf").toOkioPath()
        val client = HttpClient()
        try {
            val shelf = SpottyFlyAudiobookshelf(client, dir / "shelf.json", CoroutineScope(Dispatchers.Default), preferredPort = 0)
            assertEquals(ShelfSignIn.Ok, shelf.signIn(address, "someone", "their words"))
            val saved = FileSystem.SYSTEM.read(dir / "shelf.json") { readUtf8() }
            assertTrue("their words" !in saved)

            val chapters = shelf.chapters(Book("abs:book-1", "A Book", "", ""))!!
            assertEquals(listOf("01 - Start", "02 - End"), chapters.map { it.title })
            assertEquals("$address/api/items/book-1/file/7", chapters[0].url)

            val played = shelf.playAddress(chapters[0].url)!!
            assertTrue("first" !in played && address !in played)
            assertEquals(chapters[0].url, shelf.chapterAddress(played))

            current = "gone"
            val answer = client.get(played) { header("Range", "bytes=5-") }
            assertEquals("sound 7 bytes=5-", answer.bodyAsText())
            assertEquals(1, renewals)

            val guessed = played.replaceFirst(Regex("/[0-9a-f]{32}/"), "/0/")
            assertEquals(HttpStatusCode.NotFound, client.get(guessed).status)
            assertNull(shelf.playAddress("https://example.org/episode.mp3"))

            shelf.signOut()
            assertEquals(HttpStatusCode.Unauthorized, client.get(played).status)
        } finally {
            client.close()
            server.stop(0, 0)
        }
    }
}
