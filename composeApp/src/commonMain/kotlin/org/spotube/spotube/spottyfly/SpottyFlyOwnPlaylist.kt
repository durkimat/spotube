/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.runtime.produceState
import org.spotube.plugin_interfaces.plugin_apis.metadata.playlist.MetadataPlaylist
import org.spotube.spotube.modules.library.LibraryRepository
import org.spotube.spotube.core.ui.theming.AppIcon
import org.spotube.spotube.core.ui.component.TrackSortOption
import org.spotube.spotube.modules.shell.LocalAppSnackbarHostState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import org.jetbrains.compose.resources.pluralStringResource
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import io.github.vinceglb.filekit.dialogs.FileKitType
import io.github.vinceglb.filekit.dialogs.compose.rememberFilePickerLauncher
import io.github.vinceglb.filekit.readBytes
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.spotube.modules.saved_tracks.SavedTracksRepository
import org.spotube.millennium.composables.MillenniumTextField
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.spotube.core.audioplayer.AudioPlayerQueue
import org.spotube.spotube.core.audioplayer.QueueCollectionEntry
import org.spotube.spotube.core.audioplayer.QueueEntry
import org.spotube.spotube.core.navigation.NavigationCommands
import org.spotube.spotube.core.navigation.Routes
import org.spotube.spotube.core.playback.CollectionPlaybackHelper
import org.spotube.spotube.core.remote.RemoteCollectionType
import org.spotube.spotube.modules.library.local.encodeLocalCoverThumbnail
import org.spotube.spotube.modules.shell.LocalAppShellBottomInset
import spotube.composeapp.generated.resources.*

/** A chosen picture, or else the first song's cover. */
internal fun ownCover(playlists: SpottyFlyPlaylists, playlist: OwnPlaylist): String? =
    playlists.picturePath(playlist)
        ?: playlist.songs.firstNotNullOfOrNull { it.track.album?.thumbnails?.firstOrNull()?.url }

/** One of the listener's own playlists. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SpottyFlyOwnPlaylistPage(id: String) {
    val store: SpottyFlyPlaylists = koinInject()
    val queue: AudioPlayerQueue = koinInject()
    val downloader: SpottyFlyDownloader = koinInject()
    val navigation: NavigationCommands = koinInject()
    val shelves: SpottyFlyShelves = koinInject()
    val all by store.playlists.collectAsState()
    val marked by downloader.lists.collectAsState()
    val scope = rememberCoroutineScope()
    val colors = MillenniumTheme.colors
    var editing by remember(id) { mutableStateOf(false) }
    var more by remember(id) { mutableStateOf(false) }
    var copying by remember(id) { mutableStateOf(false) }
    var menuFor by remember(id) { mutableStateOf<OwnSong?>(null) }
    var sorting by remember(id) { mutableStateOf(false) }
    var adding by remember(id) { mutableStateOf(false) }
    var finding by rememberSaveable(id) { mutableStateOf(false) }
    var sortBy by rememberSaveable(id) { mutableStateOf(TrackSortOption.None) }
    var toRemove by remember(id) { mutableStateOf<Int?>(null) }
    val find = rememberTextFieldState()
    val snackbar = LocalAppSnackbarHostState.current
    val addedToQueue = stringResource(Res.string.spottyfly_added_queue)
    val playingNext = stringResource(Res.string.spottyfly_playing_next)
    val allProgress by downloader.progress.collectAsState()
    val onRadio = id == RADIO_PLAYLIST_ID
    val playlist = all.firstOrNull { it.id == id }
    val songs = playlist?.songs.orEmpty()
    val tracks = songs.map { it.track }
    val list = SpottyFlyListId(SpottyFlyListKind.Playlist, id)
    val downloading = marked.any { it.list == list }
    val cover = playlist?.let { ownCover(store, it) }
    val progress = allProgress[list]
    val wanted = find.text.toString().trim()
    val shown = remember(songs, wanted, sortBy) {
        val found = if (wanted.isEmpty()) songs else songs.filter { song ->
            listOf(song.track.title, song.track.album?.title.orEmpty(), song.track.artists.joinToString(" ") { it.name })
                .any { it.contains(wanted, ignoreCase = true) }
        }
        when (sortBy) {
            TrackSortOption.None -> found
            TrackSortOption.Title -> found.sortedBy { it.track.title.lowercase() }
            TrackSortOption.Artist -> found.sortedBy { it.track.artists.firstOrNull()?.name?.lowercase().orEmpty() }
            TrackSortOption.Album -> found.sortedBy { it.track.album?.title?.lowercase() }
            TrackSortOption.Duration -> found.sortedBy { it.track.durationMs }
        }
    }
    fun closeFind() {
        finding = false
        find.clearText()
    }

    // A song added to a downloaded playlist is downloaded too.
    LaunchedEffect(downloading, tracks, playlist?.name) {
        if (!downloading || playlist == null) return@LaunchedEffect
        downloader.describe(list, playlist.name, cover.orEmpty())
        downloader.addSongs(list, tracks)
    }

    fun play(from: Int, shuffle: Boolean = false) {
        if (tracks.isEmpty()) return
        val order = if (shuffle) tracks.shuffled() else tracks
        val entry = QueueCollectionEntry.Playlist(id)
        shelves.played(entry)
        scope.launch {
            queue.load(
                order.map { QueueEntry.StreamingTrack(it, "") },
                autoPlay = true, startPosition = from, collectionEntry = entry,
            )
        }
    }

    val queued by queue.currentCollectionEntryFlow.collectAsState()
    val button = rememberCollectionPlayButton((queued as? QueueCollectionEntry.Playlist)?.id == id) { play(0) }

    val listState = rememberLazyListState()
    SpottyFlyFindScroll(listState, 1, finding, find, underBar = false)

    val sync: SpottyFlySync = koinInject()
    SpottyFlySyncOnOpen(playlist)
    SpottyFlyPagePull({ sync.launchSync(id) }, Modifier.fillMaxSize(), enabled = playlist?.link != null) {
    Column(Modifier.fillMaxSize()) {
    SpottyFlyPageBar(playlist?.name.orEmpty(), solid = true, playing = false, onPlay = null)
    LazyColumn(
        Modifier.weight(1f).fillMaxWidth(), state = listState,
        contentPadding = PaddingValues(bottom = LocalAppShellBottomInset.current + 16.dp),
    ) {
        item {
            if (playlist == null) return@item
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (onRadio && cover == null) RadioLikedCover(Modifier.size(180.dp).align(Alignment.CenterHorizontally))
                else Cover(cover, Modifier.size(180.dp).align(Alignment.CenterHorizontally))
                Words(playlist.name, 24, weight = FontWeight.ExtraBold, lines = 2)
                if (playlist.description.isNotBlank()) Words(playlist.description, 13, color = colors.muted, lines = 3)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SpottyFlySourceBadge(playlist.link?.pluginId ?: OWN_SOURCE_ID, size = 18.dp)
                    Words(
                        stringResource(
                            if (playlist.link == null) Res.string.spottyfly_yours else Res.string.spottyfly_cloud,
                        ) + " • " +
                            pluralStringResource(Res.plurals.spottyfly_song_count, songs.size, songs.size),
                        13, color = colors.muted,
                    )
                }
                SpottyFlyOwnSyncStatus(playlist)
                SpottyFlyListRow(
                    finding = finding,
                    onFind = { if (finding) closeFind() else finding = true },
                    onMore = { more = true },
                    playing = button.playing,
                    onShuffle = { play(0, shuffle = true) },
                    onPlay = button.onClick,
                ) {
                    val complete = downloading && progress != null && progress.done >= progress.total
                    if (!complete) ListDownloadButton(
                        progress = progress.takeIf { downloading },
                        tracks = tracks,
                        enabled = downloading || tracks.isNotEmpty(),
                        downloading = downloading,
                        onRetry = { scope.launch { downloader.retryFailed() } },
                    ) {
                        scope.launch {
                            if (downloading) toRemove = downloader.removable(list)
                            else downloader.turnOn(list, tracks, playlist.name, cover.orEmpty())
                        }
                    }
                    SpottyFlyOwnSyncButton(playlist)
                    RoundButton(SpottyFlyIcons.Add, stringResource(Res.string.spottyfly_add_songs), tint = colors.muted) {
                        navigation.navigateTo(Routes.Search)
                    }
                }
                if (downloading && progress != null) DownloadStatusLine(progress) {
                    scope.launch { downloader.retryFailed() }
                }
                if (songs.isEmpty()) Words(
                    stringResource(Res.string.spottyfly_own_empty), 14, color = colors.muted, lines = 4,
                )
            }
        }
        if (finding) item { SpottyFlyFindRow(find, ::closeFind) }
        itemsIndexed(shown, key = { _, song -> song.track.id }) { _, song ->
            val track = song.track
            SpottyFlySwipeToQueue(true, { scope.launch { queue.addToQueue(QueueEntry.StreamingTrack(track, "")) } }) {
                Row(
                    Modifier.fillMaxWidth()
                        .combinedClickable(onClick = { play(tracks.indexOfFirst { it.id == track.id }) }, onLongClick = { menuFor = song })
                        .padding(horizontal = 16.dp, vertical = rowSpace(6.dp)),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Cover(track.album?.thumbnails?.firstOrNull()?.url, Modifier.size(48.dp))
                    Column(Modifier.weight(1f)) {
                        Words(track.title, 15, weight = FontWeight.Medium)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SpottyFlySongBadge(track)
                            SpottyFlyDownloadBadge(track)
                            Words(track.artists.joinToString { it.name }, 12, color = colors.muted)
                        }
                        if (onRadio && song.station.isNotEmpty()) {
                            Words("${song.station} · ${dayName(song.heard)}", 11, color = colors.accent)
                        }
                    }
                    RoundButton(SpottyFlyIcons.More, stringResource(Res.string.track_list_bulk_actions), tint = colors.muted) {
                        menuFor = song
                    }
                }
            }
        }
        SpottyFlyFindSpace(finding)
    }
    }
    }

    val holyCopy = rememberHolyCopyOffered(tracks)
    if (more && playlist != null) SpottyFlySheet(playlist.name, { more = false }) {
        val entries = shown.map { QueueEntry.StreamingTrack(it.track, "") }
        if (entries.isNotEmpty()) {
            DeviceRow(stringResource(Res.string.spottyfly_play_next), null) {
                more = false
                scope.launch {
                    queue.addAllAfterCurrent(entries)
                    snackbar?.showSnackbar(playingNext)
                }
            }
            DeviceRow(stringResource(Res.string.spottyfly_add_queue), null) {
                more = false
                scope.launch {
                    queue.addAllToQueue(entries)
                    snackbar?.showSnackbar(addedToQueue)
                }
            }
            DeviceRow(stringResource(Res.string.spottyfly_add_to_playlist), null) {
                more = false
                adding = true
            }
            DeviceRow(stringResource(Res.string.track_list_sort), stringResource(sortBy.label)) {
                more = false
                sorting = true
            }
        }
        DeviceRow(stringResource(Res.string.spottyfly_edit), null) {
            more = false
            editing = true
        }
        if (downloading) DeviceRow(stringResource(Res.string.spottyfly_download_remove), null) {
            more = false
            scope.launch { toRemove = downloader.removable(list) }
        }
        if (holyCopy) DeviceRow(stringResource(Res.string.spottyfly_holy_copy), null) {
            more = false
            copying = true
        }
    }
    if (sorting) SpottyFlySortSheet(sortBy, { sortBy = it }) { sorting = false }
    val adder = rememberAdder()
    if (adding) SpottyFlyAddToPlaylist(onDismiss = { adding = false }) { target -> adder(target, shown) {} }
    toRemove?.let { count ->
        RemoveDownloadsDialog(
            count,
            onDismiss = { toRemove = null },
            onAgain = if (downloader.canFetchNow()) {
                {
                    toRemove = null
                    downloader.launchRedownload(list)
                }
            } else null,
            onConfirm = {
                toRemove = null
                downloader.launchTurnOff(list)
            },
        )
    }
    if (copying && playlist != null) SpottyFlyHolyCopySheet(playlist.name, tracks, askFirst = true, onClose = { copying = false })

    if (onRadio) menuFor?.let { song -> RadioSongMenu(song) { menuFor = null } }
    else menuFor?.let { song ->
        SpottyFlyOwnSongMenu(
            song.track,
            onRemove = { scope.launch { store.remove(id, listOf(song.track.id)) } },
            onClose = { menuFor = null },
        )
    }

    if (editing && playlist != null) SpottyFlyEditSheet(store, playlist, onDismiss = { editing = false }) {
        editing = false
        navigation.pop()
        scope.launch {
            downloader.launchTurnOff(list)
            store.delete(id)
        }
    }
}

/** A heart on the theme colour, until the listener chooses a picture. */
@Composable
private fun RadioLikedCover(modifier: Modifier) {
    val colors = MillenniumTheme.colors
    Box(
        modifier.clip(RoundedCornerShape(8.dp))
            .background(Brush.linearGradient(listOf(colors.accent, colors.accent.copy(alpha = 0.35f)))),
        contentAlignment = Alignment.Center,
    ) { AppIcon(SpottyFlyIcons.Liked, null, Modifier.size(72.dp), tint = Color.White) }
}

/** For a song liked on the radio, whose match may have been wrong. */
@Composable
private fun RadioSongMenu(song: OwnSong, onClose: () -> Unit) {
    val store: SpottyFlyPlaylists = koinInject()
    val favourites: SavedTracksRepository = koinInject()
    val keeps: SpottyFlyRadioKeeps = koinInject()
    val liked by favourites.savedTracksIdsFlow.collectAsState()
    val scope = rememberCoroutineScope()
    var choosing by remember { mutableStateOf(false) }
    if (choosing) {
        SpottyFlyWhichSong(
            song.said, song.track.id,
            onPick = { right -> scope.launch { keeps.correct(song.track.id, song.said, right) } },
            onDismiss = onClose,
        )
        return
    }
    SpottyFlySheet(song.track.title, onClose) {
        DeviceRow(stringResource(Res.string.spottyfly_liked_radio_move), null) {
            if (song.track.id !in liked) favourites.toggleSavedTrack(song.track.id, false)
            scope.launch {
                store.replace(RADIO_PLAYLIST_ID, song.track.id, null)
                onClose()
            }
        }
        if (song.said.isNotEmpty()) {
            DeviceRow(stringResource(Res.string.spottyfly_liked_radio_wrong), null) { choosing = true }
        }
        DeviceRow(stringResource(Res.string.spottyfly_liked_radio_remove), null) {
            scope.launch {
                store.replace(RADIO_PLAYLIST_ID, song.track.id, null)
                onClose()
            }
        }
    }
}

@Composable
internal fun SpottyFlyEditSheet(store: SpottyFlyPlaylists, playlist: OwnPlaylist, onDismiss: () -> Unit, onDelete: () -> Unit) {
    val scope = rememberCoroutineScope()
    val name = rememberTextFieldState(playlist.name)
    val description = rememberTextFieldState(playlist.description)
    var sure by remember { mutableStateOf(false) }
    val picker = rememberFilePickerLauncher(type = FileKitType.Image) { file ->
        if (file != null) scope.launch {
            encodeLocalCoverThumbnail(file.readBytes())?.let { store.edit(playlist.id, picture = it) }
        }
    }
    SpottyFlySheet(stringResource(Res.string.spottyfly_edit), onDismiss, typing = true) {
        MillenniumTextField(state = name, placeholder = stringResource(Res.string.spottyfly_own_name), modifier = Modifier.fillMaxWidth())
        Box(Modifier.padding(top = 8.dp)) {
            MillenniumTextField(
                state = description,
                placeholder = stringResource(Res.string.spottyfly_own_description),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Row(Modifier.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(stringResource(Res.string.spottyfly_choose_picture), false) { picker.launch() }
            FilterChip(stringResource(Res.string.spottyfly_save_changes), true) {
                scope.launch {
                    store.edit(playlist.id, name.text.toString(), description.text.toString())
                    onDismiss()
                }
            }
        }
        val service = playlist.link?.let { link ->
            val plugins: org.spotube.spotube.modules.plugin.PluginManager = koinInject()
            val state by plugins.state.collectAsState()
            (state as? org.spotube.spotube.modules.plugin.PluginManagerStates.Data)
                ?.plugins?.firstOrNull { it.id == link.pluginId }?.name ?: link.pluginId
        }
        DeviceRow(
            when {
                !sure -> stringResource(Res.string.spottyfly_own_delete)
                service != null -> stringResource(Res.string.spottyfly_sync_delete_confirm, service)
                else -> stringResource(Res.string.spottyfly_own_delete_confirm)
            },
            null,
        ) {
            if (sure) onDelete() else sure = true
        }
    }
}

/** Asks for a name and makes a playlist of the listener's own. */
@Composable
internal fun SpottyFlyNewPlaylist(onDismiss: () -> Unit, onMade: (OwnPlaylist) -> Unit) {
    val store: SpottyFlyPlaylists = koinInject()
    val scope = rememberCoroutineScope()
    val name = rememberTextFieldState()
    var making by remember { mutableStateOf(false) }
    SpottyFlySheet(stringResource(Res.string.spottyfly_own_new), onDismiss, typing = true) {
        Words(
            stringResource(Res.string.spottyfly_own_about), 13, Modifier.padding(bottom = 8.dp),
            color = MillenniumTheme.colors.muted, lines = 3,
        )
        MillenniumTextField(state = name, placeholder = stringResource(Res.string.spottyfly_own_name), modifier = Modifier.fillMaxWidth())
        Box(Modifier.padding(top = 12.dp)) {
            FilterChip(stringResource(Res.string.spottyfly_folder_create), true) {
                val typed = name.text.toString().trim()
                if (typed.isNotEmpty() && !making) {
                    making = true
                    scope.launch {
                        onMade(store.create(typed))
                    }
                }
            }
        }
    }
}

/** Makes a playlist of the listener's own from all the songs of a playlist or album. */
@Composable
internal fun rememberCopier(): suspend (album: Boolean, id: String, name: String) -> Unit {
    val store: SpottyFlyPlaylists = koinInject()
    val playback: CollectionPlaybackHelper = koinInject()
    val sourceOf: SpottyFlySourceOf = koinInject()
    return { album, id, name ->
        val type = if (album) RemoteCollectionType.Album else RemoteCollectionType.Playlist
        val songs = playback.resolveCollectionTracks(type, id).map { OwnSong(it, sourceOf(it.id)) }
        if (songs.isNotEmpty()) store.create(name, songs = songs)
    }
}

/** "Add to playlist": the listener's own, or a new one. */
@Composable
internal fun SpottyFlyAddToPlaylist(onDismiss: () -> Unit, onChosen: (String) -> Unit) {
    val store: SpottyFlyPlaylists = koinInject()
    val all by store.playlists.collectAsState()
    var naming by remember { mutableStateOf(false) }
    val library: LibraryRepository = koinInject()
    val account by produceState(emptyList<MetadataPlaylist>()) { value = library.editablePlaylists() }
    val cloud = stringResource(Res.string.spottyfly_cloud)
    fun choose(id: String) {
        onChosen(id)
        onDismiss()
    }
    if (naming) {
        SpottyFlyNewPlaylist(onDismiss) { choose(it.id) }
        return
    }
    SpottyFlySheet(stringResource(Res.string.library_add_to_playlist_title), onDismiss) {
        DeviceRow(stringResource(Res.string.spottyfly_own_new), null) { naming = true }
        all.forEach { playlist ->
            DeviceRow(playlist.name, pluralStringResource(Res.plurals.spottyfly_song_count, playlist.songs.size, playlist.songs.size)) {
                choose(playlist.id)
            }
        }
        val synced = all.mapNotNullTo(HashSet()) { it.link?.remoteId }
        account.filterNot { it.id in synced }.forEach { playlist -> DeviceRow(playlist.title, cloud) { choose(playlist.id) } }
    }
}
