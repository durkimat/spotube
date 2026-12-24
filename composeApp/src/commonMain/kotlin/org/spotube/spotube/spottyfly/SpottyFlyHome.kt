/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.plugin_interfaces.plugin_apis.metadata.browse.MetadataBrowseItem
import org.spotube.plugin_interfaces.plugin_apis.metadata.browse.MetadataBrowseSection
import org.spotube.plugin_interfaces.plugin_apis.metadata.playlist.MetadataPlaylist
import org.spotube.spotube.core.audioplayer.AudioPlayerQueue
import org.spotube.spotube.core.audioplayer.QueueEntry
import org.spotube.spotube.core.navigation.NavigationCommands
import org.spotube.spotube.core.navigation.Routes
import org.spotube.spotube.core.network.connectivity.NetworkMonitor
import org.spotube.spotube.core.network.connectivity.NetworkStatus
import org.spotube.spotube.modules.home.HomeScreenState
import org.spotube.spotube.modules.home.HomeScreenViewModel
import org.spotube.spotube.modules.library.LibraryRepository
import org.spotube.spotube.modules.library.LibraryState
import org.spotube.spotube.modules.library.LibraryTab
import org.spotube.spotube.modules.shell.ConnectStatusBanner
import org.spotube.spotube.modules.shell.LocalAppShellBottomInset
import spotube.composeapp.generated.resources.*

@Composable
internal fun SpottyFlyHome(viewModel: HomeScreenViewModel = koinViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val navigation: NavigationCommands = koinInject()
    val libraryState: LibraryState = koinInject()
    val library: LibraryRepository = koinInject()
    val network: NetworkMonitor = koinInject()
    val networkStatus by network.status.collectAsState()
    val data = state as? HomeScreenState.Data
    val prefs: SpottyFlyPrefs = koinInject()
    val chosenOffline by prefs.offline.collectAsState()
    val listState = rememberLazyListState()

    // The playlists for the shortcut grid; kept by the repository for offline use.
    var playlists by remember { mutableStateOf<List<MetadataPlaylist>>(emptyList()) }
    val savedIds by library.savedPlaylistIdsFlow.collectAsState()
    LaunchedEffect(data != null, savedIds) {
        try {
            playlists = library.savedPlaylists()?.items ?: emptyList()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.withTag("SpottyFly").d(e) { "No playlists for the shortcuts" }
        }
    }

    val lastVisible by remember {
        derivedStateOf { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
    }
    LaunchedEffect(lastVisible) {
        if (lastVisible > 0 && lastVisible >= listState.layoutInfo.totalItemsCount - 2) viewModel.loadMoreData()
    }

    Column(Modifier.fillMaxSize().background(MillenniumTheme.colors.background).statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SpottyFlyMenuAvatar()
            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(data?.genres.orEmpty().takeIf { networkStatus == NetworkStatus.Online }.orEmpty().filter { spottyFlyPlayable(it.name) }) { genre ->
                    FilterChip(genre.name, genre.id == data?.selectedGenreId) { viewModel.selectGenre(genre.id) }
                }
            }
        }
        ConnectStatusBanner(
            onOpenRemote = { navigation.navigateTo(Routes.RemoteControl) },
            onOpenJam = { navigation.navigateTo(Routes.Jam) },
        )
        val sections = data?.selectedGenreId?.let { data.browseSections[it] }.orEmpty()
            .filter { spottyFlyPlayable(it.title) && it.items.isNotEmpty() }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(top = 4.dp, bottom = LocalAppShellBottomInset.current + 16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            if (networkStatus != NetworkStatus.Online) item(key = "offline") {
                if (chosenOffline) SpottyFlyOfflineNotice() else Notice(stringResource(Res.string.spottyfly_offline), stringResource(Res.string.spottyfly_go_to_downloads)) {
                    libraryState.onTabSelected(LibraryTab.Downloads)
                    navigation.navigateTo(Routes.Library)
                }
            }
            item(key = "shortcuts") {
                if (networkStatus == NetworkStatus.Online) Shortcuts(playlists, navigation)
                else DownloadedShortcuts(navigation)
            }
            // Without a connection the shelves lead nowhere, so only what still works is shown.
            if (networkStatus == NetworkStatus.Online) when (val current = state) {
                is HomeScreenState.Loading -> item(key = "loading") { PlaceholderRow() }
                is HomeScreenState.Error -> item(key = "error") {
                    SpottyFlyError(current.message, viewModel::refresh)
                }
                is HomeScreenState.Data -> {
                    if (current.genres.isEmpty() && current.featuredItems.isEmpty()) item(key = "empty") {
                        Notice(stringResource(Res.string.spottyfly_no_plugin), stringResource(Res.string.spottyfly_add_plugins)) {
                            navigation.navigateTo(Routes.Plugins)
                        }
                    }
                    if (current.featuredItems.isNotEmpty()) item(key = "featured") {
                        Shelf(stringResource(Res.string.spottyfly_featured), current.featuredItems)
                    }
                    items(sections) { section -> Shelf(section.title, section.items) }
                    if (current.selectedGenreId != null && current.browseSections[current.selectedGenreId] == null) {
                        item(key = "genre-loading") { PlaceholderRow() }
                    }
                }
            }
        }
    }
}

@Composable
private fun Notice(message: String, action: String, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(8.dp))
            .background(MillenniumTheme.colors.raised).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Words(message, 14, lines = 4)
        Box(Modifier.clip(CircleShape).background(MillenniumTheme.colors.text).clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 9.dp)) {
            Words(action, 13, weight = FontWeight.Bold, color = MillenniumTheme.colors.background)
        }
    }
}

/** The two-column grid at the top: Liked Songs and the first few playlists. */
@Composable
private fun Shortcuts(playlists: List<MetadataPlaylist>, navigation: NavigationCommands) {
    val liked = stringResource(Res.string.spottyfly_liked_songs)
    val tiles: List<Triple<String, String?, Routes>> =
        listOf(Triple(liked, null, Routes.SavedTracks as Routes)) +
            playlists.take(7).map { Triple(it.title, it.thumbnails.firstOrNull()?.url, Routes.Playlist(it.id) as Routes) }
    Tiles(tiles, navigation)
}

@Composable
private fun Tiles(tiles: List<Triple<String, String?, Routes>>, navigation: NavigationCommands) {
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        tiles.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { (title, image, route) ->
                    Row(
                        Modifier.weight(1f).height(56.dp).clip(RoundedCornerShape(4.dp))
                            .background(MillenniumTheme.colors.raised).clickable { navigation.navigateTo(route) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (route == Routes.SavedTracks) LikedCover(Modifier.size(56.dp), 0)
                        else Cover(image, Modifier.size(56.dp), RoundedCornerShape(0.dp))
                        Words(title, 12, Modifier.padding(horizontal = 8.dp), FontWeight.Bold, lines = 2)
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** The same grid with no connection: only what will play. */
@Composable
private fun DownloadedShortcuts(navigation: NavigationCommands) {
    Tiles(spottyFlyDownloadedLists().take(8).map { Triple(it.title, it.image, it.route) }, navigation)
}

@Composable
internal fun LikedCover(modifier: Modifier = Modifier, corner: Int = 4) {
    Box(
        modifier.clip(RoundedCornerShape(corner.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF4B1FD1), Color(0xFF8E9BE8), Color(0xFFBFE8D9)))),
        contentAlignment = Alignment.Center,
    ) {
        Words("\u2665\uFE0E", 20, color = Color.White)
    }
}

/** A titled row of square covers. */
@Composable
internal fun Shelf(title: String, items: List<MetadataBrowseItem>) {
    val navigation: NavigationCommands = koinInject()
    val queue: AudioPlayerQueue = koinInject()
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Words(title, 22, Modifier.padding(horizontal = 16.dp), FontWeight.ExtraBold)
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(items) { item ->
                when (item) {
                    is MetadataBrowseItem.Album -> Tile(
                        item.data.thumbnails.firstOrNull()?.url, item.data.title,
                        item.data.artists.joinToString { it.name },
                    ) { navigation.navigateTo(Routes.Album(item.data.id)) }
                    is MetadataBrowseItem.Playlist -> Tile(
                        item.data.thumbnails.firstOrNull()?.url, item.data.title,
                        item.data.description.orEmpty().ifBlank { item.data.owner?.displayName.orEmpty() },
                    ) { navigation.navigateTo(Routes.Playlist(item.data.id)) }
                    is MetadataBrowseItem.Artist -> Tile(
                        item.data.thumbnails.firstOrNull()?.url, item.data.name,
                        stringResource(Res.string.spottyfly_type_artist), round = true,
                    ) { navigation.navigateTo(Routes.Artist(item.data.id)) }
                    is MetadataBrowseItem.Track -> Tile(
                        item.data.album?.thumbnails?.firstOrNull()?.url, item.data.title,
                        item.data.artists.joinToString { it.name },
                    ) {
                        scope.launch {
                            queue.load(
                                entries = listOf(QueueEntry.StreamingTrack(track = item.data, url = "")),
                                autoPlay = true,
                                startPosition = 0,
                                collectionEntry = null,
                            )
                        }
                    }
                    is MetadataBrowseItem.User -> Tile(
                        item.data.thumbnails.firstOrNull()?.url,
                        item.data.displayName ?: item.data.username, "", round = true,
                    ) {}
                }
            }
        }
    }
}

@Composable
private fun Tile(image: String?, title: String, subtitle: String, round: Boolean = false, onClick: () -> Unit) {
    Column(Modifier.width(148.dp).clickable(onClick = onClick), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Cover(image, Modifier.size(148.dp), if (round) CircleShape else RoundedCornerShape(4.dp))
        Words(title, 13, weight = FontWeight.Bold)
        if (subtitle.isNotBlank()) Words(subtitle, 12, color = MillenniumTheme.colors.muted, lines = 2)
    }
}

@Composable
private fun PlaceholderRow() {
    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        repeat(2) { Box(Modifier.size(148.dp).clip(RoundedCornerShape(4.dp)).background(MillenniumTheme.colors.raised)) }
    }
}
