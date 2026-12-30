package org.spotube.spotube.spottyfly

import io.ktor.client.HttpClient
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.routing.route
import io.ktor.http.content.OutgoingContent
import io.ktor.server.routing.RoutingCall
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs

class SpottyFlyUpdaterTest {
    @Test
    fun fetchesOnlyNewerBuilds() = runBlocking {
        val apk = ByteArray(300_000) { (it % 251).toByte() }
        var downloads = 0
        var port = 0
        var hiccups = 0
        val server = embeddedServer(CIO, port = 0) {
            routing {
                suspend fun RoutingCall.redirect(to: String) {
                    response.header(HttpHeaders.Location, to)
                    respond(HttpStatusCode.Found)
                }
                route("/releases/latest") { handle { call.redirect("/releases/tag/test-9") } }
                // Fails once, then works.
                route("/shy/latest") { handle {
                    if (hiccups++ == 0) call.respond(HttpStatusCode.BadGateway)
                    else call.redirect("/releases/tag/test-9")
                } }
                route("/shy/download/test-9/spottyfly.apk") { handle { call.redirect("/storage") } }
                route("/releases/download/test-9/spottyfly.apk") { handle { call.redirect("http://localhost:$port/storage") } }
                route("/storage") { handle {
                    if (call.request.local.method == HttpMethod.Head) {
                        call.respond(object : OutgoingContent.NoContent() {
                            override val contentLength = apk.size.toLong()
                        })
                    } else {
                        downloads++
                        call.respondBytes(apk)
                    }
                } }
            }
        }.start()
        port = server.engine.resolvedConnectors().first().port
        val dir = createTempDirectory().toOkioPath() / "update"
        fun updater(build: Int, path: String = "releases") =
            SpottyFlyUpdater(HttpClient(), dir, build, "http://127.0.0.1:$port/$path", retryMillis = 10)
        try {
            val shy = updater(7, "shy")
            shy.check(mayDownload = false)
            assertEquals(SpottyFlyUpdate.Waiting(9), shy.state.value)

            val missing = updater(7, "nothing")
            missing.check(true)
            assertEquals(SpottyFlyUpdate.Failed, missing.state.value)

            val mobile = updater(7)
            mobile.check(mayDownload = false)
            assertEquals(SpottyFlyUpdate.Waiting(9), mobile.state.value)
            assertEquals(0, downloads)

            val older = updater(7)
            older.check(true)
            val ready = assertIs<SpottyFlyUpdate.Ready>(older.state.value)
            assertContentEquals(apk, FileSystem.SYSTEM.read(ready.file) { readByteArray() })

            // Already fetched: not downloaded again.
            older.check(true)
            assertEquals(1, downloads)

            val updated = updater(9)
            updated.check(true)
            assertEquals(SpottyFlyUpdate.Current, updated.state.value)
            assertEquals(false, FileSystem.SYSTEM.exists(ready.file))
        } finally {
            server.stop()
        }
    }
}
