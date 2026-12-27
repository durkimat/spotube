/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.ui.theming.AppIcon
import org.spotube.spotube.core.ui.theming.AppTheme
import org.spotube.spotube.modules.downloads.DownloadManager
import org.spotube.spotube.modules.downloads.DownloadStatus
import org.spotube.spotube.modules.downloads.DownloadedTracks
import spotube.composeapp.generated.resources.*

/** True once the track's file is on this device; rechecked as downloads finish. */
@Composable
internal fun rememberDownloaded(track: MetadataTrack): Boolean {
    val files: DownloadedTracks = koinInject()
    val manager: DownloadManager = koinInject()
    val finished by remember(track.id) {
        manager.downloadsFlow
            .map { items -> items.any { it.track?.id == track.id && it.status == DownloadStatus.Completed } }
            .distinctUntilChanged()
    }.collectAsState(false)
    val found by produceState(false, track.id, finished) { value = files.find(track.id, track) != null }
    return found
}

/** The mark on a track row: waiting, arriving, on the phone, or failed (tap to try again). */
@Composable
internal fun SpottyFlyDownloadBadge(track: MetadataTrack) {
    if (LocalSpottyFly.current == null) return
    val onDevice = rememberDownloaded(track)
    val manager: DownloadManager = koinInject()
    val downloader: SpottyFlyDownloader = koinInject()
    val state by remember(track.id, onDevice) {
        combine(manager.downloadsFlow, downloader.pending, downloader.failed) { items, pending, failed ->
            spottyFlyTrackState(track.id, items, onDevice, track.id in pending, track.id in failed)
        }.distinctUntilChanged()
    }.collectAsState(if (onDevice) SpottyFlyTrackState.Done else SpottyFlyTrackState.None)

    val place = Modifier.padding(end = 6.dp).size(16.dp)
    val awaited by downloader.awaited.collectAsState()
    if (!onDevice && track.id in awaited && state !is SpottyFlyTrackState.Active) {
        DownloadRing(0f, MillenniumTheme.colors.muted, stringResource(Res.string.spottyfly_holyarrs_waiting), place)
        return
    }
    val leftOut by downloader.leftOut.collectAsState()
    if (!onDevice && track.id in leftOut && state == SpottyFlyTrackState.None) {
        AppIcon(
            SpottyFlyIcons.Close,
            stringResource(Res.string.spottyfly_missing_include),
            Modifier.clip(CircleShape).clickable(role = Role.Button) { downloader.launchRetry(track.id) }.then(place),
            tint = MillenniumTheme.colors.muted,
        )
        return
    }
    when (val now = state) {
        SpottyFlyTrackState.None -> Unit
        SpottyFlyTrackState.Done -> AppIcon(
            SpottyFlyIcons.Download,
            stringResource(Res.string.spottyfly_downloaded),
            place,
            tint = MillenniumTheme.colors.accent,
        )
        SpottyFlyTrackState.Waiting -> DownloadRing(
            0f, MillenniumTheme.colors.muted, stringResource(Res.string.spottyfly_download_queued), place,
        )
        is SpottyFlyTrackState.Active -> DownloadRing(
            now.fraction, MillenniumTheme.colors.accent, stringResource(Res.string.spottyfly_download_active), place,
            pulsing = true,
        )
        SpottyFlyTrackState.Failed -> {
            val description = stringResource(Res.string.spottyfly_download_retry)
            DownloadRing(
                1f, AppTheme.colors.error, description,
                Modifier.clip(CircleShape).clickable(role = Role.Button) {
                    // A song from a switched-on list is the downloader's; one picked alone is the manager's.
                    downloader.launchRetry(track.id)
                    manager.downloadsFlow.value
                        .filter { it.track?.id == track.id && it.status is DownloadStatus.Failed }
                        .forEach { manager.retry(it.id) }
                }.then(place),
            )
        }
    }
}

/** A down arrow inside a ring that fills as the file arrives. */
@Composable
internal fun DownloadRing(
    fraction: Float,
    colour: Color,
    description: String,
    modifier: Modifier,
    pulsing: Boolean = false,
    stroke: Dp = 2.dp,
) {
    val filled by animateFloatAsState(fraction, label = "download")
    val arrow = if (pulsing) {
        rememberInfiniteTransition(label = "arrow").animateFloat(
            1f, 0.3f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "arrow",
        ).value
    } else 1f
    Box(modifier.semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val width = stroke.toPx()
            val inset = Offset(width / 2, width / 2)
            val area = androidx.compose.ui.geometry.Size(size.width - width, size.height - width)
            drawArc(colour.copy(alpha = 0.3f), 0f, 360f, false, inset, area, style = Stroke(width))
            drawArc(colour, -90f, 360f * filled, false, inset, area, style = Stroke(width, cap = StrokeCap.Round))
            val middle = size.width / 2
            val top = size.height * 0.28f
            val tip = size.height * 0.70f
            val wing = size.width * 0.18f
            val ink = colour.copy(alpha = arrow)
            val line = width * 0.85f
            drawLine(ink, Offset(middle, top), Offset(middle, tip), line, StrokeCap.Round)
            drawLine(ink, Offset(middle - wing, tip - wing), Offset(middle, tip), line, StrokeCap.Round)
            drawLine(ink, Offset(middle + wing, tip - wing), Offset(middle, tip), line, StrokeCap.Round)
        }
    }
}
