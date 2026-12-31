/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.spotube.core.ui.theming.AppIcon
import org.spotube.spotube.modules.home.HomeScreenRepository
import androidx.compose.foundation.combinedClickable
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
import org.spotube.spotube.modules.plugin.PluginAbility
import org.spotube.spotube.modules.plugin.PluginManager
import org.spotube.spotube.modules.plugin.PluginManagerStates
import spotube.composeapp.generated.resources.*

/** How many of a category's things its row on Home holds. */
private const val PINNED_ROW = 20

@Composable
internal fun SpottyFlyHome(viewModel: HomeScreenViewModel = koinViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val navigation: NavigationCommands = koinInject()
    val libraryState: LibraryState = koinInject()
    val library: LibraryRepository = koinInject()
    val network: NetworkMonitor = koinInject()
    val networkStatus by network.status.collectAsState()
    val data = state as? HomeScreenState.Data
    var pulls by remember { mutableStateOf(0) }
    val prefs: SpottyFlyPrefs = koinInject()
    val chosenOffline by prefs.offline.collectAsState()
    val listState = rememberLazyListState()

    // The playlists for the shortcut grid; kept by the repository for offline use.
    var playlists by remember { mutableStateOf<List<MetadataPlaylist>>(emptyList()) }
    val savedIds by library.savedPlaylistIdsFlow.collectAsState()
    LaunchedEffect(data != null, savedIds, pulls) {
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

    val shelves: SpottyFlyShelves = koinInject()
    val arrangement by shelves.state.collectAsState()
    val downloaded = spottyFlyDownloadedLists().map { it.item.key }.toSet()
    // With no connection, only what will play.
    val recents = arrangement.recents.filter { networkStatus == NetworkStatus.Online || it.key in downloaded }

    val forYou: SpottyFlyForYou = koinInject()
    val forYouState by forYou.state.collectAsState()
    LaunchedEffect(networkStatus, pulls) {
        if (networkStatus == NetworkStatus.Online) forYou.refresh(force = pulls > 0)
    }
    val sharedShown = !(forYouState.saved.hideShared && forYouState.saved.listener != null)

    // The categories chosen on Search, each as a row of its own.
    val pins by prefs.homeCategories.collectAsState()
    val repository: HomeScreenRepository = koinInject()
    var pinned by remember { mutableStateOf<Map<String, List<MetadataBrowseItem>>>(emptyMap()) }
    LaunchedEffect(pins, networkStatus, pulls) {
        if (networkStatus != NetworkStatus.Online) return@LaunchedEffect
        pins.forEach { (id, _) ->
            val items = try {
                repository.list(id)?.items.orEmpty().filter { spottyFlyPlayable(it.title) }
                    .flatMap { it.items }.distinct().take(PINNED_ROW)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.withTag("SpottyFly").d(e) { "Couldn't load a category for Home" }
                return@forEach
            }
            pinned = pinned + (id to items)
        }
    }

    val pluginState by koinInject<PluginManager>().state.collectAsState()
    val noService = (pluginState as? PluginManagerStates.Data)
        ?.let { it.selectedPlugins[PluginAbility.METADATA] == null } == true

    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val sections = data?.selectedGenreId?.let { data.browseSections[it] }.orEmpty()
        .filter { spottyFlyPlayable(it.title) && it.items.isNotEmpty() }

    Box(Modifier.fillMaxSize()) {
        SpottyFlyPullToRefresh(
            // The shortcuts come from the library kept on the phone, so the services are asked first.
            rememberSpottyFlyReread { pulls++; viewModel.refresh() },
            Modifier.fillMaxSize().background(MillenniumTheme.colors.background),
            top = top,
        ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = top + 4.dp, bottom = LocalAppShellBottomInset.current + 16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            item(key = "profile") {
                Box(Modifier.padding(start = 16.dp, top = 8.dp)) { SpottyFlyMenuAvatar() }
            }
            item(key = "connect") {
                ConnectStatusBanner(
                    onOpenRemote = { navigation.navigateTo(Routes.RemoteControl) },
                    onOpenJam = { navigation.navigateTo(Routes.Jam) },
                )
            }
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
            if (recents.isNotEmpty()) item(key = "recents") { Recents(recents, navigation) }
            if (networkStatus == NetworkStatus.Online) item(key = "for-you") { SpottyFlyForYouShelf(forYou) }
            if (networkStatus == NetworkStatus.Online) pins.forEach { (id, name) ->
                val items = pinned[id].orEmpty()
                if (items.isNotEmpty()) item(key = "pinned-$id") { Shelf(name, items) }
            }
            // Without a connection the shelves lead nowhere, so only what still works is shown.
            if (networkStatus == NetworkStatus.Online && sharedShown) when (val current = state) {
                // With no music service there is nothing on its way, so say that.
                is HomeScreenState.Loading -> item(key = "loading") {
                    if (noService) SpottyFlyError("", viewModel::refresh) else PlaceholderRow()
                }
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
        // Keeps the clock and icons readable over whatever is scrolling past.
        Box(
            Modifier.fillMaxWidth().height(WindowInsets.statusBars.asPaddingValues().calculateTopPadding())
                .background(MillenniumTheme.colors.background.copy(alpha = 0.85f))
        )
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
    val ui = LocalSpottyFly.current
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        tiles.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { (title, image, route) ->
                    Row(
                        Modifier.weight(1f).height(56.dp).clip(RoundedCornerShape(4.dp))
                            .background(MillenniumTheme.colors.raised).combinedClickable(
                                onClick = { navigation.navigateTo(route) },
                                onLongClick = { ui?.menuItem = spottyFlyItemFor(route, title, image) },
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (route == Routes.SavedTracks) LikedCover(Modifier.size(56.dp), 0)
                        else Cover(image, Modifier.size(56.dp), RoundedCornerShape(0.dp))
                        Words(title, 12, Modifier.weight(1f).padding(horizontal = 8.dp), FontWeight.Bold, lines = 2)
                        spottyFlyItemFor(route, title, image)?.let { SpottyFlyItemBadge(it, Modifier.padding(end = 6.dp)) }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Recents(items: List<SpottyFlyItem>, navigation: NavigationCommands) {
    val ui = LocalSpottyFly.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val request: SpottyFlyHistoryRequest = koinInject()
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Words(stringResource(Res.string.spottyfly_recently_played), 18, Modifier.weight(1f), FontWeight.ExtraBold)
            Words(
                stringResource(Res.string.spottyfly_see_all), 13,
                Modifier.clickable {
                    request.station.value = null
                    request.open.value = true
                    navigation.navigateTo(Routes.Library)
                }.padding(vertical = 8.dp),
                color = MillenniumTheme.colors.accent, weight = FontWeight.Bold,
            )
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(items, key = { it.key }) { item ->
                Column(
                    Modifier.width(112.dp).combinedClickable(
                        onClick = { navigation.navigateTo(item.route) },
                        onLongClick = { ui?.menuItem = item },
                    ),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (item.kind == SpottyFlyItemKind.Liked) LikedCover(Modifier.size(112.dp))
                    else Cover(item.image, Modifier.size(112.dp))
                    // Older history may still carry the standard app's name for it.
                    Row {
                        SpottyFlyItemBadge(item, Modifier.padding(top = 2.dp, end = 4.dp))
                        Words(
                            if (item.kind == SpottyFlyItemKind.Liked) stringResource(Res.string.spottyfly_liked_songs) else item.title,
                            12, weight = FontWeight.Bold, lines = 2,
                        )
                    }
                }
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
        AppIcon(SpottyFlyIcons.Liked, null, Modifier.fillMaxSize(0.4f), tint = Color.White)
    }
}

/** A titled row of square covers. */
@Composable
internal fun Shelf(title: String, items: List<MetadataBrowseItem>) {
    val navigation: NavigationCommands = koinInject()
    val queue: AudioPlayerQueue = koinInject()
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Words(title, 18, Modifier.padding(horizontal = 16.dp), FontWeight.ExtraBold)
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(items) { item ->
                when (item) {
                    is MetadataBrowseItem.Album -> Tile(
                        item.data.thumbnails.firstOrNull()?.url, item.data.title,
                        item.data.artists.joinToString { it.name },
                    onHold = SpottyFlyItem(SpottyFlyItemKind.Album, item.data.id, item.data.title, item.data.thumbnails.firstOrNull()?.url.orEmpty()),
                    ) { navigation.navigateTo(Routes.Album(item.data.id)) }
                    is MetadataBrowseItem.Playlist -> Tile(
                        item.data.thumbnails.firstOrNull()?.url, item.data.title,
                        item.data.description.orEmpty().ifBlank { item.data.owner?.displayName.orEmpty() },
                    onHold = SpottyFlyItem(SpottyFlyItemKind.Playlist, item.data.id, item.data.title, item.data.thumbnails.firstOrNull()?.url.orEmpty()),
                    ) { navigation.navigateTo(Routes.Playlist(item.data.id)) }
                    is MetadataBrowseItem.Artist -> Tile(
                        item.data.thumbnails.firstOrNull()?.url, item.data.name,
                        stringResource(Res.string.spottyfly_type_artist), round = true,
                        source = spottyFlyListSource(item.data.id),
                    ) { navigation.navigateTo(Routes.Artist(item.data.id)) }
                    is MetadataBrowseItem.Track -> Tile(
                        item.data.album?.thumbnails?.firstOrNull()?.url, item.data.title,
                        item.data.artists.joinToString { it.name },
                        source = songSource(item.data),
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
internal fun Tile(
    image: String?, title: String, subtitle: String, round: Boolean = false, onHold: SpottyFlyItem? = null,
    /** Whose mark a tile with no menu of its own carries. */
    source: String = "",
    onClick: () -> Unit,
) {
    val ui = LocalSpottyFly.current
    Column(
        Modifier.width(148.dp).combinedClickable(onClick = onClick, onLongClick = { if (onHold != null) ui?.menuItem = onHold }), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Cover(image, Modifier.size(148.dp), if (round) CircleShape else RoundedCornerShape(4.dp))
        Words(title, 13, weight = FontWeight.Bold)
        if (subtitle.isNotBlank() || onHold != null || source.isNotBlank()) Row {
            if (onHold != null) SpottyFlyItemBadge(onHold, Modifier.padding(top = 2.dp, end = 4.dp))
            else SpottyFlySourceBadge(source, Modifier.padding(top = 2.dp, end = 4.dp), 12.dp)
            Words(subtitle, 12, color = MillenniumTheme.colors.muted, lines = 2)
        }
    }
}

@Composable
private fun PlaceholderRow() {
    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        repeat(2) { Box(Modifier.size(148.dp).clip(RoundedCornerShape(4.dp)).background(MillenniumTheme.colors.raised)) }
    }
}

private fun spottyFlyItemFor(route: Routes, title: String, image: String?): SpottyFlyItem? = when (route) {
    Routes.SavedTracks -> SpottyFlyItem(SpottyFlyItemKind.Liked, "saved_tracks", title)
    is Routes.Playlist -> SpottyFlyItem(SpottyFlyItemKind.Playlist, route.playlistId, title, image.orEmpty())
    is Routes.Album -> SpottyFlyItem(SpottyFlyItemKind.Album, route.albumId, title, image.orEmpty())
    else -> null
}
