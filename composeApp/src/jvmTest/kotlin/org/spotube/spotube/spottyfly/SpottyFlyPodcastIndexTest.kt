/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val INDEX = """{"status":"true","feeds":[
  {"title":"Both","author":"A","url":"http://example.org/both/","image":""},
  {"title":"Only Index","author":"B","url":"https://example.org/index.xml","artwork":"https://example.org/a.jpg"},
  {"title":"Gone","author":"C","url":"https://example.org/gone.xml","dead":1}
]}"""
private const val APPLE = """{"results":[{"collectionName":"Both","artistName":"A","feedUrl":"https://example.org/both"}]}"""

class SpottyFlyPodcastIndexTest {
    private fun dir() = Files.createTempDirectory("sf-index").toOkioPath()

    @Test
    fun requestsAreSignedAsTheDirectoryAsks() = runTest {
        // sha1 of "aB3$#x1700000000"
        assertEquals("86bdec2cc44c244bd47081f1613780d0c3be1d3c", indexSignature("aB3", "\$#x", 1_700_000_000))
    }

    @Test
    fun aRefusedKeyIsNotKept() = runTest {
        val file = dir() / "podcastindex.json"
        var status = HttpStatusCode.Unauthorized
        val index = SpottyFlyPodcastIndex(HttpClient(MockEngine { respond(INDEX, status) }), file)

        assertEquals(IndexCheck.Refused, index.connect("key", "secret"))
        assertFalse(index.account.value.ready)

        status = HttpStatusCode.OK
        assertEquals(IndexCheck.Ok, index.connect(" key ", " secret "))
        assertEquals(IndexAccount("key", "secret"), index.account.value)
        assertTrue(FileSystem.SYSTEM.exists(file))

        index.disconnect()
        assertFalse(SpottyFlyPodcastIndex(HttpClient(), file).account.value.ready)
    }

    @Test
    fun onlyTheDirectoriesSwitchedOnAreAskedAndRepeatsAreDropped() = runTest {
        val folder = dir()
        val asked = mutableListOf<String>()
        val client = HttpClient(MockEngine { request ->
            asked += request.url.host
            respond(if (request.url.host == "itunes.apple.com") APPLE else INDEX)
        })
        val index = SpottyFlyPodcastIndex(client, folder / "podcastindex.json")
        val broadcast = SpottyFlyBroadcast(client, folder / "broadcast.json", index = index)

        // No key yet, so only Apple.
        assertEquals(listOf("Both"), broadcast.shows("both")?.map { it.title })
        assertEquals(listOf("itunes.apple.com"), asked)

        index.connect("key", "secret")
        assertEquals(listOf("Both", "Only Index"), broadcast.shows("both")?.map { it.title })

        asked.clear()
        broadcast.searchApple(false)
        assertEquals(listOf("Both", "Only Index"), broadcast.shows("both")?.map { it.title })
        assertEquals(emptyList(), broadcast.popularShows(null))
        assertEquals(listOf("api.podcastindex.org"), asked)

        asked.clear()
        broadcast.searchPodcastIndex(false)
        assertEquals(emptyList(), broadcast.shows("both"))
        assertEquals(emptyList(), asked)
    }
}
