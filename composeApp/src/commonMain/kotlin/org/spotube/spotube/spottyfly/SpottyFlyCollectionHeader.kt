/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.spotube.modules.saved_tracks.SAVED_TRACKS_COLLECTION_ID
import androidx.compose.ui.graphics.SolidColor
import org.spotube.spotube.modules.downloads.DownloadStatus
import org.spotube.spotube.modules.downloads.DownloadManager
import org.spotube.spotube.core.ui.theming.AppTheme
import androidx.compose.ui.semantics.Role
import org.spotube.millennium.composables.MillenniumDialogHeader
import org.spotube.millennium.composables.MillenniumDialogTitle
import org.spotube.millennium.composables.MillenniumDialogBody
import org.spotube.millennium.composables.MillenniumDialogFooter
import org.spotube.millennium.composables.MillenniumButton
import org.spotube.millennium.composables.MillenniumButtonStyle
import org.spotube.millennium.composables.MillenniumDialog
import com.composeunstyled.Text
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import org.koin.compose.koinInject
import kotlinx.coroutines.launch
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import compose.icons.FeatherIcons
import compose.icons.feathericons.ArrowDownCircle
import compose.icons.feathericons.Edit2
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.spotube.core.remote.RemotePlaybackController
import org.spotube.spotube.modules.shell.LocalAppSnackbarHostState
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.resources.iconsax.*
import spotube.composeapp.generated.resources.*

/**
 * The top of a playlist, album or Liked Songs page, with the switch that keeps it downloaded.
 */
@Composable
internal fun SpottyFlyCollectionHeader(
    title: String,
    description: String,
    imageURL: String,
    imageResource: DrawableResource?,
    ownerName: String,
    ownerImageURL: String?,
    onOwnerClick: () -> Unit,
    onPlay: () -> Unit,
    onShufflePlay: () -> Unit,
    onAddToQueue: () -> Unit,
    isPlaying: Boolean,
    isFollowing: Boolean,
    isFollowLoading: Boolean,
    onFollowClick: () -> Unit,
    showFollowButton: Boolean,
    onEdit: (() -> Unit)?,
    isJamGuest: Boolean,
    tracks: List<MetadataTrack>,
    onAddSongs: (() -> Unit)? = null,
) {
    val shelves: SpottyFlyShelves = koinInject()
    val context = LocalPlatformContext.current
    val list = LocalSpottyFlyList.current
    val downloader: SpottyFlyDownloader = koinInject()
    val scope = rememberCoroutineScope()
    val lists by downloader.lists.collectAsState()
    val allProgress by downloader.progress.collectAsState()
    val downloading = lists.any { it.list == list }
    val progress = allProgress[list]
    var toRemove by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(list, title, imageURL) {
        if (list == null) return@LaunchedEffect
        val kind = when (list.kind) {
            SpottyFlyListKind.Playlist -> SpottyFlyItemKind.Playlist
            SpottyFlyListKind.Album -> SpottyFlyItemKind.Album
            SpottyFlyListKind.LikedSongs -> SpottyFlyItemKind.Liked
        }
        shelves.describe(SpottyFlyItem(kind, list.id, title, imageURL))
    }
    LaunchedEffect(downloading, tracks, title, imageURL) {
        if (list == null || !downloading) return@LaunchedEffect
        downloader.describe(list, title, imageURL)
        if (imageURL.isNotBlank()) {
            SingletonImageLoader.get(context).enqueue(ImageRequest.Builder(context).data(imageURL).build())
        }
        downloader.addSongs(list, tracks)
        // Fetch the covers too, so they are on the phone when there is no connection.
        tracks.flatMap { it.album?.thumbnails.orEmpty() + it.thumbnails.orEmpty() }
            .map { it.url }
            .distinct()
            .forEach { SingletonImageLoader.get(context).enqueue(ImageRequest.Builder(context).data(it).build()) }
    }
    toRemove?.let { count ->
        RemoveDownloadsDialog(
            count,
            onDismiss = { toRemove = null },
            onAgain = if (downloader.canFetchNow()) {
                {
                    toRemove = null
                    if (list != null) downloader.launchRedownload(list)
                }
            } else null,
            onConfirm = {
                toRemove = null
                // Not tied to this page: leaving it mustn't stop the removal halfway.
                if (list != null) downloader.launchTurnOff(list)
            },
        )
    }
    var more by remember(list) { mutableStateOf(false) }
    var sorting by remember(list) { mutableStateOf(false) }
    var copying by remember(list) { mutableStateOf(false) }
    val tools = LocalSpottyFlyListTools.current
    val playback: RemotePlaybackController = koinInject()
    val snackbar = LocalAppSnackbarHostState.current
    val addedToQueue = stringResource(Res.string.spottyfly_added_queue)
    val playingNext = stringResource(Res.string.spottyfly_playing_next)
    val copySaved = stringResource(Res.string.spottyfly_copied)
    val copier = rememberCopier()
    var copied by remember(list) { mutableStateOf(false) }
    val listed = lists.firstOrNull { it.list == list }?.tracks.orEmpty()
    val songs = remember(tracks, listed) { (listed + tracks).distinctBy { it.id } }
    val holyCopy = rememberHolyCopyOffered(songs)
    fun askToRemove() {
        if (list != null) scope.launch { toRemove = downloader.removable(list) }
    }
    // When playing elsewhere a chooser follows, so nothing has been added yet.
    fun queued(message: String, add: () -> Unit) {
        more = false
        val here = !playback.isRemoteConnected()
        add()
        if (here) scope.launch { snackbar?.showSnackbar(message) }
    }
    if (more) SpottyFlySheet(title, { more = false }) {
        val shown = tools?.songs.orEmpty()
        if (!isJamGuest && tools != null && shown.isNotEmpty()) {
            DeviceRow(stringResource(Res.string.spottyfly_play_next), null) {
                queued(playingNext) { tools.onPlayNext(shown) }
            }
        }
        if (!isJamGuest) DeviceRow(stringResource(Res.string.spottyfly_add_queue), null) {
            queued(addedToQueue, onAddToQueue)
        }
        if (tools != null && shown.isNotEmpty()) {
            DeviceRow(stringResource(Res.string.spottyfly_add_to_playlist), null) {
                more = false
                tools.onAddToPlaylist(shown)
            }
            tools.onAddToJam?.let { jam ->
                DeviceRow(stringResource(Res.string.track_list_add_all_to_jam), null) {
                    more = false
                    jam(shown)
                }
            }
            DeviceRow(stringResource(Res.string.track_list_sort), stringResource(tools.sort.label)) {
                more = false
                sorting = true
            }
        }
        if (list != null && list.kind != SpottyFlyListKind.LikedSongs && tracks.isNotEmpty()) {
            DeviceRow(stringResource(if (copied) Res.string.spottyfly_copied else Res.string.spottyfly_save_copy), null) {
                more = false
                if (!copied) {
                    copied = true
                    scope.launch {
                        runCatching { copier(list.kind == SpottyFlyListKind.Album, list.id, title) }
                            .onSuccess { snackbar?.showSnackbar(copySaved) }
                            .onFailure { copied = false }
                    }
                }
            }
        }
        // With nothing to keep it by, the songs can only be fetched one by one.
        if (list == null && tools != null && shown.isNotEmpty()) {
            DeviceRow(stringResource(Res.string.spottyfly_download_all), null) {
                more = false
                tools.onDownload(shown)
            }
        }
        if (onEdit != null) DeviceRow(stringResource(Res.string.spottyfly_edit), null) {
            more = false
            onEdit()
        }
        if (downloading) DeviceRow(stringResource(Res.string.spottyfly_download_remove), null) {
            more = false
            askToRemove()
        }
        if (holyCopy) DeviceRow(stringResource(Res.string.spottyfly_holy_copy), null) {
            more = false
            copying = true
        }
    }
    if (sorting && tools != null) SpottyFlySortSheet(tools.sort, tools.onSort) { sorting = false }
    if (copying) SpottyFlyHolyCopySheet(
        title, songs, askFirst = list?.kind != SpottyFlyListKind.Album, onClose = { copying = false },
    )
    val muted = MillenniumTheme.colors.muted
    val accent = MillenniumTheme.colors.accent

    Box(Modifier.fillMaxWidth()) {
        ColourWash(imageURL, Modifier.matchParentSize())
        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 16.dp, top = 48.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val art = Modifier.size(220.dp).align(Alignment.CenterHorizontally)
            if (imageURL.isBlank() && imageResource != null) {
                Image(painterResource(imageResource), null, art, contentScale = ContentScale.Crop)
            } else {
                Cover(imageURL, art)
            }
            Words(title, 24, weight = FontWeight.ExtraBold, lines = 2)
            if (description.isNotBlank()) Words(description, 13, color = muted, lines = 2)
            Row(
                Modifier.clickable(onClick = onOwnerClick),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val source = list?.let {
                    spottyFlyListSource(if (it.kind == SpottyFlyListKind.LikedSongs) SAVED_TRACKS_COLLECTION_ID else it.id)
                }.orEmpty()
                if (source.isBlank()) Cover(ownerImageURL, Modifier.size(24.dp), CircleShape)
                else SpottyFlySourceBadge(source, size = 20.dp)
                val where = when {
                    list?.kind != SpottyFlyListKind.Playlist -> null
                    source == OWN_SOURCE_ID || source == HOLYARRS_ID || source.isBlank() -> null
                    else -> stringResource(Res.string.spottyfly_cloud)
                }
                Words(listOfNotNull(where, ownerName).joinToString(" • "), 13, weight = FontWeight.Bold)
            }
            val cloudList = list?.takeIf { it.kind == SpottyFlyListKind.Playlist }
            if (cloudList != null) SpottyFlyCloudSyncStatus(cloudList.id)
            val reread = LocalSpottyFlyReload.current ?: rememberSpottyFlyReread {}
            SpottyFlyListRow(
                finding = tools?.finding == true,
                onFind = tools?.onFind,
                onMore = { more = true },
                playing = isPlaying,
                onShuffle = onShufflePlay.takeIf { !isJamGuest },
                onPlay = onPlay.takeIf { !isJamGuest },
            ) {
                // What HolyArrs holds is in the library already, and no service knows it by this id.
                if (showFollowButton && list?.id?.let(::ofHolyArrs) != true) RoundButton(
                    if (isFollowing) SpottyFlyIcons.Liked else SpottyFlyIcons.Like,
                    stringResource(if (isFollowing) Res.string.spottyfly_saved else Res.string.spottyfly_save),
                    tint = if (isFollowing) accent else muted,
                    enabled = !isFollowLoading,
                    onClick = onFollowClick,
                )
                // Once everything has arrived there is nothing left to press: removing it is under the dots.
                val complete = downloading && progress != null && progress.done >= progress.total
                if (list != null && !complete) ListDownloadButton(
                    progress = progress.takeIf { downloading },
                    tracks = lists.firstOrNull { it.list == list }?.tracks.orEmpty(),
                    enabled = downloading || tracks.isNotEmpty(),
                    downloading = downloading,
                    onRetry = { scope.launch { downloader.retryFailed() } },
                ) {
                    scope.launch {
                        if (downloading) toRemove = downloader.removable(list)
                        else downloader.turnOn(list, tracks, title, imageURL)
                    }
                }
                if (cloudList != null) SpottyFlyCloudSyncButton(cloudList.id, title, description, reread)
                if (onAddSongs != null) RoundButton(
                    SpottyFlyIcons.Add, stringResource(Res.string.spottyfly_add_songs), tint = muted, onClick = onAddSongs,
                )
            }
            if (downloading && progress != null) DownloadStatusLine(progress) {
                scope.launch { downloader.retryFailed() }
            }
        }
    }
}

/** The list's switch: a ring filling as songs arrive, red when some would not come. */
@Composable
internal fun ListDownloadButton(
    progress: SpottyFlyListProgress?,
    tracks: List<MetadataTrack>,
    enabled: Boolean,
    downloading: Boolean,
    onRetry: () -> Unit,
    onClick: () -> Unit,
) {
    val manager: DownloadManager = koinInject()
    val items by manager.downloadsFlow.collectAsState()
    val description = stringResource(if (downloading) Res.string.spottyfly_download_remove else Res.string.spottyfly_download_all)
    val unfinished = progress != null && progress.done < progress.total
    if (progress == null || !unfinished) {
        RoundButton(
            SpottyFlyIcons.Download, description,
            tint = if (downloading) MillenniumTheme.colors.accent else MillenniumTheme.colors.muted,
            enabled = enabled, onClick = onClick,
        )
        return
    }
    // Nothing more is coming: what is short has been given up on, or left out.
    val settled = progress.done + progress.failed + progress.leftOut + progress.awaited >= progress.total
    val stuck = progress.failed > 0 && settled && progress.waiting == SpottyFlyWait.None
    val ids = tracks.mapTo(HashSet()) { it.id }
    val partial = items.filter { it.status == DownloadStatus.Downloading && it.track?.id in ids }
        .sumOf { spottyFlyFraction(it).toDouble() }.toFloat()
    val fraction = ((progress.done + partial) / progress.total.coerceAtLeast(1)).coerceIn(0f, 1f)
    Box(
        Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button, onClick = if (stuck) onRetry else onClick),
        contentAlignment = Alignment.Center,
    ) {
        DownloadRing(
            fraction,
            when {
                stuck -> AppTheme.colors.error
                settled || progress.waiting != SpottyFlyWait.None -> MillenniumTheme.colors.muted
                else -> MillenniumTheme.colors.accent
            },
            if (stuck) stringResource(Res.string.spottyfly_download_retry) else description,
            Modifier.size(24.dp),
            pulsing = !settled && progress.waiting == SpottyFlyWait.None,
        )
    }
}

@Composable
internal fun DownloadStatusLine(progress: SpottyFlyListProgress, onRetry: () -> Unit) {
    val (done, total, failed, waiting, leftOut, awaited) = progress
    val finished = done >= total
    val settled = done + failed + leftOut + awaited >= total
    val text = when {
        finished -> stringResource(Res.string.spottyfly_downloaded)
        settled && awaited > 0 -> stringResource(Res.string.spottyfly_holyarrs_list, done, total, awaited)
        settled && failed == 0 -> stringResource(Res.string.spottyfly_download_left_out, done, total, leftOut)
        waiting == SpottyFlyWait.Wifi -> stringResource(Res.string.spottyfly_waiting_wifi, done, total)
        waiting == SpottyFlyWait.Connection -> stringResource(Res.string.spottyfly_waiting_connection, done, total)
        waiting == SpottyFlyWait.Space -> stringResource(Res.string.spottyfly_waiting_space, done, total)
        settled -> stringResource(Res.string.spottyfly_download_failed, done, total)
        else -> stringResource(Res.string.spottyfly_downloading_count, done, total)
    }
    val retry = !finished && failed > 0 && settled && waiting == SpottyFlyWait.None
    Box(if (retry) Modifier.clickable(onClick = onRetry) else Modifier) {
        Words(text, 12, color = MillenniumTheme.colors.accent, lines = 2)
    }
}

@Composable
internal fun RemoveDownloadsDialog(count: Int, onDismiss: () -> Unit, onAgain: (() -> Unit)?, onConfirm: () -> Unit) {
    val dialogGlass = spottyFlyDialogGlass()
    MillenniumDialog(modifier = dialogGlass ?: Modifier, panelBackground = dialogGlass?.let { SolidColor(Color.Transparent) }, visible = true, onDismissRequest = onDismiss) {
        MillenniumDialogHeader(background = spottyFlyDialogBar()) {
            MillenniumDialogTitle(text = stringResource(Res.string.spottyfly_remove_title))
        }
        MillenniumDialogBody {
            Words(
                if (count == 0) stringResource(Res.string.spottyfly_remove_nothing)
                else stringResource(Res.string.spottyfly_remove_body, count),
                14,
                lines = 6,
            )
            if (count > 0 && onAgain != null) Words(
                stringResource(Res.string.spottyfly_again),
                14,
                Modifier.padding(top = 16.dp).clickable(onClick = onAgain),
                color = MillenniumTheme.colors.accent,
                lines = 3,
            )
        }
        MillenniumDialogFooter(background = spottyFlyDialogBar()) {
            MillenniumButton(onClick = onDismiss, style = MillenniumButtonStyle.Secondary) {
                Text(stringResource(Res.string.spottyfly_cancel))
            }
            MillenniumButton(onClick = onConfirm) {
                Text(stringResource(Res.string.spottyfly_remove))
            }
        }
    }
}
