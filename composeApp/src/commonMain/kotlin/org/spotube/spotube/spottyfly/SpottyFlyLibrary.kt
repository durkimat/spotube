/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import kotlinx.coroutines.CancellationException
import org.spotube.spotube.modules.library.LibraryRepository
import org.spotube.plugin_interfaces.plugin_apis.metadata.playlist.MetadataPlaylist
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.itemsIndexed
import kotlinx.coroutines.launch
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.audioplayer.AudioPlayerQueue
import org.spotube.spotube.core.audioplayer.QueueEntry
import org.spotube.spotube.modules.downloads.DownloadedTracks
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.spotube.millennium.composables.MillenniumTextField
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.spotube.core.navigation.NavigationCommands
import org.spotube.spotube.core.navigation.Routes
import org.spotube.spotube.modules.library.LibraryState
import org.spotube.spotube.modules.library.LibraryTab
import org.spotube.spotube.modules.library.album.LibraryAlbumEntry
import org.spotube.spotube.modules.library.album.LibraryAlbumsState
import org.spotube.spotube.modules.library.album.LibraryAlbumsViewModel
import org.spotube.spotube.modules.library.artist.LibraryArtistEntry
import org.spotube.spotube.modules.library.artist.LibraryArtistsState
import org.spotube.spotube.modules.library.artist.LibraryArtistsViewModel
import org.spotube.spotube.modules.library.playlist.LibraryPlaylistEntry
import org.spotube.spotube.modules.library.playlist.LibraryPlaylistsState
import org.spotube.spotube.modules.library.playlist.LibraryPlaylistsViewModel
import org.spotube.spotube.modules.library.playlist.PlaylistFormSheet
import org.spotube.spotube.modules.library.playlist.PlaylistFormSource
import org.spotube.spotube.modules.shell.LocalAppShellBottomInset
import org.spotube.spotube.resources.iconsax.Iconsax
import org.spotube.spotube.resources.iconsax.IconsaxAddSquare
import org.spotube.spotube.resources.iconsax.IconsaxCloseSquare
import org.spotube.spotube.resources.iconsax.IconsaxSearchBroken
import spotube.composeapp.generated.resources.*

private class LibraryRow(val key: String, val image: Any?, val title: String, val subtitle: String, val round: Boolean, val route: Routes?)

/** Your Library: one list, filtered by chips, over the same data as Spotube's library tabs. */
@Composable
internal fun SpottyFlyLibrary(libraryState: LibraryState = koinInject()) {
    val toolbar by libraryState.uiState.collectAsStateWithLifecycle()
    val navigation: NavigationCommands = koinInject()
    val offline = spottyFlyOffline()
    val prefs: SpottyFlyPrefs = koinInject()
    val grid by prefs.libraryGrid.collectAsState()
    // With no connection only what is on the phone is worth showing.
    val downloadedOnly = offline || toolbar.currentTab == LibraryTab.Downloads
    var kind by rememberSaveable { mutableStateOf<SpottyFlyListKind?>(null) }
    var allSongs by rememberSaveable { mutableStateOf(false) }
    val tab = if (downloadedOnly) LibraryTab.Downloads else toolbar.currentTab
    SpottyFlyBack(downloadedOnly && allSongs) { allSongs = false }

    Column(Modifier.fillMaxSize().background(MillenniumTheme.colors.background).statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SpottyFlyMenuAvatar()
            Words(stringResource(Res.string.spottyfly_tab_library), 22, Modifier.weight(1f), FontWeight.ExtraBold)
            if (toolbar.searchMode) {
                RoundButton(Iconsax.IconsaxCloseSquare, stringResource(Res.string.spottyfly_close), onClick = libraryState::closeSearch)
            } else {
                RoundButton(Iconsax.IconsaxSearchBroken, stringResource(Res.string.spottyfly_find), onClick = libraryState::openSearch)
            }
            if (toolbar.canCreatePlaylist) {
                RoundButton(Iconsax.IconsaxAddSquare, stringResource(Res.string.spottyfly_tab_create), onClick = libraryState::showCreatePlaylist)
            }
        }
        if (toolbar.searchMode) {
            MillenniumTextField(
                state = toolbar.searchState,
                placeholder = stringResource(Res.string.spottyfly_find),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            LazyRow(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!offline) items(
                    listOf(
                        LibraryTab.Playlists to Res.string.spottyfly_filter_playlists,
                        LibraryTab.Albums to Res.string.spottyfly_filter_albums,
                        LibraryTab.Artists to Res.string.spottyfly_filter_artists,
                        LibraryTab.Downloads to Res.string.spottyfly_filter_downloaded,
                    )
                ) { (target, label) ->
                    FilterChip(stringResource(label), tab == target) {
                        allSongs = false
                        kind = null
                        libraryState.onTabSelected(target)
                    }
                }
                if (downloadedOnly) items(
                    listOf(
                        SpottyFlyListKind.Playlist to Res.string.spottyfly_filter_playlists,
                        SpottyFlyListKind.Album to Res.string.spottyfly_filter_albums,
                    )
                ) { (target, label) ->
                    // Tapping the chosen one again shows everything.
                    FilterChip(stringResource(label), kind == target) {
                        allSongs = false
                        kind = if (kind == target) null else target
                    }
                }
            }
            RoundButton(
                if (grid) SpottyFlyIcons.Rows else SpottyFlyIcons.Grid,
                stringResource(if (grid) Res.string.spottyfly_view_list else Res.string.spottyfly_view_grid),
                Modifier.padding(end = 8.dp), iconSize = 20.dp,
            ) { prefs.setLibraryGrid(!grid) }
        }
        SpottyFlyOfflineNotice(Modifier.padding(bottom = 8.dp))
        when (tab) {
            LibraryTab.Albums -> Albums(navigation)
            LibraryTab.Artists -> Artists(navigation)
            LibraryTab.Downloads ->
                if (allSongs) Downloaded(onBack = { allSongs = false })
                else DownloadedLists(navigation, kind, toolbar.searchState.text.toString()) { allSongs = true }
            else -> Playlists(navigation)
        }
    }
    CreatePlaylist(toolbar.showCreatePlaylist, offline)
}

/** The playlists and albums whose download switch is on, each opened like any other. */
@Composable
private fun DownloadedLists(
    navigation: NavigationCommands,
    kind: SpottyFlyListKind?,
    query: String,
    onAllSongs: () -> Unit,
) {
    val lists = spottyFlyDownloadedLists()
    val all = stringResource(Res.string.spottyfly_all_downloads)
    val rows = lists.filter { kind == null || it.kind == kind || (kind == SpottyFlyListKind.Playlist && it.kind == SpottyFlyListKind.LikedSongs) }
        .filter { it.title.contains(query, ignoreCase = true) }
        .map { LibraryRow(it.key, it.image, it.title, it.subtitle, false, it.route) }
    val songs = if (kind == null && query.isBlank()) {
        listOf(LibraryRow("all-songs", null, all, "", false, null))
    } else emptyList()
    Entries(rows + songs, false, null, {}, { _, _ -> }, navigation, onAllSongs)
}

/** One downloaded list, ready to show. */
internal class SpottyFlyShelfList(
    val key: String,
    val kind: SpottyFlyListKind,
    val title: String,
    val subtitle: String,
    val image: String?,
    val route: Routes,
)

@Composable
internal fun spottyFlyDownloadedLists(
    downloader: SpottyFlyDownloader = koinInject(),
    library: LibraryRepository = koinInject(),
): List<SpottyFlyShelfList> {
    val marked by downloader.lists.collectAsState()
    // Only needed for lists downloaded before their names were kept.
    val saved by produceState(emptyList<MetadataPlaylist>(), marked.size) {
        value = try {
            library.savedPlaylists()?.items.orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
    }
    val playlist = stringResource(Res.string.spottyfly_type_playlist)
    val album = stringResource(Res.string.spottyfly_type_album)
    val liked = stringResource(Res.string.spottyfly_liked_songs)
    return marked.map { list ->
        val id = list.list.id
        val count = stringResource(Res.string.spottyfly_song_count, list.tracks.size)
        val first = list.tracks.firstOrNull()?.album
        val online = saved.firstOrNull { it.id == id }
        val key = list.list.kind.name + id
        when (list.list.kind) {
            SpottyFlyListKind.LikedSongs -> SpottyFlyShelfList(
                key, list.list.kind, liked, "$playlist • $count", null, Routes.SavedTracks,
            )
            SpottyFlyListKind.Album -> SpottyFlyShelfList(
                key, list.list.kind, list.title.ifBlank { first?.title ?: album }, "$album • $count",
                list.image.ifBlank { first?.thumbnails?.firstOrNull()?.url }, Routes.Album(id),
            )
            SpottyFlyListKind.Playlist -> SpottyFlyShelfList(
                key, list.list.kind, list.title.ifBlank { online?.title ?: playlist }, "$playlist • $count",
                list.image.ifBlank { online?.thumbnails?.firstOrNull()?.url ?: first?.thumbnails?.firstOrNull()?.url },
                Routes.Playlist(id),
            )
        }
    }
}

/** Says why there is less than usual, with the way back when it was the listener's choice. */
@Composable
internal fun SpottyFlyOfflineNotice(modifier: Modifier = Modifier, prefs: SpottyFlyPrefs = koinInject()) {
    val chosen by prefs.offline.collectAsState()
    if (!chosen) return
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Words(stringResource(Res.string.spottyfly_offline_on), 13, Modifier.weight(1f), color = MillenniumTheme.colors.muted, lines = 3)
        FilterChip(stringResource(Res.string.spottyfly_go_online), false) { prefs.setOffline(false) }
    }
}

@Composable
private fun CreatePlaylist(visible: Boolean, offline: Boolean, viewModel: LibraryPlaylistsViewModel = koinViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val form by viewModel.playlistFormState.collectAsStateWithLifecycle()
    val noAccount = (state as? LibraryPlaylistsState.Data)?.onlineAvailable == false
    PlaylistFormSheet(
        visible = visible,
        formState = form,
        onDismiss = viewModel::dismissCreatePlaylist,
        onSubmit = viewModel::createPlaylist,
        onImagePicked = viewModel::onPlaylistFormImagePicked,
        showSourceChoice = true,
        defaultSource = if (offline || noAccount) PlaylistFormSource.Local else PlaylistFormSource.Online,
    )
}

@Composable
private fun Playlists(
    navigation: NavigationCommands,
    viewModel: LibraryPlaylistsViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val data = state as? LibraryPlaylistsState.Data
    val playlist = stringResource(Res.string.spottyfly_type_playlist)
    val onDevice = stringResource(Res.string.spottyfly_on_device)
    val liked = LibraryRow("liked", null, stringResource(Res.string.spottyfly_liked_songs), playlist, false, Routes.SavedTracks)
    val rows = data?.items.orEmpty().map { entry ->
        when (entry) {
            is LibraryPlaylistEntry.Online -> LibraryRow(
                entry.id, entry.playlist.thumbnails.firstOrNull()?.url, entry.title,
                listOfNotNull(playlist, entry.playlist.owner?.displayName ?: entry.playlist.owner?.username).joinToString(" • "),
                false, Routes.Playlist(entry.id),
            )
            is LibraryPlaylistEntry.Local -> LibraryRow(
                entry.id, null, entry.title, "$playlist • $onDevice", false, Routes.LocalPlaylist(entry.id),
            )
        }
    }
    Entries(
        rows = if (data != null && data.query.isBlank()) listOf(liked) + rows else rows,
        loading = state is LibraryPlaylistsState.Loading,
        error = (state as? LibraryPlaylistsState.Error)?.message,
        onRetry = viewModel::refresh,
        onViewport = viewModel::onItemsVisible,
        navigation = navigation,
    )
}

@Composable
private fun Albums(navigation: NavigationCommands, viewModel: LibraryAlbumsViewModel = koinViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val album = stringResource(Res.string.spottyfly_type_album)
    val onDevice = stringResource(Res.string.spottyfly_on_device)
    val rows = (state as? LibraryAlbumsState.Data)?.items.orEmpty().map { entry ->
        when (entry) {
            is LibraryAlbumEntry.Online -> LibraryRow(
                entry.id, entry.album.thumbnails.firstOrNull()?.url, entry.title,
                "$album • " + entry.album.artists.joinToString { it.name }, false, Routes.Album(entry.id),
            )
            is LibraryAlbumEntry.Local -> LibraryRow(
                entry.id, entry.album.coverBytes, entry.title, "$album • $onDevice", false, Routes.LocalAlbum(entry.id),
            )
        }
    }
    Entries(
        rows, state is LibraryAlbumsState.Loading, (state as? LibraryAlbumsState.Error)?.message,
        viewModel::refresh, viewModel::onItemsVisible, navigation,
    )
}

@Composable
private fun Artists(navigation: NavigationCommands, viewModel: LibraryArtistsViewModel = koinViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val artist = stringResource(Res.string.spottyfly_type_artist)
    val rows = (state as? LibraryArtistsState.Data)?.items.orEmpty().map { entry ->
        when (entry) {
            is LibraryArtistEntry.Online -> LibraryRow(
                entry.id, entry.artist.thumbnails.firstOrNull()?.url, entry.title, artist, true, Routes.Artist(entry.id),
            )
            is LibraryArtistEntry.Local -> LibraryRow(
                entry.id, entry.artist.coverBytes, entry.title, artist, true, Routes.LocalArtist(entry.id),
            )
        }
    }
    Entries(
        rows, state is LibraryArtistsState.Loading, (state as? LibraryArtistsState.Error)?.message,
        viewModel::refresh, viewModel::onItemsVisible, navigation,
    )
}

@Composable
private fun Entries(
    rows: List<LibraryRow>,
    loading: Boolean,
    error: String?,
    onRetry: () -> Unit,
    onViewport: (Int?, Int) -> Unit,
    navigation: NavigationCommands,
    onAllSongs: () -> Unit = {},
    prefs: SpottyFlyPrefs = koinInject(),
) {
    val grid by prefs.libraryGrid.collectAsState()
    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    val last by remember {
        derivedStateOf {
            if (prefs.libraryGrid.value) gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index
            else listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index
        }
    }
    LaunchedEffect(last) {
        onViewport(last, if (grid) gridState.layoutInfo.totalItemsCount else listState.layoutInfo.totalItemsCount)
    }
    val bottom = LocalAppShellBottomInset.current + 16.dp
    fun open(row: LibraryRow) {
        val route = row.route
        if (route == null) onAllSongs() else navigation.navigateTo(route)
    }
    @Composable
    fun Art(row: LibraryRow, modifier: Modifier) {
        if (row.route == Routes.SavedTracks) LikedCover(modifier)
        else Cover(row.image, modifier, if (row.round) CircleShape else RoundedCornerShape(4.dp))
    }
    val footer: @Composable () -> Unit = {
        if (error != null) SpottyFlyError(error, onRetry)
        else if (!loading && rows.isEmpty()) Words(
            stringResource(Res.string.spottyfly_nothing_here), 14, Modifier.padding(16.dp), color = MillenniumTheme.colors.muted,
        )
    }
    if (grid) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            state = gridState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = bottom),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            gridItems(rows, key = { it.key }) { row ->
                Column(Modifier.clickable { open(row) }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Art(row, Modifier.fillMaxWidth().aspectRatio(1f))
                    Words(row.title, 13, weight = FontWeight.Medium, lines = 2)
                    if (row.subtitle.isNotBlank()) Words(row.subtitle, 11, color = MillenniumTheme.colors.muted)
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) { footer() }
        }
    } else {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 4.dp, bottom = bottom),
        ) {
            items(rows, key = { it.key }) { row ->
                Row(
                    Modifier.fillMaxWidth().clickable { open(row) }.padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Art(row, Modifier.size(64.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Words(row.title, 16, weight = FontWeight.Medium)
                        if (row.subtitle.isNotBlank()) Words(row.subtitle, 13, color = MillenniumTheme.colors.muted)
                    }
                }
            }
            item { footer() }
        }
    }
}

/** Every downloaded song, playable with no connection. */
@Composable
internal fun Downloaded(
    matching: ((MetadataTrack) -> Boolean)? = null,
    onBack: (() -> Unit)? = null,
    index: SpottyFlyDownloadIndex = koinInject(),
    files: DownloadedTracks = koinInject(),
    queue: AudioPlayerQueue = koinInject(),
) {
    val known by index.tracks.collectAsState()
    val ui = LocalSpottyFly.current
    val scope = rememberCoroutineScope()
    // Files deleted since they were downloaded drop out of the list.
    val present by produceState(emptyList<MetadataTrack>(), known) {
        value = known.filter { files.find(it.id, it) != null }.asReversed()
    }
    val tracks = if (matching == null) present else present.filter(matching)
    fun play(list: List<MetadataTrack>, from: Int) {
        scope.launch {
            queue.load(
                entries = list.map { QueueEntry.StreamingTrack(track = it, url = "") },
                autoPlay = true,
                startPosition = from,
                collectionEntry = null,
            )
        }
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 4.dp, bottom = LocalAppShellBottomInset.current + 16.dp),
    ) {
        item {
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (onBack != null) FilterChip(stringResource(Res.string.spottyfly_back), false, onBack)
                if (tracks.isNotEmpty()) {
                    FilterChip(stringResource(Res.string.spottyfly_play_all), false) { play(tracks, 0) }
                    FilterChip(stringResource(Res.string.spottyfly_shuffle), false) { play(tracks.shuffled(), 0) }
                }
                if (matching == null) {
                    FilterChip(stringResource(Res.string.spottyfly_download_progress), false) { ui?.standardLibrary = true }
                }
            }
        }
        itemsIndexed(tracks, key = { _, track -> track.id }) { position, track ->
            Row(
                Modifier.fillMaxWidth().clickable { play(tracks, position) }.padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Cover(track.album?.thumbnails?.firstOrNull()?.url, Modifier.size(48.dp))
                Column(Modifier.weight(1f)) {
                    Words(track.title, 16, weight = FontWeight.Medium)
                    Words(track.artists.joinToString { it.name }, 13, color = MillenniumTheme.colors.muted)
                }
            }
        }
        if (tracks.isEmpty()) item {
            Words(
                stringResource(if (matching == null) Res.string.spottyfly_no_downloads else Res.string.spottyfly_none_here), 14, Modifier.padding(16.dp),
                color = MillenniumTheme.colors.muted, lines = 3,
            )
        }
    }
}
