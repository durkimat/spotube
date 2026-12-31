/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import okio.SYSTEM
import okio.Path
import okio.FileSystem
import okio.ByteString.Companion.encodeUtf8
import kotlinx.serialization.json.Json
import org.spotube.plugin_interfaces.plugin_apis.lyrics.LyricsAttribution
import org.spotube.plugin_interfaces.plugin_apis.lyrics.LyricsResponse
import kotlinx.coroutines.flow.first
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeoutOrNull
import org.spotube.plugin_interfaces.plugin_apis.metadata.artist.MetadataArtist
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.audioplayer.QueueEntry
import org.spotube.spotube.modules.plugin.PluginAbility
import org.spotube.spotube.modules.plugin.PluginManager
import org.spotube.spotube.modules.plugin.PluginManagerStates

private const val SOURCE_MILLIS = 10_000L

/**
 * Asks [sources] in order and stops at the first answer ranked [best]; otherwise gives the highest
 * ranked, the earlier one on a tie. A source that fails or hangs is passed over, and its error is
 * only raised if no other source had anything.
 */
internal suspend fun <S, T : Any> firstBest(sources: List<S>, best: Int, rank: (T) -> Int, ask: suspend (S) -> T?): T? {
    var found: T? = null
    var error: Exception? = null
    for (source in sources) {
        val answer = try {
            withTimeoutOrNull(SOURCE_MILLIS) { ask(source) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.withTag("SpottyFly").w(e) { "A lyrics source failed" }
            error = e
            null
        } ?: continue
        val score = rank(answer)
        if (score > 0 && score > (found?.let(rank) ?: 0)) found = answer
        if (score >= best) break
    }
    return found ?: error?.let { throw it }
}

/**
 * What to ask the lyrics sources about [entry], or null for what has no words to find. A song on the
 * phone is described from its tags; radio, podcasts and books are left alone.
 */
internal fun spottyFlyLyricsTrack(entry: QueueEntry?): MetadataTrack? = when (entry) {
    null -> null
    is QueueEntry.StreamingTrack -> entry.track
    is QueueEntry.LocalTrack -> entry.songDetails()
}

private fun QueueEntry.LocalTrack.songDetails(): MetadataTrack? {
    if (url.startsWith("http") || art != null || album == LIVE_RADIO) return null
    var title = name
    var by = artists.filter { it.isNotBlank() && it != "<unknown>" }
    // An untagged file is usually named "Artist - Title".
    if (by.isEmpty() && " - " in name) {
        by = listOf(name.substringBefore(" - ").trim())
        title = name.substringAfter(" - ").trim()
    }
    if (by.isEmpty()) return null
    return MetadataTrack(
        id = "phone:$url", title = title, durationMs = duration,
        trackNumber = null, discNumber = null,
        artists = by.map { MetadataArtist.Basic(id = "", name = it, thumbnails = emptyList(), externalUri = null) },
        // Left out: the sources want their own spelling of an album or nothing, and tags rarely match it.
        album = null,
        thumbnails = null, explicit = null, popularity = null, isrcCode = null, externalUri = null,
    )
}

/** Ticket adverts that words copied from the Genius website carry, sometimes run into a line. */
private val TICKETS = Regex("""(?:See [^\n]{1,60}? Live\s*)?Get tickets as low as \S*\d(?:\s*You might also like)?""")
private val EMBED = Regex("""\d+Embed\s*$""")

internal fun LyricsResponse.withoutAdverts(): LyricsResponse {
    fun clean(text: String) = text.replace(TICKETS, "\n").trim()
    return copy(
        syncedLyrics = syncedLyrics?.mapNotNull { line ->
            if (!TICKETS.containsMatchIn(line.text)) return@mapNotNull line
            // Its timed pieces would bring the advert back, so only the line's own timing is kept.
            clean(line.text).replace('\n', ' ').takeIf { it.isNotEmpty() }?.let { line.copy(text = it, syllables = null) }
        },
        plainLyrics = plainLyrics?.replace(EMBED, "")?.let { words ->
            if (TICKETS.containsMatchIn(words)) clean(words).replace(Regex("\n{3,}"), "\n\n") else words
        },
    )
}

/** Lyrics from the sources the user switched on, in their order: synced words beat plain ones. */
class SpottyFlyLyrics(
    private val prefs: SpottyFlyPrefs,
    private val plugins: PluginManager,
    private val services: SpottyFlyBackupServices,
    /** Where words are saved, so they can be read with no connection. */
    private val saved: SpottyFlyLyricsStore,
    private val online: () -> Boolean,
) {
    val order: StateFlow<List<SpottyFlySource>?> get() = prefs.lyricsSources

    /** The words for [track]: the saved ones where nothing better can be had, or had quickly. */
    suspend fun fetch(track: MetadataTrack): LyricsResponse? = find(track)?.withoutAdverts()

    private suspend fun find(track: MetadataTrack): LyricsResponse? {
        val key = key(track) ?: return null
        val kept = saved.read(key)
        // Timed words are as good as it gets, so they aren't asked for again.
        if (kept != null && (rank(kept) == 2 || !online())) return kept
        val found = try {
            ask(track)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return kept ?: throw e
        }
        if (found == null || rank(found) == 0) return kept ?: found
        saved.write(key, found)
        return found
    }

    /** Fetches and saves the words of songs that are on the phone, asking about each only once. */
    suspend fun keep(tracks: List<MetadataTrack>) {
        plugins.state.first { it is PluginManagerStates.Data }
        for (track in tracks) {
            if (!online()) return
            val key = key(track) ?: continue
            if (saved.tried(key)) continue
            try {
                val found = ask(track)
                if (found != null && rank(found) > 0) saved.write(key, found) else saved.none(key)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.withTag("SpottyFly").d(e) { "Couldn't save the words for a download" }
            }
        }
    }

    /** Different sources, or a different order, are a different answer. */
    private fun key(track: MetadataTrack): String? = sources()?.let { ids -> "${track.id} $ids" }

    private fun sources(): List<String>? = (plugins.state.value as? PluginManagerStates.Data)?.let { state ->
        // The selected plugin leads, as it does for music.
        val main = state.selectedPlugins[PluginAbility.LYRICS]?.id
        listOfNotNull(main) + prefs.lyricsSources.value.orEmpty().filter { it.on && it.id != main }.map { it.id }
    }

    private fun rank(words: LyricsResponse) =
        if (!words.syncedLyrics.isNullOrEmpty()) 2 else if (!words.plainLyrics.isNullOrEmpty()) 1 else 0

    private suspend fun ask(track: MetadataTrack): LyricsResponse? = (plugins.state.value as? PluginManagerStates.Data)?.let { state ->
        firstBest(
            sources().orEmpty().mapNotNull { id -> state.plugins.firstOrNull { it.id == id && PluginAbility.LYRICS in it.abilities } },
            best = 2,
            rank = ::rank,
        ) { plugin ->
            // A source that sends no credit is still named at the foot of its words.
            services.one(plugin)?.use { lyricsAPI.getLyrics(track) }?.let {
                if (it.attribution == null) it.copy(attribution = LyricsAttribution(plugin.name)) else it
            }
        }
    }
}

/** Saved words, a file for each song; an empty file notes that none were found. */
class SpottyFlyLyricsStore(private val dir: Path, private val fileSystem: FileSystem = FileSystem.SYSTEM) {
    private val json = Json { ignoreUnknownKeys = true }

    private fun file(key: String) = dir / (key.encodeUtf8().sha256().hex() + ".json")

    fun tried(key: String) = fileSystem.exists(file(key))

    fun read(key: String): LyricsResponse? = runCatching {
        json.decodeFromString(LyricsResponse.serializer(), fileSystem.read(file(key)) { readUtf8() })
    }.getOrNull()

    fun write(key: String, words: LyricsResponse) = put(key, json.encodeToString(LyricsResponse.serializer(), words))

    fun none(key: String) = put(key, "")

    private fun put(key: String, text: String) {
        runCatching {
            fileSystem.createDirectories(dir)
            fileSystem.write(file(key)) { writeUtf8(text) }
        }.onFailure { Logger.withTag("SpottyFly").w(it) { "Couldn't save the words" } }
    }
}
