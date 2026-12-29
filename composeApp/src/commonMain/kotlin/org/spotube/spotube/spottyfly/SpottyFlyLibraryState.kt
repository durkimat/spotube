/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.spotube.core.i18n.getString
import org.spotube.spotube.modules.shell.LocalAppSnackbarHostState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.ui.theming.AppIcon
import org.spotube.spotube.modules.downloads.DownloadItem
import org.spotube.spotube.modules.downloads.DownloadManager
import org.spotube.spotube.modules.downloads.DownloadStatus
import spotube.composeapp.generated.resources.*

/** Where a row's download stands, and what can be done about it. */
internal data class SpottyFlyRowState(
    val done: Boolean = false,
    /** How far along, while something is arriving. */
    val progress: Float? = null,
    val queued: Boolean = false,
    val summary: String? = null,
    val error: String? = null,
    val retry: (() -> Unit)? = null,
)

/** What a song still to come is doing. A download under way counts for more than an old failure. */
internal enum class SpottyFlySongWait { Downloading, Queued, Failed, Awaited }

internal fun spottyFlySongWait(item: DownloadItem?, reason: String?, awaited: Boolean = false): SpottyFlySongWait = when {
    item?.status == DownloadStatus.Downloading -> SpottyFlySongWait.Downloading
    awaited -> SpottyFlySongWait.Awaited
    item?.status == DownloadStatus.Queued -> SpottyFlySongWait.Queued
    item?.status is DownloadStatus.Failed || reason != null -> SpottyFlySongWait.Failed
    else -> SpottyFlySongWait.Queued
}

/**
 * The songs of [tracks] that aren't on the phone, each once: those needing the listener first and
 * those left out last. A song can be in two of the sets for a moment as its state changes, and a
 * list shown with the same song twice closes the app.
 */
internal fun spottyFlyMissingOrder(
    tracks: List<MetadataTrack>,
    pending: Set<String>,
    failed: Set<String>,
    leftOut: Set<String>,
): List<MetadataTrack> = tracks.filter { it.id in pending || it.id in failed || it.id in leftOut }
    .distinctBy { it.id }
    .sortedBy { if (it.id in leftOut) 2 else if (it.id in failed) 0 else 1 }

/** Everything asked for that isn't on the phone yet. */
internal class SpottyFlyMissing(
    val lists: List<SpottyFlyMarkedList>,
    val songs: List<MetadataTrack>,
    private val rows: (String, (MetadataTrack) -> Unit) -> List<LibraryRow>,
    val waiting: SpottyFlyWait,
    /** Whether any of it is still being tried, so that "Retry all" means something. */
    val retryable: Boolean,
) {
    fun songRows(query: String, onSong: (MetadataTrack) -> Unit) = rows(query, onSong)

    fun count(what: SpottyFlyWhat): Int = when (what) {
        SpottyFlyWhat.Playlists -> lists.count { it.list.kind != SpottyFlyListKind.Album }
        SpottyFlyWhat.Albums -> lists.count { it.list.kind == SpottyFlyListKind.Album }
        SpottyFlyWhat.Songs -> songs.size
        SpottyFlyWhat.Artists, SpottyFlyWhat.History, SpottyFlyWhat.Folders -> 0
    }
}

@Composable
internal fun spottyFlyMissing(): SpottyFlyMissing {
    val downloader: SpottyFlyDownloader = koinInject()
    val manager: DownloadManager = koinInject()
    val marked by downloader.lists.collectAsState()
    val progress by downloader.progress.collectAsState()
    val pending by downloader.pending.collectAsState()
    val failed by downloader.failed.collectAsState()
    val reasons by downloader.reasons.collectAsState()
    val leftOut by downloader.leftOut.collectAsState()
    val items by manager.downloadsFlow.collectAsState()
    val holyArrs: SpottyFlyHolyArrs = koinInject()
    val wishes by holyArrs.wishes.collectAsState()
    val awaited = downloader.awaited.collectAsState().value +
        remember(wishes) { holyArrs.awaited() }.filter { id -> items.any { it.track?.id == id && it.status is DownloadStatus.Failed } }

    val wanted = marked.flatMap { it.tracks }.distinctBy { it.id }
    // Songs left out are still missing: they just aren't being tried.
    val short = marked.filter { list -> list.tracks.any { it.id in pending || it.id in failed || it.id in leftOut } }
    val listed = wanted.mapTo(HashSet()) { it.id }
    // Songs picked one at a time, which belong to no switched-on list.
    val singles = items.filter {
        it.status != DownloadStatus.Completed && it.status != DownloadStatus.Cancelled && it.track?.id !in listed
    }.mapNotNull { it.track }.distinctBy { it.id }
    val listedSongs = spottyFlyMissingOrder(wanted, pending, failed, leftOut)
    val songs = listedSongs + singles
    val item = items.associateBy { it.track?.id }

    val queuedText = stringResource(Res.string.spottyfly_download_queued)
    val activeText = stringResource(Res.string.spottyfly_download_active)
    val failedText = stringResource(Res.string.spottyfly_song_failed)
    val awaitedText = stringResource(Res.string.spottyfly_holyarrs_waiting)
    val leftOutText = stringResource(Res.string.spottyfly_missing_left_out)
    fun rows(query: String, onSong: (MetadataTrack) -> Unit) = songs.filter { track ->
        track.title.contains(query, true) || track.artists.any { it.name.contains(query, true) }
    }.map { track ->
        val now = item[track.id]
        val reason = reasons[track.id] ?: now?.errorMessage
        val from = marked.firstOrNull { list -> list.tracks.any { it.id == track.id } }?.title?.ifBlank { null }
        val retry = {
            downloader.launchRetry(track.id)
            if (now != null && now.status is DownloadStatus.Failed) manager.retry(now.id)
        }
        val state = if (track.id in leftOut) SpottyFlyRowState(summary = leftOutText) else when (spottyFlySongWait(now, reasons[track.id], track.id in awaited)) {
            SpottyFlySongWait.Downloading ->
                SpottyFlyRowState(progress = now?.progress ?: 0f, summary = activeText)
            SpottyFlySongWait.Queued -> SpottyFlyRowState(queued = true, summary = queuedText)
            SpottyFlySongWait.Awaited -> SpottyFlyRowState(queued = true, summary = awaitedText)
            SpottyFlySongWait.Failed -> SpottyFlyRowState(
                summary = from, error = reason?.ifBlank { null } ?: failedText, retry = retry,
            )
        }
        LibraryRow(
            track.id, track.album?.thumbnails?.firstOrNull()?.url, track.title,
            listOfNotNull(track.artists.joinToString { it.name }, state.summary).joinToString(" • "),
            false, null, state = state, play = { onSong(track) },
        )
    }
    val waiting = progress.values.map { it.waiting }.firstOrNull { it != SpottyFlyWait.None } ?: SpottyFlyWait.None
    return SpottyFlyMissing(short, songs, ::rows, waiting, songs.any { it.id !in leftOut })
}

/** The state of every switched-on list, to be shown against its row wherever it appears. */
@Composable
internal fun spottyFlyListStates(retryable: Boolean = false): Map<SpottyFlyListId, SpottyFlyRowState> {
    val downloader: SpottyFlyDownloader = koinInject()
    val manager: DownloadManager = koinInject()
    val marked by downloader.lists.collectAsState()
    val pending by downloader.pending.collectAsState()
    val failed by downloader.failed.collectAsState()
    val reasons by downloader.reasons.collectAsState()
    val leftOut by downloader.leftOut.collectAsState()
    val items by manager.downloadsFlow.collectAsState()
    val scope = rememberCoroutineScope()
    val awaited by downloader.awaited.collectAsState()
    val arriving = items.filter { it.status == DownloadStatus.Downloading || it.status == DownloadStatus.Queued }
        .mapNotNullTo(HashSet()) { it.track?.id }
    return marked.associate { list ->
        val left = spottyFlyMissingOrder(list.tracks, pending, failed, leftOut)
        val trying = left.filter { it.id !in leftOut }
        val total = list.tracks.size
        val done = total - left.size
        // A song given up on is tried again now and then, which isn't worth a flashing arrow.
        val busy = trying.any { it.id in arriving && it.id !in failed }
        val reason = left.filter { it.id !in awaited }.firstNotNullOfOrNull { reasons[it.id] }
        list.list to when {
            left.isEmpty() -> SpottyFlyRowState(done = true)
            busy -> SpottyFlyRowState(
                progress = if (total > 0) done.toFloat() / total else 0f,
                summary = stringResource(Res.string.spottyfly_downloading_of, done, total),
            )
            else -> {
                val failing = trying.any { it.id !in awaited && (it.id in failed || it.id in reasons) }
                SpottyFlyRowState(
                    queued = !failing && trying.isNotEmpty(),
                    summary = if (!failing && trying.any { it.id in awaited }) stringResource(Res.string.spottyfly_holyarrs_waiting)
                    else stringResource(Res.string.spottyfly_missing_of, left.size, total),
                    error = if (failing) reason?.ifBlank { null } ?: stringResource(Res.string.spottyfly_song_failed) else null,
                    retry = if (retryable && failing) ({
                        scope.launch { trying.forEach { downloader.retry(it.id) } }
                        Unit
                    }) else null,
                )
            }
        }
    }
}

/** The mark at the end of a row. */
@Composable
internal fun SpottyFlyRowMark(state: SpottyFlyRowState) {
    val colors = MillenniumTheme.colors
    val place = Modifier.size(28.dp)
    when {
        state.retry != null -> SpottyFlySubChip(stringResource(Res.string.common_retry), false, onClick = state.retry)
        state.progress != null -> DownloadRing(
            state.progress, colors.accent, stringResource(Res.string.spottyfly_download_active), place, pulsing = true,
        )
        state.queued -> DownloadRing(0f, colors.muted, stringResource(Res.string.spottyfly_download_queued), place)
        state.done -> AppIcon(
            SpottyFlyIcons.Download, stringResource(Res.string.spottyfly_downloaded), Modifier.size(18.dp),
            tint = colors.accent,
        )
    }
}

/** A choice within what is already chosen: outlined, so it reads as belonging to the row above. */
@Composable
internal fun SpottyFlySubChip(
    label: String, selected: Boolean,
    /** Less where several must fit across a narrow phone. */
    side: androidx.compose.ui.unit.Dp = 12.dp,
    onClick: () -> Unit,
) {
    val colors = MillenniumTheme.colors
    Box(
        Modifier.clip(CircleShape)
            .background(if (selected) colors.accent.copy(alpha = 0.28f) else colors.background)
            .border(1.dp, if (selected) colors.accent else colors.muted.copy(alpha = 0.5f), CircleShape)
            .clickable(onClick = onClick).padding(horizontal = side, vertical = 5.dp),
    ) { Words(label, 12, weight = FontWeight.Medium) }
}

@Composable
private fun Banner(text: String, detail: String?, action: String?, onAction: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(12.dp)).background(MillenniumTheme.colors.raised)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Words(text, 14, weight = FontWeight.Bold, lines = 2)
            if (detail != null) Words(detail, 12, color = MillenniumTheme.colors.muted, lines = 3)
        }
        if (action != null) Box(
            Modifier.clip(CircleShape).background(MillenniumTheme.colors.accent).clickable(onClick = onAction)
                .padding(horizontal = 14.dp, vertical = 8.dp),
        ) { Words(action, 13, weight = FontWeight.Bold, color = MillenniumTheme.colors.background) }
    }
}

@Composable
internal fun SpottyFlyMissingBanner(what: SpottyFlyWhat, missing: SpottyFlyMissing) {
    val downloader: SpottyFlyDownloader = koinInject()
    val manager: DownloadManager = koinInject()
    val items by manager.downloadsFlow.collectAsState()
    val scope = rememberCoroutineScope()
    val count = missing.count(what)
    if (count == 0) {
        Banner(stringResource(Res.string.spottyfly_nothing_missing), null, null) {}
        return
    }
    Banner(
        stringResource(
            when (what) {
                SpottyFlyWhat.Songs -> Res.string.spottyfly_songs_missing
                SpottyFlyWhat.Albums -> Res.string.spottyfly_albums_missing
                else -> Res.string.spottyfly_playlists_missing
            },
            count,
        ),
        // The one thing that stops a retry from doing anything at all.
        when (missing.waiting) {
            SpottyFlyWait.Wifi -> stringResource(Res.string.spottyfly_banner_wifi)
            SpottyFlyWait.Connection -> stringResource(Res.string.spottyfly_banner_connection)
            SpottyFlyWait.Space -> stringResource(Res.string.spottyfly_banner_space)
            SpottyFlyWait.None -> null
        },
        stringResource(Res.string.spottyfly_retry_all).takeIf { missing.retryable },
    ) {
        scope.launch { downloader.retryFailed() }
        items.filter { it.status is DownloadStatus.Failed }.forEach { manager.retry(it.id) }
    }
}

/** Pulling the downloaded lists down: reads them again for songs added since, and says what came of it. */
@Composable
internal fun rememberSpottyFlyCheck(): () -> Unit {
    val downloader: SpottyFlyDownloader = koinInject()
    val messages = LocalAppSnackbarHostState.current
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    return {
        if (!running) {
            running = true
            scope.launch {
                try {
                    val checking = launch { messages?.showSnackbar(getString(Res.string.spottyfly_checking)) }
                    val found = downloader.checkNow()
                    checking.cancel()
                    messages?.showSnackbar(
                        when (found) {
                            null -> getString(Res.string.spottyfly_check_no_connection)
                            0 -> getString(Res.string.spottyfly_nothing_new)
                            else -> getString(Res.string.spottyfly_new_found, found)
                        },
                    )
                } finally {
                    running = false
                }
            }
        }
    }
}
