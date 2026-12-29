/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okio.ByteString.Companion.encodeUtf8
import okio.FileSystem
import okio.Path
import okio.SYSTEM
import kotlin.time.Clock

/** The listener's own key to Podcast Index. Its terms forbid one built into an open-source app. */
@Serializable
internal data class IndexAccount(val key: String = "", val secret: String = "") {
    val ready get() = key.isNotEmpty() && secret.isNotEmpty()
}

/** What came of trying a key. */
internal enum class IndexCheck { Ok, Refused, Unreachable }

internal const val PODCAST_INDEX_SIGN_UP = "https://api.podcastindex.org/"

private const val SEARCH = "https://api.podcastindex.org/api/1.0/search/byterm"
private const val TRENDING = "https://api.podcastindex.org/api/1.0/podcasts/trending"
private const val TRENDING_COUNT = 200
// Searches episodes' names and descriptions too, despite its name.
private const val EPISODES = "https://api.podcastindex.org/api/1.0/search/byperson"
// The directory can't be asked by country, so it is asked for English.
private const val ENGLISH = "en,en-gb,en-us,en-au,en-ca,en-ie,en-nz"
private val json = Json { ignoreUnknownKeys = true }

/** Search of podcastindex.org, an open directory of podcasts, with the listener's own key. */
internal class SpottyFlyPodcastIndex(
    private val client: HttpClient,
    private val file: Path,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
    private val now: () -> Long = { Clock.System.now().epochSeconds },
) {
    private val _account = MutableStateFlow(
        runCatching { json.decodeFromString<IndexAccount>(fileSystem.read(file) { readUtf8() }) }.getOrDefault(IndexAccount())
    )
    val account: StateFlow<IndexAccount> = _account.asStateFlow()

    /** Tries the key, and keeps it unless the directory turns it down. */
    suspend fun connect(key: String, secret: String): IndexCheck {
        val tried = IndexAccount(key.trim(), secret.trim())
        if (!tried.ready) return IndexCheck.Refused
        val (check, _) = searching(tried, "podcast")
        if (check == IndexCheck.Ok) keep(tried)
        return check
    }

    fun disconnect() = keep(IndexAccount())

    /** Null when it can't be asked. */
    suspend fun search(term: String): List<Show>? {
        val account = _account.value
        if (!account.ready) return null
        return searching(account, term).second?.let(::parseIndexShows)
    }

    /** What is trending in [categories], given by the directory's numbers, or overall; null when it can't be asked. */
    suspend fun trending(categories: String?): List<Show>? {
        val account = _account.value
        if (!account.ready) return null
        return ask(account, TRENDING) {
            parameter("max", TRENDING_COUNT.toString())
            parameter("lang", ENGLISH)
            if (categories != null) parameter("cat", categories)
        }.second?.let(::parseIndexShows)
    }

    /** Episodes mentioning [term]; null when it can't be asked. */
    suspend fun episodes(term: String): List<EpisodeFind>? {
        val account = _account.value
        if (!account.ready) return null
        return ask(account, EPISODES) {
            parameter("q", term)
            parameter("max", "100")
            parameter("fulltext", "")
        }.second?.let(::parseIndexEpisodes)
    }

    private suspend fun searching(account: IndexAccount, term: String) = ask(account, SEARCH) {
        parameter("q", term)
        parameter("max", "25")
    }

    private suspend fun ask(
        account: IndexAccount,
        url: String,
        query: HttpRequestBuilder.() -> Unit,
    ): Pair<IndexCheck, String?> = try {
        val time = now()
        val response = client.get(url) {
            header(HttpHeaders.UserAgent, "SpottyFly/1.0")
            header("X-Auth-Date", time.toString())
            header("X-Auth-Key", account.key)
            header(HttpHeaders.Authorization, indexSignature(account.key, account.secret, time))
            query()
        }
        when {
            response.status.isSuccess() -> IndexCheck.Ok to response.bodyAsText()
            // 400 is what a key or secret with a letter wrong can get, as well as 401.
            response.status.value in listOf(400, 401, 403) -> IndexCheck.Refused to null
            else -> IndexCheck.Unreachable to null
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        IndexCheck.Unreachable to null
    }

    private fun keep(next: IndexAccount) {
        _account.value = next
        runCatching {
            file.parent?.let(fileSystem::createDirectories)
            fileSystem.write(file) { writeUtf8(json.encodeToString(IndexAccount.serializer(), next)) }
        }
    }
}

/** How Podcast Index wants each request signed. */
internal fun indexSignature(key: String, secret: String, time: Long): String = "$key$secret$time".encodeUtf8().sha1().hex()

internal fun parseIndexShows(text: String): List<Show> {
    val feeds = runCatching { (json.parseToJsonElement(text) as JsonObject)["feeds"] as JsonArray }.getOrNull()
        ?: return emptyList()
    return feeds.mapNotNull { element ->
        val o = element as? JsonObject ?: return@mapNotNull null
        fun text(name: String) = (o[name] as? JsonPrimitive)?.content?.trim().orEmpty()
        val feed = text("url")
        // "dead" marks a feed that has stopped answering.
        if (!feed.startsWith("http") || text("dead") == "1") null
        else Show(
            text("title"), text("author"), feed,
            text("image").ifEmpty { text("artwork") }.takeIf { it.startsWith("http") }.orEmpty(),
        )
    }
}

/** The answers of several directories taken in turn, so each one's best are near the top, without repeats. */
internal fun mergeShows(answers: List<List<Show>>): List<Show> {
    fun address(show: Show) = show.feed.substringAfter("://").trimEnd('/').lowercase()
    fun name(show: Show) = show.title.trim().lowercase() + "\n" + show.author.trim().lowercase()
    val addresses = mutableSetOf<String>()
    val names = mutableSetOf<String>()
    return (0 until (answers.maxOfOrNull { it.size } ?: 0))
        .flatMap { at -> answers.mapNotNull { it.getOrNull(at) } }
        .filter { show ->
            val new = address(show) !in addresses && name(show) !in names
            if (new) {
                addresses += address(show)
                names += name(show)
            }
            new
        }
}
