/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import co.touchlab.kermit.Logger
import io.ktor.client.HttpClient
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.contentLength
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.ByteString.Companion.encodeUtf8
import okio.FileSystem
import okio.Path
import okio.buffer
import okio.use

/** An episode or chapter kept on the phone. */
@Serializable
internal data class Kept(
    val url: String,
    val title: String,
    val seconds: Long,
    val origin: Origin,
    /** Where it comes in its podcast or book, so that kept ones play in order. */
    val order: Int,
    val file: String,
    val bytes: Long,
    /** As the feed had them; empty on ones saved before these were kept. */
    val date: String = "",
    val season: Int = 0,
    val number: Int = 0,
    val about: String = "",
    /** Downloaded by itself, as one of a followed podcast's newest, so it may be tidied away. */
    val auto: Boolean = false,
)

/** How one that was asked for is getting on; [percent] is null until the size is known. */
internal data class Fetching(val percent: Int? = null, val failed: Boolean = false, val originId: String = "")

private val json = Json { ignoreUnknownKeys = true }
private val ENDINGS = setOf("mp3", "m4a", "mp4", "aac", "ogg", "opus", "flac", "wav")

internal fun episodeFileName(url: String): String {
    val ending = url.substringBefore('?').substringBefore('#').substringAfterLast('/').substringAfterLast('.', "").lowercase()
    return url.encodeUtf8().sha1().hex() + "." + (ending.takeIf { it in ENDINGS } ?: "mp3")
}

/** Saves podcast episodes and audiobook chapters, one at a time, and knows where each went. */
internal class SpottyFlyEpisodes(
    private val client: HttpClient,
    val folder: Path,
    private val scope: CoroutineScope,
    /** False when the connection is one the listener doesn't want downloads on. */
    private val allowed: () -> Boolean = { true },
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
    /** Another address to ask for [String] by, for what needs signing in to; null for everything else. */
    private val relayed: (String) -> String? = { null },
    private val unrelayed: (String) -> String? = { null },
    /** False when downloads may take no more space. */
    private val room: suspend () -> Boolean = { true },
    /** Told what the listener removes or stops, by podcast or book. */
    private val dismissed: (String, Set<String>) -> Unit = { _, _ -> },
) {
    private val index = folder / "kept.json"
    private val _kept = MutableStateFlow(
        runCatching { json.decodeFromString<List<Kept>>(fileSystem.read(index) { readUtf8() }) }.getOrDefault(emptyList())
            .filter { fileSystem.exists(folder / it.file) }
    )
    val kept: StateFlow<List<Kept>> = _kept.asStateFlow()
    private val _fetching = MutableStateFlow<Map<String, Fetching>>(emptyMap())
    val fetching: StateFlow<Map<String, Fetching>> = _fetching.asStateFlow()
    private val oneAtATime = Mutex()
    /** Those on their way that nobody asked for by hand. */
    private val automatic = MutableStateFlow<Set<String>>(emptySet())

    /** What to give the player for [url]: the kept file if there is one. */
    fun playAddress(url: String): String =
        _kept.value.firstOrNull { it.url == url }?.let { (folder / it.file).toString() } ?: relayed(url) ?: url

    /** The address something is known by, whether the player was given that or the kept file. */
    fun webAddress(address: String): String =
        if (address.startsWith("http")) unrelayed(address) ?: address
        else _kept.value.firstOrNull { (folder / it.file).toString() == address }?.url ?: address

    fun keep(origin: Origin, episode: Episode, order: Int) = keepAll(origin, listOf(episode to order))

    /** Saves each of these (with its place in the podcast or book) that isn't saved or on its way. */
    fun keepAll(origin: Origin, episodes: List<Pair<Episode, Int>>) {
        // Asked for by hand, so no longer something to be tidied away.
        val asked = episodes.mapTo(HashSet()) { it.first.url }
        automatic.update { it - asked }
        if (_kept.value.any { it.auto && it.url in asked }) {
            _kept.update { all -> all.map { if (it.url in asked) it.copy(auto = false) else it } }
            save()
        }
        queue(origin, episodes)
    }

    /** As [keepAll], for those downloaded by themselves; returns once they have all arrived or failed. */
    suspend fun keepByItself(origin: Origin, episodes: List<Pair<Episode, Int>>) {
        val new = queue(origin, episodes, byItself = true)
        new?.join()
    }

    private fun queue(origin: Origin, episodes: List<Pair<Episode, Int>>, byItself: Boolean = false): Job? {
        val have = _kept.value.mapTo(HashSet()) { it.url }
        val new = episodes.filter { (episode) -> episode.url !in have && _fetching.value[episode.url]?.failed != false }
        if (new.isEmpty()) return null
        if (byItself) automatic.update { it + new.map { (episode) -> episode.url } }
        _fetching.update { it + new.associate { (episode) -> episode.url to Fetching(originId = origin.id) } }
        val from = origin.copy(urls = emptyList(), marks = emptyMap())
        // Taken in turn one by one, so that something else asked for doesn't wait for the whole lot.
        return scope.launch { for ((episode, order) in new) oneAtATime.withLock { fetch(from, episode, order) } }
    }

    /** What the saved ones take up. */
    fun bytes(): Long = _kept.value.sumOf { it.bytes }

    /** Gives up on any of these still waiting or arriving; what is already saved stays. */
    fun stop(urls: Set<String>) {
        _fetching.value.filterKeys { it in urls }.entries.groupBy({ it.value.originId }, { it.key })
            .forEach { (origin, stopped) -> dismissed(origin, stopped.toSet()) }
        _fetching.update { it - urls }
    }

    /** Gives up on the ones [originId] was downloading by itself. */
    fun stopByItself(originId: String) = _fetching.update { all ->
        all.filterNot { (url, fetching) -> fetching.originId == originId && url in automatic.value }
    }

    /** The listener's removing: what goes this way isn't downloaded again by itself. */
    fun remove(urls: Set<String>) {
        stop(urls)
        _kept.value.filter { it.url in urls }.groupBy({ it.origin.id }, { it.url })
            .forEach { (origin, removed) -> dismissed(origin, removed.toSet()) }
        tidyAway(urls)
    }

    /** Removes these without it counting as the listener's wish. */
    fun tidyAway(urls: Set<String>) {
        _fetching.update { it - urls }
        val (gone, stay) = _kept.value.partition { it.url in urls }
        _kept.value = stay
        save()
        gone.forEach { runCatching { fileSystem.delete(folder / it.file) } }
    }

    private suspend fun fetch(origin: Origin, episode: Episode, order: Int) {
        val url = episode.url
        // Taken off the list while it waited its turn.
        if (url !in _fetching.value) return
        // No room: the rest of the queue would only meet the same answer.
        if (!room()) {
            _fetching.update { all -> all.filterValues { it.failed } }
            return
        }
        val name = episodeFileName(url)
        val part = folder / "$name.part"
        try {
            check(allowed()) { "Not on this connection" }
            fileSystem.createDirectories(folder)
            var bytes = 0L
            client.prepareGet(relayed(url) ?: url).execute { response ->
                check(response.status.isSuccess()) { "The server answered ${response.status.value}" }
                val size = response.contentLength()
                val channel = response.bodyAsChannel()
                val buffer = ByteArray(64 * 1024)
                fileSystem.sink(part).buffer().use { sink ->
                    while (url in _fetching.value) {
                        val read = channel.readAvailable(buffer, 0, buffer.size)
                        if (read < 0) break
                        sink.write(buffer, 0, read)
                        bytes += read
                        val percent = size?.takeIf { it > 0 }?.let { (bytes * 100 / it).toInt().coerceAtMost(99) }
                        if (_fetching.value[url]?.percent != percent) _fetching.update { it + (url to Fetching(percent, originId = origin.id)) }
                    }
                }
                check(url !in _fetching.value || (bytes > 0 && (size == null || bytes >= size))) { "It arrived incomplete" }
            }
            if (url in _fetching.value) {
                fileSystem.atomicMove(part, folder / name)
                _kept.update {
                    it + Kept(
                        url, episode.title, episode.seconds, origin, order, name, bytes,
                        episode.date, episode.season, episode.number, episode.about.take(2_000), auto = url in automatic.value,
                    )
                }
                save()
                _fetching.update { it - url }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.withTag("SpottyFly").w(e) { "Couldn't save an episode" }
            _fetching.update { if (url in it) it + (url to Fetching(failed = true, originId = origin.id)) else it }
        } finally {
            runCatching { fileSystem.delete(part) }
        }
    }

    private fun save() {
        runCatching {
            fileSystem.createDirectories(folder)
            fileSystem.write(index) { writeUtf8(json.encodeToString(_kept.value)) }
        }
    }
}
