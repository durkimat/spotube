package org.spotube.spotube.spottyfly

import io.ktor.client.HttpClient
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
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
        val server = embeddedServer(CIO, port = 0) {
            routing {
                get("/latest") {
                    call.respondText(
                        """{"tag_name":"test-9","assets":[{"name":"notes.md","url":"x","size":1},
                            {"name":"spottyfly-test.apk","url":"http://127.0.0.1:$port/asset","size":${apk.size}}]}""",
                        ContentType.Application.Json,
                    )
                }
                get("/asset") {
                    call.response.header(HttpHeaders.Location, "http://localhost:$port/storage")
                    call.respond(HttpStatusCode.Found)
                }
                get("/storage") {
                    downloads++
                    call.respondBytes(apk)
                }
            }
        }.start()
        port = server.engine.resolvedConnectors().first().port
        val dir = createTempDirectory().toOkioPath() / "update"
        fun updater(build: Int, path: String = "latest") =
            SpottyFlyUpdater(HttpClient(), dir, build, "http://127.0.0.1:$port/$path")
        try {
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
