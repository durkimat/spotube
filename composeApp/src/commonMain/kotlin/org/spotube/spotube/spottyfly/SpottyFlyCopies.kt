package org.spotube.spotube.spottyfly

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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.millennium.theme.MillenniumTheme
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
) {
    fun to(trackId: String, pluginId: String) {
        scope.launch {
            val place = player.positionFlow.value
            sources.use(trackId, pluginId)
            // Stopped first, or the player carries on with what it has already loaded.
            player.stop()
            streams.invalidateCachedStreamUrl(trackId)
            cache.invalidateCacheEntry(trackId)
            queue.reloadCurrent()
            player.seekTo(place)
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

/** How good the song playing is. Tapping it lists the sources that hold the song. */
@Composable
internal fun SpottyFlyCopyChip(state: PlayerUiState) {
    val sources: SpottyFlySources = koinInject()
    val copies by sources.copies.collectAsState()
    val track = (state.currentQueueEntry as? QueueEntry.StreamingTrack)?.track ?: return
    val copy = copies[track.id]
    var open by remember(track.id) { mutableStateOf(false) }
    val colors = MillenniumTheme.colors
    val shape = RoundedCornerShape(8.dp)
    Words(
        copy?.let { quality(it) } ?: stringResource(Res.string.spottyfly_copy_unknown),
        11,
        Modifier.clip(shape).clickable { open = true }.playerGlass(shape, colors.raised)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        color = colors.text,
        weight = FontWeight.Bold,
    )
    if (open) SpottyFlyCopyList(track, copy) { open = false }
}

@Composable
private fun SpottyFlyCopyList(track: MetadataTrack, now: SpottyFlyCopy?, close: () -> Unit) {
    val streams: StreamingUrlRepository = koinInject()
    val switch: SpottyFlySwitch = koinInject()
    SpottyFlySheet(stringResource(Res.string.spottyfly_copy_title), close) {
        if (now != null && now.pluginId == null) {
            Words(stringResource(Res.string.spottyfly_copy_from_download), 14, lines = 4)
            return@SpottyFlySheet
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
    }
}
