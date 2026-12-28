/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.content.TextContent
import kotlin.time.Clock
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.*

data class SpottyFlySpeaker(
    val id: String,
    val name: String,
    val playing: Boolean,
    val volume: Int?,
    val nowPlaying: String?,
    /** How the phone reaches it, or null for one of Music Assistant's. */
    val kind: String? = null,
    /** Where its own volume scale ends. */
    val volumeTop: Int = 100,
)

/** What a song is called, for finding it in Music Assistant. */
data class SpottyFlySong(
    val title: String,
    val artists: List<String>,
    val link: String?,
    /** Where this phone's own song server has the audio. */
    val source: String? = null,
    val artwork: String? = null,
    /** A broadcast that never ends, so it can't be fetched whole or converted. */
    val live: Boolean = false,
    /** Where to take it up from: a part-heard episode or chapter. */
    val startMs: Long = 0,
)

class SpottyFlyMusicAssistantError(val status: Int, message: String) : Exception(message)

/** Just enough of Music Assistant's HTTP API to choose a speaker and play songs on it. */
class SpottyFlyMusicAssistant(
    private val client: HttpClient,
    private val server: () -> Pair<String, String>,
) {
    private val json = Json { ignoreUnknownKeys = true }

    private suspend fun call(command: String, args: JsonObjectBuilder.() -> Unit = {}): JsonElement {
        val (address, token) = server()
        val body = buildJsonObject {
            put("message_id", "spottyfly")
            put("command", command)
            putJsonObject("args", args)
        }
        val response = client.post(spottyFlyServerUrl(address) + "/api") {
            header(HttpHeaders.Authorization, "Bearer " + token.trim())
            setBody(TextContent(body.toString(), ContentType.Application.Json))
        }
        val text = response.bodyAsText()
        if (response.status.value !in 200..299) {
            val detail = runCatching { json.parseToJsonElement(text).jsonObject.string("details") }.getOrNull()
            throw SpottyFlyMusicAssistantError(response.status.value, detail ?: "HTTP ${response.status.value}")
        }
        return if (text.isBlank()) JsonNull else json.parseToJsonElement(text)
    }

    suspend fun speakers(): List<SpottyFlySpeaker> = call("players/all").jsonArray.map { it.jsonObject }
        .filter { it.flag("available") != false && it.flag("enabled") != false && it.flag("hide_in_ui") != true }
        .map { player ->
            val media = player["current_media"] as? JsonObject
            SpottyFlySpeaker(
                id = player.string("player_id").orEmpty(),
                name = player.string("name").orEmpty(),
                playing = player.string("playback_state") == "playing",
                volume = (player["volume_level"] as? JsonPrimitive)?.intOrNull,
                nowPlaying = media?.string("title")?.let { title ->
                    listOfNotNull(title, media.string("artist")).joinToString(" - ")
                },
            )
        }
        .sortedBy { it.name.lowercase() }

    /** A closely matching track in Music Assistant's sources, or null. */
    suspend fun find(song: SpottyFlySong): String? {
        val result = call("music/search") {
            put("search_query", listOfNotNull(song.artists.firstOrNull(), song.title).joinToString(" - "))
            putJsonArray("media_types") { add("track") }
            put("limit", 8)
        }
        val tracks = (result.jsonObject["tracks"] as? JsonArray).orEmpty().map { it.jsonObject }
        val wanted = simplified(song.title)
        val artists = song.artists.map { simplified(it) }
        return tracks.firstOrNull { track ->
            simplified(track.string("name").orEmpty()) == wanted &&
                (artists.isEmpty() || (track["artists"] as? JsonArray).orEmpty()
                    .any { simplified(it.jsonObject.string("name").orEmpty()) in artists })
        }?.string("uri")
    }

    suspend fun play(speaker: String, uris: List<String>, replace: Boolean) {
        call("player_queues/play_media") {
            put("queue_id", speaker)
            putJsonArray("media") { uris.forEach { add(it) } }
            put("option", if (replace) "replace" else "add")
        }
    }

    suspend fun seek(speaker: String, positionMs: Long) {
        call("players/cmd/seek") {
            put("player_id", speaker)
            put("position", (positionMs / 1000).toInt())
        }
    }

    /** What [speaker]'s list is on, and how far into it. */
    suspend fun place(speaker: String, nowSeconds: Double = Clock.System.now().toEpochMilliseconds() / 1000.0): SpottyFlyAssistantPlace? {
        val queue = call("player_queues/get") { put("queue_id", speaker) } as? JsonObject ?: return null
        val name = (queue["current_item"] as? JsonObject)?.string("name") ?: return null
        val playing = queue.string("state") == "playing"
        var seconds = queue.number("elapsed_time") ?: return null
        // The time is as of when it was last noted.
        val noted = queue.number("elapsed_time_last_updated")
        if (playing && noted != null) seconds += (nowSeconds - noted).coerceIn(0.0, 30.0)
        return SpottyFlyAssistantPlace(name, (seconds * 1000).toLong(), playing)
    }

    suspend fun playPause(speaker: String) = command("play_pause", speaker)
    suspend fun next(speaker: String) = command("next", speaker)
    suspend fun previous(speaker: String) = command("previous", speaker)
    suspend fun stop(speaker: String) = command("stop", speaker)

    suspend fun setVolume(speaker: String, level: Int) {
        call("players/cmd/volume_set") {
            put("player_id", speaker)
            put("volume_level", level.coerceIn(0, 100))
        }
    }

    private suspend fun command(name: String, speaker: String) {
        call("players/cmd/$name") { put("player_id", speaker) }
    }

    private fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.number(key: String) = (this[key] as? JsonPrimitive)?.doubleOrNull
    private fun JsonObject.flag(key: String) = (this[key] as? JsonPrimitive)?.booleanOrNull

    private fun simplified(name: String) = name.lowercase().filter { it.isLetterOrDigit() }
}

data class SpottyFlyAssistantPlace(val name: String, val positionMs: Long, val playing: Boolean) {
    /** Music Assistant names a song "Artist - Title". */
    fun isAt(song: SpottyFlySong): Boolean {
        fun plain(text: String) = text.lowercase().filter { it.isLetterOrDigit() }
        return plain(song.title).let { it.isNotEmpty() && plain(name).endsWith(it) }
    }
}

/** Accepts "192.168.1.5", "homeassistant.local:8095" or a whole web address. */
internal fun spottyFlyServerUrl(typed: String): String {
    val address = typed.trim().trimEnd('/')
    if ("://" in address) return address
    return "http://" + if (':' in address) address else "$address:8095"
}

private val SPOTIFY_TRACK = Regex("""(?:open\.spotify\.com/(?:intl-[a-zA-Z-]+/)?track/|spotify:track:)([A-Za-z0-9]{22})""")

/** The exact address Music Assistant knows a song by, when its link says which it is. */
internal fun spottyFlyDirectUri(link: String?): String? =
    link?.let { SPOTIFY_TRACK.find(it) }?.let { "spotify://track/" + it.groupValues[1] }
