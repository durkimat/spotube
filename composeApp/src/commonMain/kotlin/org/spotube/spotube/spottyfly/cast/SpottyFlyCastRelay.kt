/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly.cast

import io.ktor.utils.io.readAvailable
import io.ktor.client.request.prepareGet
import io.ktor.utils.io.writeFully
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.SYSTEM
import okio.use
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

/** Seekable by byte range, sent as it is, and fine to stream: what DLNA players look for. */
internal const val DLNA_FEATURES = "DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000"

/**
 * Hands the songs being cast to the receiver. The app's own song server answers only this phone (and
 * also carries remote control), so it isn't opened to the network; this serves nothing but the songs
 * it was asked to, under addresses that can't be guessed, and only while casting.
 */
class SpottyFlyCastRelay(private val client: HttpClient) {
    /** Token to the song's source and the type to call it. */
    private val songs = MutableStateFlow<Map<String, Pair<String, String>>>(emptyMap())
    private var server: EmbeddedServer<*, *>? = null
    private var port = 0
    private val starting = Mutex()

    /** The content type of the song at [source], or null if a receiver couldn't play it as one file. */
    suspend fun contentType(source: String): String? {
        if (!source.startsWith("http")) return fileType(source.toPath())
        val response = client.head(source)
        // Many radio servers only answer a real request; it is dropped once the headers are in.
        val header = if (response.status.value in 200..299) response.headers[HttpHeaders.ContentType].orEmpty()
        else client.prepareGet(source).execute {
            if (it.status.value in 200..299) it.headers[HttpHeaders.ContentType].orEmpty() else null
        } ?: return null
        val type = header.substringBefore(';').trim().lowercase()
        return when {
            "mpegurl" in type || "dash" in type -> null
            type == "audio/x-m4a" || type == "audio/m4a" || type == "video/mp4" -> "audio/mp4"
            type == "audio/mp3" -> "audio/mpeg"
            type.startsWith("audio/") -> type
            else -> sniff(source) ?: "audio/mpeg"
        }
    }

    private fun fileType(file: Path): String? = runCatching {
        FileSystem.SYSTEM.openReadOnly(file).use { handle ->
            val head = ByteArray(16)
            val read = handle.read(0, head, 0, head.size)
            audioType(head.copyOf(read.coerceAtLeast(0)))
        }
    }.getOrNull()

    /** What the first few bytes say the song is. */
    private suspend fun sniff(source: String): String? = runCatching {
        client.prepareGet(source) { header(HttpHeaders.Range, "bytes=0-15") }.execute { response ->
            val head = ByteArray(16)
            val channel = response.bodyAsChannel()
            var read = 0
            while (read < head.size) {
                val more = channel.readAvailable(head, read, head.size - read)
                if (more < 0) break
                read += more
            }
            audioType(head.copyOf(read))
        }
    }.getOrNull()

    /** An address on [host] (this phone, as the receiver sees it) that serves [source], a URL or a file here. */
    suspend fun address(host: String, source: String, contentType: String): String {
        start()
        val token = Random.Default.nextBytes(16).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
        // The one playing and the one before are enough; older addresses stop working.
        songs.update { held -> held.entries.toList().takeLast(1).associate { it.key to it.value } + (token to (source to contentType)) }
        val extension = when (contentType) {
            "audio/mp4" -> "m4a"
            "audio/webm" -> "webm"
            "audio/ogg", "audio/opus" -> "ogg"
            "audio/flac", "audio/x-flac" -> "flac"
            "audio/wav", "audio/x-wav", "audio/wave", "audio/vnd.wave" -> "wav"
            "audio/aac", "audio/vnd.dlna.adts", "audio/x-aac", "audio/aacp" -> "aac"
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
        val (source, contentType) = songs.value[call.parameters["file"]?.substringBefore('.')]
            ?: return call.respond(HttpStatusCode.NotFound)
        val headOnly = call.request.httpMethod == HttpMethod.Head
        // For the troubleshooting log: a receiver that never asks can't reach the phone.
        Logger.withTag("SpottyFly").i {
            "The receiver asked for a song: ${call.request.httpMethod.value} range=${call.request.headers[HttpHeaders.Range]} " +
                "as ${call.request.headers[HttpHeaders.UserAgent]}"
        }
        if (!source.startsWith("http")) return serveFile(call, source.toPath(), ContentType.parse(contentType))
        client.prepareRequest(source) {
            method = call.request.httpMethod
            call.request.headers[HttpHeaders.Range]?.let { header(HttpHeaders.Range, it) }
        }.execute { response ->
            for (name in listOf(HttpHeaders.ContentRange, HttpHeaders.AcceptRanges)) {
                response.headers[name]?.let { call.response.header(name, it) }
            }
            // What DLNA receivers expect to see on something they can seek in.
            call.response.header("transferMode.dlna.org", "Streaming")
            call.response.header("contentFeatures.dlna.org", DLNA_FEATURES)
            val type = if (response.status.value in 200..299) ContentType.parse(contentType)
            else response.headers[HttpHeaders.ContentType]?.let(ContentType::parse)
            Logger.withTag("SpottyFly").i {
                "Answering the receiver: ${response.status.value}, $type, ${response.contentLength()} bytes"
            }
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

    /** An ordinary M4A made on this phone, whole or the part asked for. */
    private suspend fun serveFile(call: ApplicationCall, file: Path, type: ContentType) {
        val size = FileSystem.SYSTEM.metadataOrNull(file)?.size ?: return call.respond(HttpStatusCode.NotFound)
        val asked = call.request.headers[HttpHeaders.Range]?.let { Regex("bytes=(\\d*)-(\\d*)").matchEntire(it.trim()) }
        val first = asked?.groupValues?.get(1)?.toLongOrNull()
        val last = asked?.groupValues?.get(2)?.toLongOrNull()
        // "bytes=-500" is the last 500.
        val from = first ?: last?.let { (size - it).coerceAtLeast(0) } ?: 0
        val to = if (first != null) minOf(last ?: (size - 1), size - 1) else size - 1
        val part = first != null || last != null
        if (part && (from > to || from >= size)) {
            call.response.header(HttpHeaders.ContentRange, "bytes */$size")
            return call.respond(HttpStatusCode.RequestedRangeNotSatisfiable)
        }
        val status = if (part) HttpStatusCode.PartialContent else HttpStatusCode.OK
        val length = to - from + 1
        call.response.header(HttpHeaders.AcceptRanges, "bytes")
        if (part) call.response.header(HttpHeaders.ContentRange, "bytes $from-$to/$size")
        call.response.header("transferMode.dlna.org", "Streaming")
        call.response.header("contentFeatures.dlna.org", DLNA_FEATURES)
        Logger.withTag("SpottyFly").i { "Answering the receiver: ${status.value}, $type, $length of $size bytes" }
        if (call.request.httpMethod == HttpMethod.Head) {
            call.response.header(HttpHeaders.ContentLength, length.toString())
            call.response.header(HttpHeaders.ContentType, type.toString())
            return call.respond(status)
        }
        call.respondBytesWriter(type, status, length) {
            FileSystem.SYSTEM.openReadOnly(file).use { handle ->
                val chunk = ByteArray(64 * 1024)
                var at = from
                while (at <= to) {
                    val read = handle.read(at, chunk, 0, minOf(chunk.size.toLong(), to - at + 1).toInt())
                    if (read <= 0) break
                    writeFully(chunk, 0, read)
                    at += read
                }
            }
        }
    }
}

internal fun audioType(head: ByteArray): String? {
    fun at(from: Int, text: String) =
        head.size >= from + text.length && text.indices.all { head[from + it] == text[it].code.toByte() }
    return when {
        at(4, "ftyp") -> "audio/mp4"
        at(0, "fLaC") -> "audio/flac"
        at(0, "RIFF") && at(8, "WAVE") -> "audio/wav"
        at(0, "OggS") -> "audio/ogg"
        head.size >= 4 && head[0] == 0x1A.toByte() && head[1] == 0x45.toByte() &&
            head[2] == 0xDF.toByte() && head[3] == 0xA3.toByte() -> "audio/webm"
        at(0, "ID3") -> "audio/mpeg"
        head.size >= 2 && head[0] == 0xFF.toByte() && (head[1].toInt() and 0xF6) == 0xF0 -> "audio/aac"
        head.size >= 2 && head[0] == 0xFF.toByte() && (head[1].toInt() and 0xE0) == 0xE0 -> "audio/mpeg"
        else -> null
    }
}
