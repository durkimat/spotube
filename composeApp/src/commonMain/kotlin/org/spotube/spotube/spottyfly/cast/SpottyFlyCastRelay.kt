/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly.cast

import co.touchlab.kermit.Logger
import io.ktor.client.HttpClient
import io.ktor.client.request.head
import io.ktor.client.request.header
import io.ktor.client.request.prepareRequest
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentLength
import io.ktor.server.application.ApplicationCall
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.httpMethod
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytesWriter
import io.ktor.server.routing.get
import io.ktor.server.routing.head
import io.ktor.server.routing.routing
import io.ktor.utils.io.copyTo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.random.Random

/**
 * Hands the songs being cast to the receiver. The app's own song server answers only this phone (and
 * also carries remote control), so it isn't opened to the network; this serves nothing but the songs
 * it was asked to, under addresses that can't be guessed, and only while casting.
 */
class SpottyFlyCastRelay(private val client: HttpClient) {
    private val songs = MutableStateFlow<Map<String, String>>(emptyMap())
    private var server: EmbeddedServer<*, *>? = null
    private var port = 0
    private val starting = Mutex()

    /** The content type of the song at [source], or null if a receiver couldn't play it as one file. */
    suspend fun contentType(source: String): String? {
        val response = client.head(source)
        if (response.status.value !in 200..299) return null
        val type = response.headers[HttpHeaders.ContentType]?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        return when {
            "mpegurl" in type || "dash" in type -> null
            type == "audio/x-m4a" || type == "audio/m4a" || type == "video/mp4" -> "audio/mp4"
            type == "audio/mp3" -> "audio/mpeg"
            type.startsWith("audio/") -> type
            else -> "audio/mpeg"
        }
    }

    /** An address on [host] (this phone, as the receiver sees it) that serves [source]. */
    suspend fun address(host: String, source: String, contentType: String): String {
        start()
        val token = Random.Default.nextBytes(16).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
        // The one playing and the one before are enough; older addresses stop working.
        songs.update { held -> held.entries.toList().takeLast(1).associate { it.key to it.value } + (token to source) }
        val extension = when (contentType) {
            "audio/mp4" -> "m4a"
            "audio/webm" -> "webm"
            "audio/ogg", "audio/opus" -> "ogg"
            "audio/flac", "audio/x-flac" -> "flac"
            "audio/wav", "audio/x-wav" -> "wav"
            else -> "mp3"
        }
        val written = if (':' in host) "[$host]" else host
        return "http://$written:$port/cast/$token.$extension"
    }

    suspend fun stop() = starting.withLock {
        songs.value = emptyMap()
        server?.stop(gracePeriodMillis = 100, timeoutMillis = 500)
        server = null
    }

    private suspend fun start() = starting.withLock {
        if (server != null) return@withLock
        val started = embeddedServer(CIO, host = "0.0.0.0", port = 0) {
            routing {
                get("/cast/{file}") { serve(call) }
                head("/cast/{file}") { serve(call) }
            }
        }
        started.startSuspend(wait = false)
        port = started.engine.resolvedConnectors().first().port
        server = started
    }

    private suspend fun serve(call: ApplicationCall) {
        val source = songs.value[call.parameters["file"]?.substringBefore('.')]
            ?: return call.respond(HttpStatusCode.NotFound)
        val headOnly = call.request.httpMethod == HttpMethod.Head
        // For the troubleshooting log: a receiver that never asks can't reach the phone.
        Logger.withTag("SpottyFly").i {
            "The receiver asked for a song: ${call.request.httpMethod.value} range=${call.request.headers[HttpHeaders.Range]}"
        }
        client.prepareRequest(source) {
            method = call.request.httpMethod
            call.request.headers[HttpHeaders.Range]?.let { header(HttpHeaders.Range, it) }
        }.execute { response ->
            for (name in listOf(HttpHeaders.ContentRange, HttpHeaders.AcceptRanges)) {
                response.headers[name]?.let { call.response.header(name, it) }
            }
            // What DLNA receivers expect to see on something they can seek in.
            call.response.header("transferMode.dlna.org", "Streaming")
            call.response.header("contentFeatures.dlna.org", "DLNA.ORG_OP=01;DLNA.ORG_CI=0")
            val type = response.headers[HttpHeaders.ContentType]?.let(ContentType::parse)
            if (headOnly) {
                response.contentLength()?.let { call.response.header(HttpHeaders.ContentLength, it.toString()) }
                type?.let { call.response.header(HttpHeaders.ContentType, it.toString()) }
                call.respond(response.status)
            } else {
                call.respondBytesWriter(type, response.status, response.contentLength()) {
                    response.bodyAsChannel().copyTo(this)
                }
            }
        }
    }
}
