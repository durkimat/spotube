/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.spotube.core.audioplayer.AudioPlayerQueue
import org.spotube.spotube.core.audioplayer.QueueEntry
import org.spotube.spotube.core.ui.component.cards.MediaArtwork
import org.spotube.spotube.modules.library.local.LocalCollectionTrack
import org.spotube.spotube.modules.library.local.LocalMediaCollectionsRepository
import org.spotube.spotube.modules.shell.LocalAppShellBottomInset
import org.spotube.spotube.modules.shell.LocalAppSnackbarHostState
import spotube.composeapp.generated.resources.*

/**
 * An album, artist or playlist of the files on the phone, laid out as a playlist's page is.
 * [menu] is what else can be done with it, under the dots.
 */
@Composable
internal fun SpottyFlyLocalCollection(
    title: String,
    detail: String,
    artwork: ByteArray?,
    round: Boolean,
    tracks: List<LocalCollectionTrack>,
    playing: Boolean,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    onTrackClick: (String) -> Unit,
    onRemoveTrack: ((String) -> Unit)?,
    onAddSongs: (() -> Unit)?,
    menu: List<Pair<String, () -> Unit>>,
) {
    val queue: AudioPlayerQueue = koinInject()
    val collections: LocalMediaCollectionsRepository = koinInject()
    val files by collections.tracks.collectAsState()
    val scope = rememberCoroutineScope()
    val colors = MillenniumTheme.colors
    val snackbar = LocalAppSnackbarHostState.current
    val addedToQueue = stringResource(Res.string.spottyfly_added_queue)
    val playingNext = stringResource(Res.string.spottyfly_playing_next)
    var more by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<LocalCollectionTrack?>(null) }
    var finding by remember { mutableStateOf(false) }
    val find = rememberTextFieldState()
    val wanted = find.text.toString().trim()
    val shown = remember(tracks, wanted) {
        if (wanted.isEmpty()) tracks else tracks.filter {
            it.title.contains(wanted, ignoreCase = true) || it.subtitle.orEmpty().contains(wanted, ignoreCase = true)
        }
    }
    fun closeFind() {
        finding = false
        find.clearText()
    }

    fun queued(chosen: List<LocalCollectionTrack>, next: Boolean) {
        val entries = chosen.mapNotNull { track ->
            files.firstOrNull { track.path in it.referencePaths }?.let {
                QueueEntry.LocalTrack(
                    name = it.name, artists = it.artists, duration = it.durationMs, album = it.album,
                    coverBytes = it.coverBytes, url = track.path,
                )
            }
        }
        if (entries.isEmpty()) return
        scope.launch {
            if (next) queue.addAllAfterCurrent(entries) else queue.addAllToQueue(entries)
            snackbar?.showSnackbar(if (next) playingNext else addedToQueue)
        }
    }

    val listState = rememberLazyListState()
    val scrolled by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 } }
    SpottyFlyFindScroll(listState, 1, finding, find, underBar = false)
    Column(Modifier.fillMaxSize()) {
        SpottyFlyPageBar(if (scrolled) title else "", solid = scrolled, playing = playing, onPlay = onPlay.takeIf { scrolled })
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(), state = listState,
            contentPadding = PaddingValues(bottom = LocalAppShellBottomInset.current + 16.dp),
        ) {
            item {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    MediaArtwork(
                        artwork, title, Modifier.size(180.dp).align(Alignment.CenterHorizontally),
                        shape = if (round) CircleShape else RoundedCornerShape(8.dp),
                    )
                    Words(title, 24, weight = FontWeight.ExtraBold, lines = 2)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SpottyFlySourceBadge(PHONE_SOURCE_ID, size = 18.dp)
                        Words(
                            stringResource(Res.string.spottyfly_phone) + " • " + detail, 13, color = colors.muted, lines = 3,
                        )
                    }
                    SpottyFlyListRow(
                        finding = finding,
                        onFind = { if (finding) closeFind() else finding = true },
                        onMore = { more = true },
                        playing = playing,
                        onShuffle = onShuffle,
                        onPlay = onPlay,
                    ) {
                        if (onAddSongs != null) RoundButton(
                            SpottyFlyIcons.Add, stringResource(Res.string.spottyfly_add_songs), tint = colors.muted,
                            onClick = onAddSongs,
                        )
                    }
                    if (tracks.isEmpty()) Words(
                        stringResource(Res.string.local_playlist_empty), 14, color = colors.muted, lines = 4,
                    )
                }
            }
            if (finding) item { SpottyFlyFindRow(find, ::closeFind) }
            itemsIndexed(shown, key = { _, track -> track.path }) { _, track ->
                Row(
                    Modifier.fillMaxWidth()
                        .combinedClickable(onClick = { onTrackClick(track.path) }, onLongClick = { menuFor = track })
                        .padding(horizontal = 16.dp, vertical = rowSpace(6.dp)),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    MediaArtwork(track.artwork, track.title, Modifier.size(64.dp), shape = RoundedCornerShape(4.dp))
                    Column(Modifier.weight(1f)) {
                        Words(track.title, 15, weight = FontWeight.Medium)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SpottyFlySourceBadge(PHONE_SOURCE_ID, Modifier.padding(end = 4.dp), 13.dp)
                            Words(track.subtitle.orEmpty(), 12, color = colors.muted)
                        }
                    }
                    RoundButton(SpottyFlyIcons.More, stringResource(Res.string.track_list_bulk_actions), tint = colors.muted) {
                        menuFor = track
                    }
                }
            }
            SpottyFlyFindSpace(finding)
        }
    }

    if (more) SpottyFlySheet(title, { more = false }) {
        if (shown.isNotEmpty()) {
            DeviceRow(stringResource(Res.string.spottyfly_play_next), null) {
                more = false
                queued(shown, next = true)
            }
            DeviceRow(stringResource(Res.string.spottyfly_add_queue), null) {
                more = false
                queued(shown, next = false)
            }
        }
        menu.forEach { (label, action) ->
            DeviceRow(label, null) {
                more = false
                action()
            }
        }
    }
    menuFor?.let { track ->
        SpottyFlySheet(track.title, { menuFor = null }) {
            DeviceRow(stringResource(Res.string.spottyfly_play_next), null) {
                menuFor = null
                queued(listOf(track), next = true)
            }
            DeviceRow(stringResource(Res.string.spottyfly_add_queue), null) {
                menuFor = null
                queued(listOf(track), next = false)
            }
            if (onRemoveTrack != null) DeviceRow(stringResource(Res.string.spottyfly_own_remove_song), null) {
                menuFor = null
                onRemoveTrack(track.path)
            }
        }
    }
}

/** The top of an artist's page, laid out as a playlist's is. */
@Composable
internal fun SpottyFlyArtistHeader(
    id: String,
    name: String,
    picture: String?,
    detail: String,
    saved: Boolean,
    saving: Boolean,
    onSave: (() -> Unit)?,
    topTracks: List<org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack>,
    onPlay: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    onDownload: () -> Unit,
) {
    val queue: AudioPlayerQueue = koinInject()
    val scope = rememberCoroutineScope()
    val colors = MillenniumTheme.colors
    var more by remember(id) { mutableStateOf(false) }
    var adding by remember(id) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Cover(picture, Modifier.size(180.dp).align(Alignment.CenterHorizontally), CircleShape)
        Words(name, 24, weight = FontWeight.ExtraBold, lines = 2)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SpottyFlySourceBadge(spottyFlyListSource(id), size = 18.dp)
            Words(detail, 13, color = colors.muted, lines = 2)
        }
        SpottyFlyListRow(
            finding = false,
            onFind = null,
            onMore = { more = true },
            playing = false,
            onShuffle = {
                if (topTracks.isNotEmpty()) scope.launch {
                    queue.load(topTracks.shuffled().map { QueueEntry.StreamingTrack(it, "") }, autoPlay = true)
                }
            },
            onPlay = onPlay,
        ) {
            if (onSave != null) RoundButton(
                if (saved) SpottyFlyIcons.Liked else SpottyFlyIcons.Like,
                stringResource(if (saved) Res.string.spottyfly_saved else Res.string.spottyfly_save),
                tint = if (saved) colors.accent else colors.muted,
                enabled = !saving,
                onClick = onSave,
            )
        }
    }
    if (more) SpottyFlySheet(name, { more = false }) {
        DeviceRow(stringResource(Res.string.spottyfly_play_next), null) {
            more = false
            onPlayNext()
        }
        DeviceRow(stringResource(Res.string.spottyfly_add_queue), null) {
            more = false
            onAddToQueue()
        }
        DeviceRow(stringResource(Res.string.spottyfly_add_to_playlist), null) {
            more = false
            adding = true
        }
        DeviceRow(stringResource(Res.string.spottyfly_download_all), null) {
            more = false
            onDownload()
        }
    }
    if (adding) SpottyFlyAddSongs(topTracks) { adding = false }
}

/** A row of albums, artists or playlists on an artist's page, asking for more as its end is reached. */
@Composable
internal fun <T> SpottyFlyArtistShelf(
    title: String,
    items: List<T>,
    onLoadMore: () -> Unit,
    tile: @Composable (T) -> Unit,
) {
    val state: LazyListState = rememberLazyListState()
    val more by rememberUpdatedState(onLoadMore)
    LaunchedEffect(state) {
        snapshotFlow { state.layoutInfo.visibleItemsInfo.lastOrNull()?.index to state.layoutInfo.totalItemsCount }
            .distinctUntilChanged()
            .collect { (last, total) -> if (last != null && total > 0 && last >= total - 2) more() }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SpottyFlySectionTitle(title)
        LazyRow(
            state = state,
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            itemsIndexed(items) { _, item -> tile(item) }
        }
    }
}
