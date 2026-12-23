/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.ui.theming.AppIcon
import org.spotube.spotube.modules.downloads.DownloadManager
import org.spotube.spotube.modules.downloads.DownloadStatus
import org.spotube.spotube.modules.downloads.DownloadedTracks
import org.spotube.spotube.resources.iconsax.Iconsax
import org.spotube.spotube.resources.iconsax.IconsaxDirectboxReceive
import spotube.composeapp.generated.resources.*

/** True once the track's file is on this device; rechecked as downloads finish. */
@Composable
internal fun rememberDownloaded(track: MetadataTrack): Boolean {
    val files: DownloadedTracks = koinInject()
    val manager: DownloadManager = koinInject()
    val downloads by manager.downloadsFlow.collectAsState()
    val finished = downloads.any { it.track?.id == track.id && it.status == DownloadStatus.Completed }
    val found by produceState(false, track.id, finished) { value = files.find(track.id, track) != null }
    return found
}

/** The small green mark on a track row that says it will play without a connection. */
@Composable
internal fun SpottyFlyDownloadBadge(track: MetadataTrack) {
    if (LocalSpottyFly.current == null || !rememberDownloaded(track)) return
    AppIcon(
        Iconsax.IconsaxDirectboxReceive,
        stringResource(Res.string.spottyfly_downloaded),
        Modifier.padding(end = 6.dp).size(14.dp),
        tint = MillenniumTheme.colors.accent,
    )
}
