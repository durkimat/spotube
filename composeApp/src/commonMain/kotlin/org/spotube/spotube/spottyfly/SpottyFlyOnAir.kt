/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.audioplayer.QueueEntry
import org.spotube.spotube.core.audioplayer.StreamText

/**
 * What the live station being heard says is on. [match] is set only when that is surely one song of
 * the listener's sources; [said] is the station's own words.
 */
internal data class OnAir(
    val url: String,
    val station: String,
    val said: String = "",
    val match: MetadataTrack? = null,
    val looking: Boolean = false,
)

internal fun isLiveRadio(entry: QueueEntry?): Boolean =
    entry is QueueEntry.LocalTrack && entry.album == LIVE_RADIO && entry.url.startsWith("http")

/** Stations write "Artist - Title" or the other way about, so both are tried. */
internal fun radioWanted(said: String): List<Wanted> {
    val parts = said.split(Regex("""\s+[-–—]\s+"""), limit = 2).map { it.trim() }
    if (parts.size < 2 || parts.any { it.isEmpty() }) return emptyList()
    return listOf(Wanted(parts[1], parts[0]), Wanted(parts[0], parts[1]))
}

/** Planet Radio's stations give an address to ask about the song, in place of its name. */
private val PLANET = Regex("""^https://listenapi\.planetradio\.co\.uk/api[0-9.]+/eventdata/(-?[0-9]+)$""")

internal fun isSongDetails(link: String) = PLANET.matches(link)

/** A negative number is the gap between songs, so there is nothing to ask. */
internal fun hasSong(link: String) = PLANET.find(link)?.groupValues?.get(1)?.startsWith("-") == false

internal fun songDetails(answer: String): Wanted? = runCatching {
    val fields = Json.parseToJsonElement(answer).jsonObject
    fun text(name: String) = fields[name]?.jsonPrimitive?.content?.trim().orEmpty()
    Wanted(text("eventSongTitle"), text("eventSongArtist"))
        .takeIf { text("eventType") == "Song" && it.title.isNotEmpty() && it.artist.isNotEmpty() }
}.getOrNull()

/** BBC streams carry no text; the address names the station, which the BBC's own player service can be asked about. */
private val BBC = Regex("""^https?://(?:[a-z0-9.-]+\.akamaized\.net|stream\.live\.vc\.bbcmedia\.co\.uk)/.*?(bbc_[a-z0-9_]+)""")

internal fun bbcNowPlaying(url: String): String? = BBC.find(url)?.groupValues?.get(1)?.let {
    "https://rms.api.bbc.co.uk/v2/services/$it/segments/latest?experience=domestic&offset=0&limit=2"
}

/** The music marked as playing now; there is none during speech. */
internal fun bbcSong(answer: String): Wanted? = runCatching {
    Json.parseToJsonElement(answer).jsonObject.getValue("data").jsonArray.map { it.jsonObject }
        .firstOrNull {
            it["segment_type"]?.jsonPrimitive?.content == "music" &&
                it["offset"]?.jsonObject?.get("now_playing")?.jsonPrimitive?.booleanOrNull == true
        }
        ?.getValue("titles")?.jsonObject?.let { titles ->
            fun text(name: String) = titles[name]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            Wanted(text("secondary"), text("primary")).takeIf { it.title.isNotEmpty() && it.artist.isNotEmpty() }
        }
}.getOrNull()

private val BBC_EVERY = 45.seconds

internal class SpottyFlyOnAir(
    private val entry: Flow<QueueEntry?>,
    private val text: Flow<StreamText?>,
    /** Fetches the address a station gave for its song. */
    private val ask: suspend (String) -> String?,
    private val find: suspend (Wanted) -> MetadataTrack?,
    private val scope: CoroutineScope,
    /** A station that has to be asked is only asked while it can be heard. */
    private val playing: Flow<Boolean> = flowOf(true),
) {
    private val _now = MutableStateFlow<OnAir?>(null)
    val now: StateFlow<OnAir?> = _now.asStateFlow()

    /** What the listener said a station's words really meant, null meaning none of the songs. */
    private val corrected = mutableMapOf<String, MetadataTrack?>()

    fun start() {
        scope.launch {
            combine(entry.map { it.takeIf(::isLiveRadio) as QueueEntry.LocalTrack? }, text) { station, heard ->
                station?.let {
                    // A station that is asked about its songs isn't restarted by anything its stream says.
                    val told = heard?.takeIf { text -> text.url == it.url && bbcNowPlaying(it.url) == null }
                    Triple(it.url, it.name, told)
                }
            }.distinctUntilChanged().collectLatest { heard ->
                if (heard == null) _now.value = null
                else bbcNowPlaying(heard.first)?.let { follow(heard.first, heard.second, it) }
                    ?: read(heard.first, heard.second, heard.third)
            }
        }
    }

    fun correct(said: String, track: MetadataTrack?) {
        corrected[said] = track
        _now.value?.takeIf { it.said == said }?.let { _now.value = it.copy(match = track) }
    }

    private suspend fun read(url: String, station: String, heard: StreamText?) {
        val title = heard?.title?.trim().orEmpty()
        val link = heard?.link.orEmpty()
        var said = title
        var wanted = radioWanted(title)
        _now.value = OnAir(url, station, if (isSongDetails(link)) "" else said, looking = heard != null)
        if (isSongDetails(link) && hasSong(link)) {
            ask(link)?.let(::songDetails)?.let {
                said = "${it.artist} - ${it.title}"
                wanted = listOf(it)
            }
        }
        val match = if (said in corrected) corrected[said] else look(wanted)
        _now.value = OnAir(url, station, said, match)
    }

    private suspend fun follow(url: String, station: String, address: String) {
        _now.value = OnAir(url, station, looking = true)
        var before: String? = null
        while (true) {
            playing.first { it }
            val answer = ask(address)
            val song = answer?.let(::bbcSong)
            val said = song?.let { "${it.artist} - ${it.title}" }.orEmpty()
            // With no answer, what was last heard is left as it was.
            if (answer == null && before == null) _now.value = OnAir(url, station)
            if (answer != null && said != before) {
                before = said
                _now.value = OnAir(url, station, said, looking = song != null)
                if (song != null) {
                    val match = if (said in corrected) corrected[said] else look(listOf(song))
                    _now.value = OnAir(url, station, said, match)
                }
            }
            delay(BBC_EVERY)
        }
    }

    private suspend fun look(wanted: List<Wanted>): MetadataTrack? = try {
        wanted.firstNotNullOfOrNull { find(it) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}
