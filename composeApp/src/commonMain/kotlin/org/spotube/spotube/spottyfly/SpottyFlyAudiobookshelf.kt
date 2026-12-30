/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import co.touchlab.kermit.Logger
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentLength
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.httpMethod
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytesWriter
import io.ktor.server.routing.get
import io.ktor.server.routing.head
import io.ktor.server.routing.routing
import io.ktor.utils.io.copyTo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okio.FileSystem
import okio.Path
import okio.SYSTEM
import org.spotube.spotube.core.server.startServerWithPortFallback
import kotlin.random.Random

/** The listener's own Audiobookshelf server. The password is never kept, only what it was swapped for. */
@Serializable
internal data class ShelfAccount(
    val server: String = "",
    val user: String = "",
    val access: String = "",
    val refresh: String = "",
    /** Part of every address this phone hands its own player, so other apps can't guess them. */
    val key: String = "",
) {
    val signedIn get() = access.isNotEmpty()
}

internal const val SHELF_SOURCE_ID = "audiobookshelf"
internal const val SHELF_NAME = "Audiobookshelf"

internal enum class ShelfSignIn { Ok, Refused, Unreachable }

private const val SHELF_PORT = 14790
internal const val SHELF_ID = "abs:"

/**
 * Books from Audiobookshelf. Its sign-ins run out after an hour, so the player is never given one:
 * it asks this phone, on an address that doesn't change, and the current sign-in is added on the way.
 */
internal class SpottyFlyAudiobookshelf(
    private val client: HttpClient,
    private val file: Path,
    private val scope: CoroutineScope,
    private val preferredPort: Int = SHELF_PORT,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
) {
    private val _account = MutableStateFlow(
        runCatching { json.decodeFromString<ShelfAccount>(fileSystem.read(file) { readUtf8() }) }
            .getOrDefault(ShelfAccount())
    )
    val account: StateFlow<ShelfAccount> = _account.asStateFlow()
    private var port = preferredPort
    private var serving = false
    private val starting = Mutex()
    private val renewing = Mutex()

    init {
        // Something queued before the app was closed can be played straight away.
        if (_account.value.signedIn) scope.launch { serve() }
    }

    fun owns(bookId: String) = bookId.startsWith(SHELF_ID)

    suspend fun signIn(address: String, user: String, password: String): ShelfSignIn {
        val server = serverAddress(address)
        val answer = try {
            val response = client.request("$server/login") {
                method = HttpMethod.Post
                header("x-return-tokens", "true")
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject { put("username", user.trim()); put("password", password) }.toString())
            }
            if (response.status == HttpStatusCode.Unauthorized || response.status == HttpStatusCode.Forbidden) {
                return ShelfSignIn.Refused
            }
            if (!response.status.isSuccess()) return ShelfSignIn.Unreachable
            json.parseToJsonElement(response.bodyAsText())["user"]
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.withTag("SpottyFly").w { "Couldn't reach Audiobookshelf: ${e::class.simpleName}" }
            return ShelfSignIn.Unreachable
        }
        // Servers from before tokens ran out answer with one lasting token.
        val access = answer["accessToken"].text().ifEmpty { answer["token"].text() }
        if (access.isEmpty()) return ShelfSignIn.Unreachable
        val key = _account.value.key.ifEmpty {
            Random.Default.nextBytes(16).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
        }
        keep(ShelfAccount(server, user.trim(), access, answer["refreshToken"].text(), key))
        serve()
        return ShelfSignIn.Ok
    }

    /** The server's address is remembered, so that places in its books still match on signing in again. */
    fun signOut() = keep(_account.value.copy(access = "", refresh = ""))

    /** Every book in every library, by title; null if the server can't be asked. */
    suspend fun books(): List<Book>? {
        val libraries = ask("/api/libraries")?.get("libraries") as? JsonArray ?: return null
        val ids = libraries.filter { it["mediaType"].text() == "book" }.map { it["id"].text() }
        return ids.flatMap { id ->
            val items = ask("/api/libraries/$id/items?limit=0&minified=1") ?: return null
            parseShelfBooks(items, ::coverAddress)
        }.sortedBy { it.title.lowercase() }
    }

    /** The book's audio files, in order, each by its address on the server. */
    suspend fun chapters(book: Book): List<Episode>? {
        val id = book.id.removePrefix(SHELF_ID)
        val item = ask("/api/items/$id?expanded=1") ?: return null
        return parseShelfTracks(item, "${_account.value.server}/api/items/$id/file/", book.title)
    }

    /** What to give the player for a chapter on the server, or null for any other address. */
    fun playAddress(url: String): String? {
        val server = _account.value.server
        if (server.isEmpty() || !url.startsWith("$server/api/items/")) return null
        val match = Regex("([^/?]+)/file/([^/?]+)").matchEntire(url.removePrefix("$server/api/items/")) ?: return null
        return "${base()}/file/${match.groupValues[1]}/${match.groupValues[2]}"
    }

    /** The server's address for something the player was given, or null if it isn't one of ours. */
    fun chapterAddress(address: String): String? {
        val account = _account.value
        if (account.key.isEmpty()) return null
        val match = Regex("http://127\\.0\\.0\\.1:\\d+/${account.key}/file/([^/?]+)/([^/?]+)").matchEntire(address)
            ?: return null
        return "${account.server}/api/items/${match.groupValues[1]}/file/${match.groupValues[2]}"
    }

    private fun coverAddress(item: String) = "${base()}/cover/$item"

    private fun base() = "http://127.0.0.1:$port/${_account.value.key}"

    private fun keep(account: ShelfAccount) {
        _account.value = account
        runCatching {
            file.parent?.let { fileSystem.createDirectories(it) }
            fileSystem.write(file) { writeUtf8(json.encodeToString(ShelfAccount.serializer(), account)) }
        }.onFailure { Logger.withTag("SpottyFly").w(it) { "Couldn't save the Audiobookshelf sign-in" } }
    }

    private suspend fun ask(path: String): JsonElement? = try {
        withSignIn(path, HttpMethod.Get, null) { response ->
            if (response.status.isSuccess()) json.parseToJsonElement(response.bodyAsText()) else null
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Logger.withTag("SpottyFly").w { "Audiobookshelf didn't answer: ${e::class.simpleName}" }
        null
    }

    /** Asks for [path] signed in, renewing the sign-in once if the server says it has run out. */
    private suspend fun <T> withSignIn(path: String, how: HttpMethod, range: String?, use: suspend (HttpResponse) -> T): T {
        suspend fun once(account: ShelfAccount, again: Boolean): Pair<Boolean, T?> =
            client.prepareRequest(account.server + path) {
                method = how
                header(HttpHeaders.Authorization, "Bearer ${account.access}")
                range?.let { header(HttpHeaders.Range, it) }
            }.execute { response ->
                if (again && response.status == HttpStatusCode.Unauthorized) true to null
                else false to use(response)
            }

        val before = _account.value
        val (ranOut, answer) = once(before, again = true)
        @Suppress("UNCHECKED_CAST")
        if (!ranOut) return answer as T
        renew(before.access)
        @Suppress("UNCHECKED_CAST")
        return once(_account.value, again = false).second as T
    }

    /** The token used for renewing only works once, so only one renewal happens at a time. */
    private suspend fun renew(stale: String) = renewing.withLock {
        val account = _account.value
        if (account.access != stale) return@withLock
        if (account.refresh.isEmpty()) return@withLock signOut()
        val response = client.request("${account.server}/auth/refresh") {
            method = HttpMethod.Post
            header("x-refresh-token", account.refresh)
        }
        if (response.status == HttpStatusCode.Unauthorized || response.status == HttpStatusCode.Forbidden) {
            return@withLock signOut()
        }
        if (!response.status.isSuccess()) return@withLock
        val user = json.parseToJsonElement(response.bodyAsText())["user"]
        val access = user["accessToken"].text()
        if (access.isNotEmpty()) {
            keep(account.copy(access = access, refresh = user["refreshToken"].text().ifEmpty { account.refresh }))
        }
    }

    private suspend fun serve() = starting.withLock {
        if (serving) return@withLock
        runCatching {
            // Only this phone can reach it.
            startServerWithPortFallback("127.0.0.1", preferredPort) {
                routing {
                    get("/{key}/file/{item}/{ino}") { pass(call) }
                    head("/{key}/file/{item}/{ino}") { pass(call) }
                    get("/{key}/cover/{item}") { pass(call) }
                }
            }
        }.onSuccess {
            port = it.port
            serving = true
        }.onFailure { Logger.withTag("SpottyFly").w(it) { "Couldn't start the Audiobookshelf relay" } }
    }

    private suspend fun pass(call: ApplicationCall) {
        val account = _account.value
        val item = call.parameters["item"].orEmpty()
        val ino = call.parameters["ino"]
        val plain = Regex("[A-Za-z0-9_-]+")
        if (call.parameters["key"] != account.key || !plain.matches(item) || (ino != null && !plain.matches(ino))) {
            return call.respond(HttpStatusCode.NotFound)
        }
        if (!account.signedIn) return call.respond(HttpStatusCode.Unauthorized)
        val path = if (ino == null) "/api/items/$item/cover" else "/api/items/$item/file/$ino"
        val how = call.request.httpMethod
        withSignIn(path, how, call.request.headers[HttpHeaders.Range]) { response ->
            for (name in listOf(HttpHeaders.ContentRange, HttpHeaders.AcceptRanges)) {
                response.headers[name]?.let { call.response.header(name, it) }
            }
            val type = response.contentType()
            if (how == HttpMethod.Head) {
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

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
    }
}

/** What was typed, as an address: a bare home address gets http, a bare name on the internet https. */
internal fun serverAddress(typed: String): String {
    val address = typed.trim().trimEnd('/')
    if (address.isEmpty() || "://" in address) return address
    val host = address.substringBefore('/')
    val name = host.substringBefore(':')
    val atHome = ':' in host || '.' !in name || name.endsWith(".local") || Regex("[0-9.]+").matches(name)
    return if (atHome) "http://$address" else "https://$address"
}

internal fun parseShelfBooks(answer: JsonElement, cover: (String) -> String): List<Book> =
    (answer["results"] as? JsonArray).orEmpty().mapNotNull { item ->
        val id = item["id"].text()
        val media = item["media"]
        val title = media["metadata"]["title"].text()
        if (id.isEmpty() || title.isEmpty()) return@mapNotNull null
        val minutes = (media["duration"].number() / 60).toLong()
        Book(
            SHELF_ID + id, title, media["metadata"]["authorName"].text(),
            when {
                minutes >= 60 -> "${minutes / 60} hr ${minutes % 60} min"
                minutes > 0 -> "$minutes min"
                else -> ""
            },
            if (media["coverPath"].text().isEmpty()) "" else cover(id),
        )
    }

internal fun parseShelfTracks(item: JsonElement, address: String, book: String): List<Episode> {
    val tracks = (item["media"]["tracks"] as? JsonArray).orEmpty()
    // The server counts chapters from the start of the book, whichever file they fall in.
    val chapters = (item["media"]["chapters"] as? JsonArray).orEmpty().map {
        Triple(it["title"].text(), (it["start"].number() * 1000).toLong(), (it["end"].number() * 1000).toLong())
    }
    var before = 0L
    return tracks.mapNotNull { track ->
        val ino = track["ino"].text()
        if (ino.isEmpty()) return@mapNotNull null
        val name = track["title"].text().substringBeforeLast('.').ifEmpty { book }
        val length = (track["duration"].number() * 1000).toLong()
        val start = track["startOffset"]?.number()?.let { (it * 1000).toLong() } ?: before
        before = start + length
        val marks = chapters.mapNotNull { (title, from, to) ->
            val a = maxOf(from, start)
            val b = minOf(to, start + length)
            // A second or two over a file's edge is the files and the chapters not quite agreeing.
            if (b - a < SLIVER_MILLIS) null else Mark(title.ifEmpty { name }, a - start, b - start)
        }
        Episode(if (tracks.size == 1) book else name, address + ino, track["duration"].number().toLong(), marks = marks)
    }
}

private const val SLIVER_MILLIS = 3_000L

private operator fun JsonElement?.get(name: String): JsonElement? = (this as? JsonObject)?.get(name)

private fun JsonElement?.text(): String = (this as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()

private fun JsonElement?.number(): Double = (this as? JsonPrimitive)?.content?.toDoubleOrNull() ?: 0.0
