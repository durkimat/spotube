package org.spotube.spotube.spottyfly

import org.spotube.spotube.modules.downloads.DownloadedTracks
import org.spotube.spotube.modules.downloads.DownloadedTrack
import androidx.compose.ui.layout.Layout
import androidx.compose.runtime.produceState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.plugin_interfaces.plugin_apis.audio.AudioSource
import org.spotube.spotube.core.server.AlternativeTracksRepository
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.audioplayer.AudioPlayerInterface
import org.spotube.spotube.core.audioplayer.AudioPlayerQueue
import org.spotube.spotube.core.audioplayer.QueueEntry
import org.spotube.spotube.core.server.CacheManager
import org.spotube.spotube.core.server.StreamingUrlRepository
import org.spotube.spotube.core.zipline.PluginService
import org.spotube.spotube.modules.shell.PlayerUiState
import spotube.composeapp.generated.resources.*

/** Changes which source the current song is played from, keeping the place in it. */
class SpottyFlySwitch(
    private val sources: SpottyFlySources,
    private val streams: StreamingUrlRepository,
    private val cache: CacheManager,
    private val queue: AudioPlayerQueue,
    private val player: AudioPlayerInterface,
    private val scope: CoroutineScope,
    private val speakers: SpottyFlySpeakers,
) {
    fun to(trackId: String, pluginId: String) {
        scope.launch {
            val away = speakers.state.value.active != null
            val place = speakers.remote.value?.positionMs?.milliseconds ?: player.positionFlow.value
            speakers.changeSource {
                sources.use(trackId, pluginId)
                // Stopped first, or the player carries on with what it has already loaded.
                player.stop()
                streams.invalidateCachedStreamUrl(trackId)
                cache.invalidateCacheEntry(trackId)
                if (away) {
                    // Loaded but not started: the sound is coming from somewhere else.
                    val index = queue.queueFlow.value.indexOf(queue.currentQueueEntryFlow.value)
                    if (index >= 0) queue.jumpTo(index, autoPlay = false)
                } else queue.reloadCurrent()
                player.seekTo(place)
            }
        }
    }
}

private sealed interface Held {
    data object Asking : Held
    data class Has(val copy: SpottyFlyCopy) : Held
    data object Nothing : Held
    data object Unreachable : Held
}

@Composable
private fun quality(copy: SpottyFlyCopy): String = when {
    copy.pluginId == null -> stringResource(Res.string.spottyfly_copy_downloaded)
    copy.lossless -> stringResource(Res.string.spottyfly_copy_lossless)
    else -> stringResource(Res.string.spottyfly_copy_kbps, copy.kbps ?: 0)
}

/**
 * Where the song playing comes from and how good it is: the source's mark, a button listing the
 * sources that hold the song, then the details, with the codec left off if they would not fit.
 */
@Composable
internal fun SpottyFlyCopyChip(state: PlayerUiState, modifier: Modifier = Modifier, onOtherVersion: () -> Unit) {
    val sources: SpottyFlySources = koinInject()
    val copies by sources.copies.collectAsState()
    val fromDownload by sources.fromDownload.collectAsState()
    val track = (state.currentQueueEntry as? QueueEntry.StreamingTrack)?.track ?: return
    // A copy with no source stands for the download.
    val copy = if (track.id in fromDownload) SpottyFlyCopy(null, null) else copies[track.id]
    var open by remember(track.id) { mutableStateOf(false) }
    val colors = MillenniumTheme.colors
    val shape = RoundedCornerShape(8.dp)
    val downloaded = copy != null && copy.pluginId == null
    val fetched = if (downloaded) downloadedCopy(track) else copy
    val codec = codecName(fetched?.codec)
    // A download's button says so, and its quality goes alongside; a stream's button is its quality.
    val rate = if (!downloaded) null else when {
        fetched == null -> null
        fetched.lossless -> stringResource(Res.string.spottyfly_copy_lossless)
        fetched.kbps != null -> stringResource(Res.string.spottyfly_copy_kbps, fetched.kbps)
        else -> null
    }
    Row(modifier, Arrangement.Center, Alignment.CenterVertically) {
        fetched?.pluginId?.let { SpottyFlySourceBadge(it, Modifier.padding(end = 6.dp), 18.dp) }
        Words(
            copy?.let { quality(it) } ?: stringResource(Res.string.spottyfly_copy_unknown),
            11,
            Modifier.clip(shape).clickable { open = true }.playerGlass(shape, colors.raised)
                .padding(horizontal = 10.dp, vertical = 4.dp),
            color = colors.text,
            weight = FontWeight.Bold,
        )
        val short = rate.orEmpty()
        val full = listOfNotNull(rate, codec).joinToString(" · ")
        if (full.isNotEmpty()) FirstThatFits(Modifier.weight(1f, fill = false).padding(start = 6.dp)) {
            Words(full, 11, color = colors.muted)
            Words(short, 11, color = colors.muted)
            // Large text on a small screen: the figure on its own still says it.
            Words(
                fetched?.kbps?.takeIf { downloaded }?.let { stringResource(Res.string.spottyfly_copy_kbps_short, it) } ?: short,
                11, color = colors.muted,
            )
        }
    }
    if (open) SpottyFlyCopyList(track, copy, onOtherVersion) { open = false }
}

/** Shows the first of its children that fits on one line, or failing that the last. */
@Composable
private fun FirstThatFits(modifier: Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { children, constraints ->
        val fitting = children.firstOrNull { it.maxIntrinsicWidth(constraints.maxHeight) <= constraints.maxWidth }
        val shown = (fitting ?: children.last()).measure(constraints.copy(minWidth = 0))
        layout(shown.width, shown.height) { shown.place(0, 0) }
    }
}

/**
 * What the download of [track] is: as noted when it was fetched, or, for one fetched before that
 * was noted, what its file and the song's length say.
 */
@Composable
private fun downloadedCopy(track: MetadataTrack): SpottyFlyCopy? {
    val sources: SpottyFlySources = koinInject()
    val files: DownloadedTracks = koinInject()
    val kept by sources.kept.collectAsState()
    kept[track.id]?.let { return it }
    val played by sources.copies.collectAsState()
    val file by produceState<DownloadedTrack?>(null, track.id) { value = files.find(track.id, track) }
    val found = file ?: return null
    val estimate = spottyFlyFileCopy(found.contentType, found.sizeBytes, track.durationMs)
    // A blank source is one not known: no mark is drawn for it.
    return estimate.copy(pluginId = played[track.id]?.pluginId.orEmpty())
}

/** The kind and rough bit rate of an audio file. */
internal fun spottyFlyFileCopy(contentType: String, sizeBytes: Long, durationMs: Long): SpottyFlyCopy {
    val rate = if (durationMs > 0) (sizeBytes * 8 / durationMs).toInt() else null
    val codec = when (contentType) {
        "audio/mpeg" -> "mp3"
        // An MP4 file this large is not AAC, and there is no telling what it is from here.
        "audio/mp4" -> "aac".takeIf { rate == null || rate < 600 }
        "audio/aac" -> "aac"
        "audio/webm" -> "opus"
        "audio/ogg" -> "ogg"
        "audio/flac" -> "flac"
        "audio/wav" -> "wav"
        else -> null
    }
    val lossless = codec == "flac" || codec == "wav"
    // SpottyFlyCopy takes no bit rate from a named source to mean lossless.
    return SpottyFlyCopy("", rate.takeUnless { lossless }, codec)
}

private fun codecName(codec: String?): String? {
    val name = codec?.lowercase()?.trim().orEmpty()
    return when {
        name.isEmpty() -> null
        name.startsWith("mp4a") || name == "aac" -> "AAC"
        name == "opus" -> "Opus"
        name == "vorbis" -> "Vorbis"
        name == "ogg" -> "Ogg"
        else -> name.uppercase()
    }
}

@Composable
private fun SpottyFlyCopyList(track: MetadataTrack, now: SpottyFlyCopy?, onOtherVersion: () -> Unit, close: () -> Unit) {
    val streams: StreamingUrlRepository = koinInject()
    val switch: SpottyFlySwitch = koinInject()
    SpottyFlySheet(stringResource(Res.string.spottyfly_copy_title), close) {
        if (now != null && now.pluginId == null) {
            Words(stringResource(Res.string.spottyfly_copy_from_download), 14, lines = 4)
            return@SpottyFlySheet
        }
        // The listener's own library isn't one of the plugins, and is only worth a line when it has the song.
        val owned by produceState<SpottyFlyCopy?>(null, track.id) { value = streams.ownedCopy(track) }
        owned?.let { copy ->
            val playing = now?.pluginId == HOLYARRS_ID
            DeviceRow(
                HOLYARRS_NAME,
                if (playing) stringResource(Res.string.spottyfly_copy_playing, quality(copy)) else quality(copy),
                selected = playing,
            ) {
                if (!playing) switch.to(track.id, HOLYARRS_ID)
                close()
            }
        }
        val asked = remember { mutableStateListOf<PluginService>() }
        val held = remember { mutableStateMapOf<String, Held>() }
        // Each is asked on its own, so a slow one holds up only its own line.
        LaunchedEffect(track.id) {
            asked.addAll(streams.copySources())
            asked.forEach { source ->
                held[source.pluginId] = Held.Asking
                launch {
                    held[source.pluginId] = try {
                        streams.copyFrom(track, source)?.let { Held.Has(it) } ?: Held.Nothing
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Held.Unreachable
                    }
                }
            }
        }
        asked.forEach { source ->
            val one = held[source.pluginId] ?: Held.Asking
            val playing = source.pluginId == now?.pluginId
            val colors = MillenniumTheme.colors
            Row(
                Modifier.clickable(enabled = one is Held.Has && !playing) {
                    switch.to(track.id, source.pluginId)
                    close()
                }.padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Words(
                    sourceName(source.pluginId), 15, Modifier.weight(1f),
                    color = if (playing) colors.accent else colors.text, weight = FontWeight.Bold,
                )
                if (one == Held.Asking) SpottyFlySpinner()
                else Words(
                    when {
                        playing && now != null -> stringResource(Res.string.spottyfly_copy_playing, quality(now))
                        one is Held.Has -> quality(one.copy)
                        one == Held.Nothing -> stringResource(Res.string.spottyfly_why_nothing)
                        else -> stringResource(Res.string.spottyfly_why_error)
                    },
                    13,
                    color = colors.muted,
                )
            }
        }
        // For when the song itself is the wrong one, not just the place it comes from.
        DeviceRow(stringResource(Res.string.spottyfly_copy_other_version), null) {
            close()
            onOtherVersion()
        }
    }
}

/** Other places to get a song that isn't playing: another source, or another of the main one's finds. */
@Composable
internal fun SpottyFlyVersions(track: MetadataTrack, retry: (String) -> Unit, close: () -> Unit) {
    val streams: StreamingUrlRepository = koinInject()
    val sources: SpottyFlySources = koinInject()
    val alternatives: AlternativeTracksRepository = koinInject()
    val scope = rememberCoroutineScope()
    SpottyFlySheet(stringResource(Res.string.spottyfly_missing_versions), close) {
        val asked = remember { mutableStateListOf<PluginService>() }
        val held = remember { mutableStateMapOf<String, Held>() }
        var found by remember { mutableStateOf<List<AudioSource>?>(null) }
        LaunchedEffect(track.id) {
            asked.addAll(streams.copySources())
            asked.forEach { source ->
                held[source.pluginId] = Held.Asking
                launch {
                    held[source.pluginId] = try {
                        streams.copyFrom(track, source)?.let { Held.Has(it) } ?: Held.Nothing
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Held.Unreachable
                    }
                }
            }
        }
        LaunchedEffect(track.id) { found = alternatives.resolveAlternatives(track) }
        val muted = MillenniumTheme.colors.muted
        Words(stringResource(Res.string.spottyfly_missing_from), 13, Modifier.padding(top = 4.dp), color = muted)
        asked.forEach { source ->
            val one = held[source.pluginId] ?: Held.Asking
            DeviceRow(
                sourceName(source.pluginId),
                when (one) {
                    Held.Asking -> stringResource(Res.string.spottyfly_checking)
                    is Held.Has -> quality(one.copy)
                    Held.Nothing -> stringResource(Res.string.spottyfly_why_nothing)
                    Held.Unreachable -> stringResource(Res.string.spottyfly_why_error)
                },
            ) {
                if (one is Held.Has) {
                    sources.use(track.id, source.pluginId)
                    retry(track.id)
                    close()
                }
            }
        }
        Words(stringResource(Res.string.spottyfly_missing_other), 13, Modifier.padding(top = 12.dp), color = muted)
        val versions = found
        when {
            versions == null -> SpottyFlySpinner(Modifier.padding(vertical = 8.dp))
            versions.isEmpty() -> Words(stringResource(Res.string.spottyfly_missing_no_other), 14, lines = 2)
            else -> versions.forEach { version ->
                DeviceRow(version.title, listOfNotNull(version.artist, version.album).joinToString(" • ")) {
                    scope.launch {
                        alternatives.selectAlternative(track, version)
                        retry(track.id)
                        close()
                    }
                }
            }
        }
    }
}
