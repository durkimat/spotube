/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.spotube.spottyfly.library.SpottyFlyCollection
import org.spotube.spotube.resources.iconsax.ArrowLeft3
import androidx.compose.foundation.combinedClickable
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
import org.spotube.spotube.modules.shell.LocalAppShellBottomInset
import org.spotube.spotube.resources.iconsax.Iconsax
import org.spotube.spotube.resources.iconsax.IconsaxAddSquare
import org.spotube.spotube.resources.iconsax.IconsaxCloseSquare
import org.spotube.spotube.resources.iconsax.IconsaxSearchBroken
import spotube.composeapp.generated.resources.*

private class LibraryRow(
    val key: String, val image: Any?, val title: String, val subtitle: String, val round: Boolean, val route: Routes?,
    /** What a long press is about; null for rows with no menu. */
    val item: SpottyFlyItem? = null,
    val folder: String? = null,
    /** Which source's mark to show; blank for none. */
    val source: String = "",
)

private fun item(kind: SpottyFlyItemKind, id: String, title: String, image: Any?) =
    SpottyFlyItem(kind, id, title, image as? String ?: "")

/** Your Library: one list, filtered by chips, over the same data as Spotube's library tabs. */
@Composable
internal fun SpottyFlyLibrary(libraryState: LibraryState = koinInject()) {
    val toolbar by libraryState.uiState.collectAsStateWithLifecycle()
    val navigation: NavigationCommands = koinInject()
    val offline = spottyFlyOffline()
    val prefs: SpottyFlyPrefs = koinInject()
    val grid by prefs.libraryGrid.collectAsState()
    // The library held on the phone can be browsed with no connection. Without one, only
    // downloads are worth showing.
    val collection: SpottyFlyCollection = koinInject()
    val held by collection.library.collectAsState()
    val bare = offline && held == null
    val downloadedOnly = bare || toolbar.currentTab == LibraryTab.Downloads
    var kind by rememberSaveable { mutableStateOf<SpottyFlyListKind?>(null) }
    var allSongs by rememberSaveable { mutableStateOf(false) }
    val tab = if (downloadedOnly) LibraryTab.Downloads else toolbar.currentTab
    // Playlists can be narrowed to the listener's own, or to the accounts'.
    var mine by rememberSaveable { mutableStateOf<Boolean?>(null) }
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
                RoundButton(SpottyFlyIcons.Close, stringResource(Res.string.spottyfly_close), onClick = libraryState::closeSearch)
            } else {
                RoundButton(SpottyFlyIcons.Find, stringResource(Res.string.spottyfly_find), onClick = libraryState::openSearch)
            }
            if (toolbar.canCreatePlaylist) {
                RoundButton(SpottyFlyIcons.Create, stringResource(Res.string.spottyfly_tab_create), onClick = libraryState::showCreatePlaylist)
            }
        }
        if (toolbar.searchMode) {
            ClearableField(toolbar.searchState, Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { fieldModifier ->
                MillenniumTextField(
                    state = toolbar.searchState,
                    placeholder = stringResource(Res.string.spottyfly_find),
                    modifier = fieldModifier,
                    contentPadding = ClearableFieldPadding,
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            LazyRow(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!bare) listOf(
                    LibraryTab.Playlists to Res.string.spottyfly_filter_playlists,
                    LibraryTab.Albums to Res.string.spottyfly_filter_albums,
                    LibraryTab.Artists to Res.string.spottyfly_filter_artists,
                    LibraryTab.Downloads to Res.string.spottyfly_filter_downloaded,
                ).forEach { (target, label) ->
                    item(key = target.name) {
                        FilterChip(stringResource(label), tab == target) {
                            allSongs = false
                            kind = null
                            libraryState.onTabSelected(target)
                        }
                    }
                    // Straight after their own chip, so they are seen without scrolling.
                    if (target == LibraryTab.Playlists && tab == target) items(
                        listOf(true to Res.string.spottyfly_yours, false to Res.string.spottyfly_accounts)
                    ) { (owner, name) ->
                        FilterChip(stringResource(name), mine == owner) { mine = if (mine == owner) null else owner }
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
            else -> Playlists(navigation, mine)
        }
    }
    if (toolbar.showCreatePlaylist) SpottyFlyNewPlaylist(onDismiss = libraryState::dismissCreatePlaylist) { made ->
        libraryState.dismissCreatePlaylist()
        navigation.navigateTo(Routes.Playlist(made.id))
    }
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
    var managing by remember { mutableStateOf(false) }
    val downloader: SpottyFlyDownloader = koinInject()
    val failed by downloader.failed.collectAsState()
    val all = stringResource(Res.string.spottyfly_all_downloads)
    val rows = lists.filter { kind == null || it.kind == kind || (kind == SpottyFlyListKind.Playlist && it.kind == SpottyFlyListKind.LikedSongs) }
        .filter { it.title.contains(query, ignoreCase = true) }
        .map { LibraryRow(it.key, it.image, it.title, it.subtitle, false, it.route, it.item) }
    val songs = if (kind == null && query.isBlank()) {
        listOf(LibraryRow("all-songs", null, all, "", false, null))
    } else emptyList()
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(start = 16.dp, bottom = 4.dp)) {
            val name = stringResource(Res.string.spottyfly_manage_downloads)
            FilterChip(if (failed.isEmpty()) name else "$name  •  ${failed.size}", false) { managing = true }
        }
        Column(Modifier.weight(1f)) {
            Entries(rows, false, null, {}, { _, _ -> }, navigation, bottom = songs, onSpecial = { onAllSongs() })
        }
    }
    if (managing) SpottyFlyDownloadManager { managing = false }
}

/** One downloaded list, ready to show. */
internal class SpottyFlyShelfList(
    val key: String,
    val kind: SpottyFlyListKind,
    val title: String,
    val subtitle: String,
    val image: String?,
    val route: Routes,
    val item: SpottyFlyItem,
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
            SpottyFlyListKind.LikedSongs -> {
                // The accounts' likes have their own page, which holds their download switch.
                val account = id == ACCOUNT_LIKES_ID
                val name = if (account) accountName("") else liked
                SpottyFlyShelfList(
                    key, list.list.kind, name, "$playlist • $count", null,
                    if (account) Routes.AccountLikes("") else Routes.SavedTracks,
                    SpottyFlyItem(SpottyFlyItemKind.Liked, id, name),
                )
            }
            SpottyFlyListKind.Album -> SpottyFlyShelfList(
                key, list.list.kind, list.title.ifBlank { first?.title ?: album }, "$album • $count",
                list.image.ifBlank { first?.thumbnails?.firstOrNull()?.url }, Routes.Album(id),
                item(SpottyFlyItemKind.Album, id, list.title.ifBlank { first?.title ?: album }, list.image),
            )
            SpottyFlyListKind.Playlist -> SpottyFlyShelfList(
                key, list.list.kind, list.title.ifBlank { online?.title ?: playlist }, "$playlist • $count",
                list.image.ifBlank { online?.thumbnails?.firstOrNull()?.url ?: first?.thumbnails?.firstOrNull()?.url },
                Routes.Playlist(id),
                item(SpottyFlyItemKind.Playlist, id, list.title.ifBlank { online?.title ?: playlist }, list.image),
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
private fun Playlists(
    navigation: NavigationCommands,
    mine: Boolean?,
    viewModel: LibraryPlaylistsViewModel = koinViewModel(),
    own: SpottyFlyPlaylists = koinInject(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val data = state as? LibraryPlaylistsState.Data
    val playlist = stringResource(Res.string.spottyfly_type_playlist)
    val onDevice = stringResource(Res.string.spottyfly_on_device)
    val likedName = stringResource(Res.string.spottyfly_liked_songs)
    val liked = LibraryRow(
        "liked", null, likedName, playlist, false, Routes.SavedTracks,
        item(SpottyFlyItemKind.Liked, "saved_tracks", likedName, null), source = OWN_SOURCE_ID,
    )
    val collection: org.spotube.spotube.spottyfly.library.SpottyFlyCollection = koinInject()
    val library by collection.library.collectAsState()
    val plugins: org.spotube.spotube.modules.plugin.PluginManager = koinInject()
    val catalogue by plugins.selectedMetadataPlugin.collectAsState()
    val yours = stringResource(Res.string.spottyfly_yours)
    val made by own.playlists.collectAsState()
    val query = data?.query.orEmpty()
    val ownRows = made.filter { it.name.contains(query, ignoreCase = true) }.map { list ->
        LibraryRow(
            list.id, ownCover(own, list), list.name, "$playlist • $yours", false, Routes.Playlist(list.id),
            item(SpottyFlyItemKind.Playlist, list.id, list.name, ownCover(own, list)), source = OWN_SOURCE_ID,
        )
    }
    /** The source that holds an account's playlist, and its name. */
    @Composable
    fun holder(id: String): Pair<String, String?> {
        val source = library?.sources?.firstOrNull { source -> source.playlists.any { it.playlist.id == id } }?.sourceId
            ?: catalogue?.pluginId.orEmpty()
        return source to pluginName(source)
    }
    val rows = data?.items.orEmpty().map { entry ->
        when (entry) {
            is LibraryPlaylistEntry.Online -> holder(entry.id).let { (source, name) ->
                LibraryRow(
                    entry.id, entry.playlist.thumbnails.firstOrNull()?.url, entry.title,
                    listOfNotNull(playlist, name, entry.playlist.owner?.displayName ?: entry.playlist.owner?.username)
                        .joinToString(" • "),
                    false, Routes.Playlist(entry.id),
                    item(SpottyFlyItemKind.Playlist, entry.id, entry.title, entry.playlist.thumbnails.firstOrNull()?.url),
                    source = source,
                )
            }
            is LibraryPlaylistEntry.Local -> LibraryRow(
                entry.id, null, entry.title, "$playlist • $onDevice", false, Routes.LocalPlaylist(entry.id),
                item(SpottyFlyItemKind.LocalPlaylist, entry.id, entry.title, null), source = OWN_SOURCE_ID,
            )
        }
    }
    val shelves: SpottyFlyShelves = koinInject()
    val arrangement by shelves.state.collectAsState()
    var openFolder by rememberSaveable { mutableStateOf<String?>(null) }
    val searching = data != null && data.query.isNotBlank()
    val accounts = library?.sources.orEmpty().filter { it.liked.isNotEmpty() }.map { source ->
        LibraryRow(
            "likes-${source.sourceId}", null, accountName(source.sourceId),
            stringResource(Res.string.spottyfly_song_count, source.liked.size), false,
            Routes.AccountLikes(source.sourceId), null, source = source.sourceId,
        )
    }
    val everything = if (data != null && !searching) listOf(liked) + ownRows + accounts + rows else ownRows + rows
    val all = everything.filter { mine == null || (it.source == OWN_SOURCE_ID) == mine }
    val inside = arrangement.folders.firstOrNull { it.name == openFolder }
    SpottyFlyBack(inside != null) { openFolder = null }
    val folderType = stringResource(Res.string.spottyfly_folder)
    val shown = when {
        // Search looks everywhere, folders or not.
        searching -> all
        inside != null -> all.filter { it.item?.key in inside.keys }
        else -> {
            val filed = arrangement.folders.flatMapTo(HashSet()) { it.keys }
            all.filter { it.item?.key !in filed }
        }
    }
    val folders = if (searching || inside != null) emptyList() else arrangement.folders.map {
        LibraryRow("folder-${it.name}", null, it.name, "$folderType • ${it.keys.size}", false, null, folder = it.name)
    }
    Column {
        if (inside != null) Row(
            Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            RoundButton(Iconsax.ArrowLeft3, stringResource(Res.string.spottyfly_back)) { openFolder = null }
            Words(inside.name, 18, weight = FontWeight.ExtraBold)
        }
        Entries(
            rows = shown,
            top = folders,
            loading = state is LibraryPlaylistsState.Loading,
            error = (state as? LibraryPlaylistsState.Error)?.message,
            onRetry = viewModel::refresh,
            onViewport = viewModel::onItemsVisible,
            navigation = navigation,
            onSpecial = { openFolder = it.folder },
        )
    }
}

@Composable
private fun Albums(navigation: NavigationCommands, viewModel: LibraryAlbumsViewModel = koinViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val album = stringResource(Res.string.spottyfly_type_album)
    val onDevice = stringResource(Res.string.spottyfly_on_device)
    val downloader: SpottyFlyDownloader = koinInject()
    val index: SpottyFlyDownloadIndex = koinInject()
    val marked by downloader.lists.collectAsState()
    val downloaded by index.tracks.collectAsState()
    val data = state as? LibraryAlbumsState.Data
    val entries = data?.items.orEmpty()
    val saved = entries.filterIsInstance<LibraryAlbumEntry.Online>()
    val query = data?.query.orEmpty()
    // Downloaded albums that aren't saved as well, so each is shown once.
    val kept = spottyFlyDownloadedAlbums(marked).filter { mine ->
        saved.none { it.id == mine.id } && (query.isBlank() || mine.title.contains(query, true) ||
            mine.artists.any { it.contains(query, true) })
    }
    val phone = remember(entries, downloaded) {
        spottyFlyPhoneAlbums(entries.filterIsInstance<LibraryAlbumEntry.Local>().map { it.album }, downloaded)
    }
    val rows = saved.map { entry ->
        LibraryRow(
            entry.id, entry.album.thumbnails.firstOrNull()?.url, entry.title,
            "$album • " + entry.album.artists.joinToString { it.name }, false, Routes.Album(entry.id),
            item(SpottyFlyItemKind.Album, entry.id, entry.title, entry.album.thumbnails.firstOrNull()?.url),
        )
    } + kept.map { mine ->
        val image = mine.image.ifBlank { null }
        LibraryRow(
            mine.id, image, mine.title, "$album • " + mine.artists.joinToString(), false, Routes.Album(mine.id),
            item(SpottyFlyItemKind.Album, mine.id, mine.title, image),
        )
    } + entries.filterIsInstance<LibraryAlbumEntry.Local>()
        // A whole album kept on the phone is also a set of files; show it once, as the library's.
        .filter { local -> local.album in phone && kept.none { it.title.equals(local.title, true) } &&
            saved.none { it.title.equals(local.title, true) } }
        .map { entry ->
            LibraryRow(
                entry.id, entry.album.coverBytes, entry.title, "$album • $onDevice", false, Routes.LocalAlbum(entry.id),
                item(SpottyFlyItemKind.LocalAlbum, entry.id, entry.title, null),
            )
        }
    Entries(
        rows, state is LibraryAlbumsState.Loading && rows.isEmpty(),
        (state as? LibraryAlbumsState.Error)?.message?.takeIf { rows.isEmpty() },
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
                item(SpottyFlyItemKind.Artist, entry.id, entry.title, entry.artist.thumbnails.firstOrNull()?.url),
            )
            is LibraryArtistEntry.Local -> LibraryRow(
                entry.id, entry.artist.coverBytes, entry.title, artist, true, Routes.LocalArtist(entry.id),
                item(SpottyFlyItemKind.LocalArtist, entry.id, entry.title, null),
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
    /** Rows that stay above and below whatever the order. */
    top: List<LibraryRow> = emptyList(),
    bottom: List<LibraryRow> = emptyList(),
    onSpecial: (LibraryRow) -> Unit = {},
    prefs: SpottyFlyPrefs = koinInject(),
    shelves: SpottyFlyShelves = koinInject(),
) {
    val arrangement by shelves.state.collectAsState()
    val ui = LocalSpottyFly.current
    val listed = top + spottyFlyArrange(rows, arrangement, { it.item?.key ?: it.key }, { it.title }) + bottom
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
    val inset = LocalAppShellBottomInset.current + 16.dp
    fun open(row: LibraryRow) {
        val route = row.route
        if (route == null) onSpecial(row) else navigation.navigateTo(route)
    }
    fun hold(row: LibraryRow) {
        if (row.folder != null) ui?.menuFolder = row.folder else ui?.menuItem = row.item
    }
    fun subtitle(row: LibraryRow) =
        if (row.item?.key in arrangement.pins) "\uD83D\uDCCC ${row.subtitle}" else row.subtitle
    @Composable
    fun Art(row: LibraryRow, modifier: Modifier) {
        if (row.folder != null) Cover(null, modifier)
        else if (row.route == Routes.SavedTracks) LikedCover(modifier)
        else Cover(row.image, modifier, if (row.round) CircleShape else RoundedCornerShape(4.dp))
    }
    val footer: @Composable () -> Unit = {
        if (error != null) SpottyFlyError(error, onRetry)
        else if (!loading && listed.isEmpty()) Words(
            stringResource(Res.string.spottyfly_nothing_here), 14, Modifier.padding(16.dp), color = MillenniumTheme.colors.muted,
        )
    }
    SpottyFlySortChip(arrangement.sort, shelves::setSort)
    SpottyFlyPullToRefresh(onRetry, Modifier.fillMaxSize()) {
    if (grid) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            state = gridState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = inset),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            gridItems(listed, key = { it.key }) { row ->
                Column(
                    Modifier.combinedClickable(onClick = { open(row) }, onLongClick = { hold(row) }),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Art(row, Modifier.fillMaxWidth().aspectRatio(1f))
                    Words(row.title, 13, weight = FontWeight.Medium, lines = 2)
                    if (subtitle(row).isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                        SpottyFlySourceBadge(row.source, Modifier.padding(end = 4.dp), 12.dp)
                        Words(subtitle(row), 11, color = MillenniumTheme.colors.muted)
                    }
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) { footer() }
        }
    } else {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 4.dp, bottom = inset),
        ) {
            items(listed, key = { it.key }) { row ->
                Row(
                    Modifier.fillMaxWidth().combinedClickable(onClick = { open(row) }, onLongClick = { hold(row) }).padding(horizontal = 16.dp, vertical = rowSpace(6.dp)),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Art(row, Modifier.size(64.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Words(row.title, 16, weight = FontWeight.Medium)
                        if (subtitle(row).isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                            SpottyFlySourceBadge(row.source, Modifier.padding(end = 4.dp))
                            Words(subtitle(row), 13, color = MillenniumTheme.colors.muted)
                        }
                    }
                }
            }
            item { footer() }
        }
    }
    }
}

/** Tapping steps through the orders. */
@Composable
private fun SpottyFlySortChip(sort: SpottyFlySort, onSort: (SpottyFlySort) -> Unit) {
    val name = stringResource(
        when (sort) {
            SpottyFlySort.Recents -> Res.string.spottyfly_sort_recents
            SpottyFlySort.Added -> Res.string.spottyfly_sort_added
            SpottyFlySort.Alphabetical -> Res.string.spottyfly_sort_alphabetical
        }
    )
    Words(
        "\u2195  $name", 13,
        Modifier.clickable { onSort(SpottyFlySort.entries[(sort.ordinal + 1) % SpottyFlySort.entries.size]) }
            .padding(horizontal = 16.dp, vertical = rowSpace(8.dp)),
        FontWeight.Medium,
    )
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
            SpottyFlySwipeToQueue(true, { scope.launch { queue.addToQueue(QueueEntry.StreamingTrack(track = track, url = "")) } }) {
            Row(
                Modifier.fillMaxWidth().clickable { play(tracks, position) }.padding(horizontal = 16.dp, vertical = rowSpace(6.dp)),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Cover(track.album?.thumbnails?.firstOrNull()?.url, Modifier.size(48.dp))
                Column(Modifier.weight(1f)) {
                    Words(track.title, 16, weight = FontWeight.Medium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SpottyFlySongBadge(track)
                        Words(track.artists.joinToString { it.name }, 13, color = MillenniumTheme.colors.muted)
                    }
                }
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
