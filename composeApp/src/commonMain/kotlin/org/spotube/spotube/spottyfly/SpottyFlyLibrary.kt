/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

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

private class LibraryRow(val key: String, val image: Any?, val title: String, val subtitle: String, val round: Boolean, val route: Routes)

/** Your Library: one list, filtered by chips, over the same data as Spotube's library tabs. */
@Composable
internal fun SpottyFlyLibrary(libraryState: LibraryState = koinInject()) {
    val toolbar by libraryState.uiState.collectAsStateWithLifecycle()
    val navigation: NavigationCommands = koinInject()
    val tab = toolbar.currentTab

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
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(
                listOf(
                    LibraryTab.Playlists to Res.string.spottyfly_filter_playlists,
                    LibraryTab.Albums to Res.string.spottyfly_filter_albums,
                    LibraryTab.Artists to Res.string.spottyfly_filter_artists,
                    LibraryTab.Downloads to Res.string.spottyfly_filter_downloaded,
                )
            ) { (target, label) ->
                FilterChip(stringResource(label), tab == target) { libraryState.onTabSelected(target) }
            }
        }
        when (tab) {
            LibraryTab.Albums -> Albums(navigation)
            LibraryTab.Artists -> Artists(navigation)
            LibraryTab.Downloads -> Downloaded()
            else -> Playlists(navigation, toolbar.showCreatePlaylist)
        }
    }
}

@Composable
private fun Playlists(
    navigation: NavigationCommands,
    creating: Boolean,
    viewModel: LibraryPlaylistsViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val form by viewModel.playlistFormState.collectAsStateWithLifecycle()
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
    PlaylistFormSheet(
        visible = creating,
        formState = form,
        onDismiss = viewModel::dismissCreatePlaylist,
        onSubmit = viewModel::createPlaylist,
        onImagePicked = viewModel::onPlaylistFormImagePicked,
        showSourceChoice = true,
        defaultSource = if (data?.onlineAvailable == false) PlaylistFormSource.Local else PlaylistFormSource.Online,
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
) {
    val listState = rememberLazyListState()
    val last by remember { derivedStateOf { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index } }
    LaunchedEffect(last) { onViewport(last, listState.layoutInfo.totalItemsCount) }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 4.dp, bottom = LocalAppShellBottomInset.current + 16.dp),
    ) {
        items(rows, key = { it.key }) { row ->
            Row(
                Modifier.fillMaxWidth().clickable { navigation.navigateTo(row.route) }
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (row.route == Routes.SavedTracks) LikedCover(Modifier.size(64.dp))
                else Cover(row.image, Modifier.size(64.dp), if (row.round) CircleShape else RoundedCornerShape(4.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Words(row.title, 16, weight = FontWeight.Medium)
                    Words(row.subtitle, 13, color = MillenniumTheme.colors.muted)
                }
            }
        }
        if (error != null) item {
            SpottyFlyError(error, onRetry)
        } else if (!loading && rows.isEmpty()) item {
            Words(stringResource(Res.string.spottyfly_nothing_here), 14, Modifier.padding(16.dp), color = MillenniumTheme.colors.muted)
        }
    }
}

/** Every downloaded song, playable with no connection. */
@Composable
internal fun Downloaded(
    matching: ((MetadataTrack) -> Boolean)? = null,
    index: SpottyFlyDownloadIndex = koinInject(),
    files: DownloadedTracks = koinInject(),
    queue: AudioPlayerQueue = koinInject(),
) {
    val known by index.tracks.collectAsState()
    val ui = LocalSpottyFly.current
    val scope = rememberCoroutineScope()
    // Files deleted since they were downloaded drop out of the list.
    val tracks by produceState(emptyList<MetadataTrack>(), known) {
        value = known.filter { (matching == null || matching(it)) && files.find(it.id, it) != null }.asReversed()
    }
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
