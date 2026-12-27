/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.navigation.NavigationCommands
import org.spotube.spotube.core.server.StreamingUrlRepository
import org.spotube.spotube.core.ui.theming.AppTheme
import org.spotube.spotube.modules.downloads.DownloadManager
import org.spotube.spotube.modules.downloads.DownloadStatus
import org.spotube.spotube.modules.shell.LocalAppShellBottomInset
import org.spotube.spotube.resources.iconsax.ArrowLeft3
import org.spotube.spotube.resources.iconsax.Iconsax
import spotube.composeapp.generated.resources.*

/** Tries a song again at once, with a freshly found address for it. */
@Composable
internal fun rememberSpottyFlyRetry(): (String) -> Unit {
    val downloader: SpottyFlyDownloader = koinInject()
    val manager: DownloadManager = koinInject()
    val streams: StreamingUrlRepository = koinInject()
    val scope = rememberCoroutineScope()
    return { trackId ->
        scope.launch {
            streams.invalidateCachedStreamUrl(trackId)
            downloader.launchRetry(trackId)
            manager.downloadsFlow.value
                .filter { it.track?.id == trackId && it.status is DownloadStatus.Failed }
                .forEach { manager.retry(it.id) }
        }
    }
}

/** The songs of one switched-on list that aren't on the phone, and why. */
@Composable
internal fun ColumnScope.SpottyFlyMissingList(
    list: SpottyFlyMarkedList,
    shown: SpottyFlyShelfList?,
    navigation: NavigationCommands,
    onBack: () -> Unit,
) {
    val downloader: SpottyFlyDownloader = koinInject()
    val manager: DownloadManager = koinInject()
    val pending by downloader.pending.collectAsState()
    val failed by downloader.failed.collectAsState()
    val leftOut by downloader.leftOut.collectAsState()
    val reasons by downloader.reasons.collectAsState()
    val downloads by manager.downloadsFlow.collectAsState()
    var picked by remember { mutableStateOf<MetadataTrack?>(null) }
    val retry = rememberSpottyFlyRetry()
    val muted = MillenniumTheme.colors.muted

    val missing = list.tracks.filter { it.id in pending || it.id in failed }
    // The ones needing the listener come first.
    val songs = missing.sortedBy { if (it.id in failed) 0 else if (it.id in reasons) 1 else 2 } +
        list.tracks.filter { it.id in leftOut }

    SpottyFlyBack(true, onBack)
    Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        RoundButton(Iconsax.ArrowLeft3, stringResource(Res.string.spottyfly_back), onClick = onBack)
        Words(shown?.title ?: list.title, 18, Modifier.weight(1f), FontWeight.ExtraBold)
    }
    Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), Arrangement.spacedBy(8.dp)) {
        if (shown != null) SpottyFlySubChip(stringResource(Res.string.spottyfly_missing_open), false) {
            navigation.navigateTo(shown.route)
        }
        if (missing.isNotEmpty()) SpottyFlySubChip(stringResource(Res.string.spottyfly_missing_retry_these), false) {
            missing.forEach { retry(it.id) }
        }
    }
    if (songs.isEmpty()) Words(
        stringResource(Res.string.spottyfly_nothing_missing), 14, Modifier.padding(16.dp), color = muted,
    )
    val inset = LocalAppShellBottomInset.current + 16.dp
    LazyColumn(Modifier.weight(1f).fillMaxSize(), contentPadding = PaddingValues(bottom = inset)) {
        items(songs, key = { it.id }) { track ->
            val item = downloads.firstOrNull { it.track?.id == track.id }
            val out = track.id in leftOut
            val state = stringResource(
                when {
                    out -> Res.string.spottyfly_missing_left_out
                    item?.status == DownloadStatus.Downloading -> Res.string.spottyfly_download_active
                    track.id in failed -> Res.string.spottyfly_missing_needs_you
                    track.id in reasons -> Res.string.spottyfly_missing_later
                    else -> Res.string.spottyfly_download_queued
                },
            )
            Row(
                Modifier.fillMaxWidth().clickable { picked = track }
                    .padding(horizontal = 16.dp, vertical = rowSpace(6.dp)),
                Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
            ) {
                Cover(track.album?.thumbnails?.firstOrNull()?.url, Modifier.size(48.dp))
                Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                    Words(track.title, 15, weight = FontWeight.Medium, color = if (out) muted else MillenniumTheme.colors.text)
                    Words(track.artists.joinToString { it.name } + " • " + state, 12, color = muted)
                    reasons[track.id]?.takeIf { !out }?.let {
                        Words(
                            it.ifBlank { stringResource(Res.string.spottyfly_song_failed) },
                            12, color = AppTheme.colors.error, lines = 3,
                        )
                    }
                }
            }
        }
    }
    picked?.let { SpottyFlyMissingSong(it) { picked = null } }
}

/** What can be done about a song that won't download. */
@Composable
internal fun SpottyFlyMissingSong(track: MetadataTrack, close: () -> Unit) {
    val downloader: SpottyFlyDownloader = koinInject()
    val leftOut by downloader.leftOut.collectAsState()
    val retry = rememberSpottyFlyRetry()
    var versions by remember { mutableStateOf(false) }
    if (versions) {
        SpottyFlyVersions(track, retry, close)
        return
    }
    SpottyFlySheet(track.title, close) {
        if (track.id in leftOut) {
            DeviceRow(stringResource(Res.string.spottyfly_missing_include), null) {
                retry(track.id)
                close()
            }
            return@SpottyFlySheet
        }
        DeviceRow(stringResource(Res.string.spottyfly_why_retry), null) {
            retry(track.id)
            close()
        }
        DeviceRow(
            stringResource(Res.string.spottyfly_missing_versions),
            stringResource(Res.string.spottyfly_missing_versions_about),
        ) { versions = true }
        DeviceRow(
            stringResource(Res.string.spottyfly_missing_leave_out),
            stringResource(Res.string.spottyfly_missing_leave_out_about),
        ) {
            downloader.launchLeaveOut(track.id)
            close()
        }
    }
}
