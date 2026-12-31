/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.spotube.core.ui.theming.AppIcon
import androidx.compose.ui.unit.Dp
import org.jetbrains.compose.resources.pluralStringResource
import org.spotube.spotube.modules.saved_tracks.SavedTracksRepository
import org.spotube.spotube.modules.downloads.DownloadStatus
import org.spotube.spotube.modules.downloads.DownloadManager
import org.spotube.spotube.modules.library.local_tracks.LibraryLocalTracksScreen
import org.spotube.spotube.modules.library.local_tracks.media.rememberLocalMediaPermissionState
import org.spotube.spotube.modules.library.local.LocalMediaCollectionsRepository
import org.spotube.spotube.core.ui.theming.AppTheme
import org.spotube.spotube.modules.saved_tracks.SAVED_TRACKS_COLLECTION_ID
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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

private val LocalAsList = compositionLocalOf { false }

/** What pulling the list down does, where that isn't just loading it again. */
private val LocalPull = compositionLocalOf<(() -> Unit)?> { null }

internal class LibraryRow(
    val key: String, val image: Any?, val title: String, val subtitle: String, val round: Boolean, val route: Routes?,
    /** What a long press is about; null for rows with no menu. */
    val item: SpottyFlyItem? = null,
    val folder: String? = null,
    /** Which source's mark to show; blank for none. */
    val source: String = "",
    /** Where its download stands, if it has one. */
    val state: SpottyFlyRowState? = null,
    /** For a song: tapping plays it, and swiping queues it. */
    val play: (() -> Unit)? = null,
    val queue: (() -> Unit)? = null,
    /** How it stands, on a line of its own so that it has room to be read. */
    val note: String? = null,
    /** What holding a row does where it has its own choices instead of a list's. */
    val menu: (() -> Unit)? = null,
)

private fun item(kind: SpottyFlyItemKind, id: String, title: String, image: Any?) =
    SpottyFlyItem(kind, id, title, image as? String ?: "")

/** What the Library is showing. */
internal enum class SpottyFlyWhat { Playlists, Albums, Artists, Songs, History, Folders }

/** Which of those, by where it is or what state its download is in. */
internal enum class SpottyFlyWhere { All, Cloud, Yours, HolyArrs, Requested, Downloaded, Phone, Missing }

private fun SpottyFlyWhat.tab() = when (this) {
    SpottyFlyWhat.Playlists -> LibraryTab.Playlists
    SpottyFlyWhat.Albums -> LibraryTab.Albums
    SpottyFlyWhat.Artists -> LibraryTab.Artists
    SpottyFlyWhat.Songs -> LibraryTab.Downloads
    // The rest of the app has no tab for it, so whichever was last stays.
    SpottyFlyWhat.History -> null
    SpottyFlyWhat.Folders -> LibraryTab.LocalTracks
}

/** The second row's choices for [what]. */
internal fun spottyFlyWheres(
    what: SpottyFlyWhat, offline: Boolean, missing: Boolean, holyArrs: Boolean = false,
    /** Albums have been asked of HolyArrs. */
    requested: Boolean = false,
): List<SpottyFlyWhere> {
    val all = when (what) {
        SpottyFlyWhat.Playlists -> listOf(
            SpottyFlyWhere.All, SpottyFlyWhere.Cloud, SpottyFlyWhere.Yours, SpottyFlyWhere.Downloaded,
        )
        SpottyFlyWhat.Albums, SpottyFlyWhat.Artists, SpottyFlyWhat.Songs -> listOfNotNull(
            SpottyFlyWhere.All, SpottyFlyWhere.Cloud, SpottyFlyWhere.HolyArrs.takeIf { holyArrs },
            SpottyFlyWhere.Requested.takeIf { holyArrs && requested && what == SpottyFlyWhat.Albums },
            SpottyFlyWhere.Downloaded, SpottyFlyWhere.Phone,
        )
        SpottyFlyWhat.Folders -> listOf(SpottyFlyWhere.Phone)
        // It has its own row of filters.
        SpottyFlyWhat.History -> listOf(SpottyFlyWhere.All)
    }
    // With no connection and no library held here, only what is on the phone is worth offering.
    val reachable = if (offline) all.filter { it == SpottyFlyWhere.Downloaded || it == SpottyFlyWhere.Phone } else all
    val downloads = what == SpottyFlyWhat.Playlists || what == SpottyFlyWhat.Albums || what == SpottyFlyWhat.Songs
    return if (missing && downloads) reachable + SpottyFlyWhere.Missing else reachable
}

/** Your Library: what you're looking at on one row of buttons, and where it is on the row below. */
@Composable
internal fun SpottyFlyLibrary(libraryState: LibraryState = koinInject()) {
    val toolbar by libraryState.uiState.collectAsStateWithLifecycle()
    DisposableEffect(libraryState) {
        libraryState.searchDownloads = true
        onDispose { libraryState.searchDownloads = false }
    }
    val navigation: NavigationCommands = koinInject()
    val offline = spottyFlyOffline()
    val prefs: SpottyFlyPrefs = koinInject()
    val grid by prefs.libraryGrid.collectAsState()
    val collection: SpottyFlyCollection = koinInject()
    val held by collection.library.collectAsState()
    val bare = offline && held == null
    var what by rememberSaveable { mutableStateOf(SpottyFlyWhat.Playlists) }
    var chosen by rememberSaveable { mutableStateOf(SpottyFlyWhere.All) }
    // The rest of the app still speaks of tabs. One set from elsewhere is followed; ours aren't.
    var expected by rememberSaveable { mutableStateOf<LibraryTab?>(null) }
    LaunchedEffect(toolbar.currentTab) {
        val tab = toolbar.currentTab
        if (tab == expected) return@LaunchedEffect
        expected = tab
        when (tab) {
            LibraryTab.Playlists -> what = SpottyFlyWhat.Playlists
            LibraryTab.Albums -> what = SpottyFlyWhat.Albums
            LibraryTab.Artists -> what = SpottyFlyWhat.Artists
            LibraryTab.Downloads -> chosen = SpottyFlyWhere.Downloaded
            LibraryTab.LocalTracks -> {
                what = SpottyFlyWhat.Folders
                chosen = SpottyFlyWhere.Phone
            }
        }
    }
    val holyArrs: SpottyFlyHolyArrs = koinInject()
    val account by holyArrs.account.collectAsState()
    val wishes by holyArrs.wishes.collectAsState()
    val requested = remember(wishes) { spottyFlyRequested(wishes) }
    val outstanding = requested.count { it.stage != HolyStage.Arrived }
    val missing = spottyFlyMissing()
    val count = missing.count(what)
    val wheres = spottyFlyWheres(what, bare, count > 0 || chosen == SpottyFlyWhere.Missing, account.ready, requested.isNotEmpty())
    val where = chosen.takeIf { it in wheres } ?: wheres.first()
    var filter by rememberSaveable { mutableStateOf(HistoryFilter.All) }
    var station by rememberSaveable { mutableStateOf<String?>(null) }
    var historyMenu by remember { mutableStateOf(false) }
    val request: SpottyFlyHistoryRequest = koinInject()
    val asked by request.open.collectAsState()
    LaunchedEffect(asked) {
        if (!asked) return@LaunchedEffect
        what = SpottyFlyWhat.History
        station = request.station.value
        filter = if (station == null) HistoryFilter.All else HistoryFilter.Radio
        request.open.value = false
    }
    fun show(next: SpottyFlyWhat) {
        what = next
        val tab = next.tab() ?: return
        expected = tab
        libraryState.onTabSelected(tab)
    }
    val query = if (toolbar.searchMode) toolbar.searchState.text.toString() else ""

    Column(Modifier.fillMaxSize().background(MillenniumTheme.colors.background).statusBarsPadding()) {
        SpottyFlyTopBar(stringResource(Res.string.spottyfly_tab_library)) {
            if (toolbar.searchMode) {
                RoundButton(SpottyFlyIcons.Close, stringResource(Res.string.spottyfly_close), onClick = libraryState::closeSearch)
            } else {
                RoundButton(SpottyFlyIcons.Find, stringResource(Res.string.spottyfly_find), onClick = libraryState::openSearch)
            }
            if (what == SpottyFlyWhat.History) {
                RoundButton(SpottyFlyIcons.More, stringResource(Res.string.track_list_bulk_actions)) { historyMenu = true }
            }
            if (what == SpottyFlyWhat.Playlists && toolbar.canCreatePlaylist) {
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
        // The last choices would otherwise be half off the screen.
        val whats = rememberLazyListState()
        LaunchedEffect(what) {
            if (what == SpottyFlyWhat.History || what == SpottyFlyWhat.Folders) whats.animateScrollToItem(what.ordinal)
        }
        SpottyFlyTabs(state = whats) {
            items(
                SpottyFlyWhat.entries.filter {
                    // Folders are a way of looking at the phone's files, so only offered there.
                    it != SpottyFlyWhat.Folders || what == it || where == SpottyFlyWhere.Phone
                },
                key = { it.name },
            ) { target ->
                FilterChip(stringResource(target.label()), what == target) { show(target) }
            }
        }
        if (what == SpottyFlyWhat.History) {
            SpottyFlyFilters {
                items(HistoryFilter.entries, key = { it.name }) { target ->
                    SpottyFlySubChip(stringResource(target.label()), filter == target) {
                        filter = target
                        if (target != HistoryFilter.Radio) station = null
                    }
                }
            }
            SpottyFlyHistoryRows(filter, station, query) { station = null }
        } else {
        SpottyFlyFilters {
            items(wheres, key = { it.name }) { target ->
                val name = stringResource(target.label())
                SpottyFlySubChip(
                    when {
                        target == SpottyFlyWhere.Missing && count > 0 -> "$name  $count"
                        target == SpottyFlyWhere.Requested && outstanding > 0 -> "$name  $outstanding"
                        else -> name
                    },
                    where == target,
                ) { chosen = target }
            }
        }
        SpottyFlyOfflineNotice(Modifier.padding(bottom = 8.dp))
        if (where == SpottyFlyWhere.Missing) SpottyFlyMissingBanner(what, missing)
        // Folders says this for itself.
        if (where == SpottyFlyWhere.Phone && what != SpottyFlyWhat.Folders &&
            !rememberLocalMediaPermissionState().isGranted
        ) SpottyFlyPhoneMusicRow()
        // Missing and Requested are always lists: each row says what's wrong and has its own button.
        val check = rememberSpottyFlyCheck()
        CompositionLocalProvider(
            LocalAsList provides (where == SpottyFlyWhere.Missing || where == SpottyFlyWhere.Requested),
            LocalPull provides when (where) {
                SpottyFlyWhere.Downloaded -> check
                // The phone's own files are looked for again, not the services asked.
                SpottyFlyWhere.Phone -> libraryState::refreshLocalTracks
                else -> null
            },
        ) {
        if (where == SpottyFlyWhere.HolyArrs) HolyArrsRows(navigation, what, query)
        else if (where == SpottyFlyWhere.Requested) RequestedRows(navigation, requested, query, holyArrs)
        else when (what) {
            SpottyFlyWhat.Playlists -> Playlists(navigation, where, query, missing)
            SpottyFlyWhat.Albums -> Albums(navigation, where, query, missing)
            SpottyFlyWhat.Artists -> Artists(navigation, where, query)
            SpottyFlyWhat.Songs -> Songs(navigation, where, query, missing)
            SpottyFlyWhat.History -> Unit
            SpottyFlyWhat.Folders -> LibraryLocalTracksScreen(Modifier.weight(1f).padding(horizontal = 12.dp))
        }
        }
        }
    }
    if (historyMenu) SpottyFlyHistoryMenu { historyMenu = false }
    if (toolbar.showCreatePlaylist) SpottyFlyNewPlaylist(onDismiss = libraryState::dismissCreatePlaylist) { made ->
        libraryState.dismissCreatePlaylist()
        navigation.navigateTo(Routes.Playlist(made.id))
    }
}

private fun SpottyFlyWhat.label() = when (this) {
    SpottyFlyWhat.Playlists -> Res.string.spottyfly_filter_playlists
    SpottyFlyWhat.Albums -> Res.string.spottyfly_filter_albums
    SpottyFlyWhat.Artists -> Res.string.spottyfly_filter_artists
    SpottyFlyWhat.Songs -> Res.string.spottyfly_filter_songs
    SpottyFlyWhat.History -> Res.string.spottyfly_history
    SpottyFlyWhat.Folders -> Res.string.spottyfly_filter_folders
}

private fun HistoryFilter.label() = when (this) {
    HistoryFilter.All -> Res.string.spottyfly_filter_all
    HistoryFilter.Music -> Res.string.spottyfly_history_music
    HistoryFilter.Radio -> Res.string.spottyfly_tab_radio
    HistoryFilter.Liked -> Res.string.spottyfly_history_liked
}

private fun SpottyFlyWhere.label() = when (this) {
    SpottyFlyWhere.All -> Res.string.spottyfly_filter_all
    SpottyFlyWhere.Cloud -> Res.string.spottyfly_cloud
    SpottyFlyWhere.Yours -> Res.string.spottyfly_yours
    SpottyFlyWhere.HolyArrs -> Res.string.spottyfly_holyarrs
    SpottyFlyWhere.Requested -> Res.string.spottyfly_holyarrs_requested
    SpottyFlyWhere.Downloaded -> Res.string.spottyfly_filter_downloaded
    SpottyFlyWhere.Phone -> Res.string.spottyfly_phone
    SpottyFlyWhere.Missing -> Res.string.spottyfly_missing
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
        val count = pluralStringResource(Res.plurals.spottyfly_song_count, list.tracks.size, list.tracks.size)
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
        SpottyFlyAction(stringResource(Res.string.spottyfly_go_online), SpottyFlyIcons.Play) { prefs.setOffline(false) }
    }
}

@Composable
private fun ColumnScope.Playlists(
    navigation: NavigationCommands,
    where: SpottyFlyWhere,
    query: String,
    missing: SpottyFlyMissing,
    viewModel: LibraryPlaylistsViewModel = koinViewModel(),
    own: SpottyFlyPlaylists = koinInject(),
) {
    if (where == SpottyFlyWhere.Missing || where == SpottyFlyWhere.Downloaded) {
        DownloadedRows(navigation, where, query, missing) { it != SpottyFlyListKind.Album }
        return
    }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val data = state as? LibraryPlaylistsState.Data
    val playlist = stringResource(Res.string.spottyfly_type_playlist)
    val cloud = stringResource(Res.string.spottyfly_cloud)
    val onDevice = stringResource(Res.string.spottyfly_phone)
    val likedName = stringResource(Res.string.spottyfly_liked_songs)
    val states = spottyFlyListStates()
    val liked = LibraryRow(
        "liked", null, likedName, playlist, false, Routes.SavedTracks,
        item(SpottyFlyItemKind.Liked, "saved_tracks", likedName, null), source = OWN_SOURCE_ID,
        state = states[SpottyFlyListId(SpottyFlyListKind.LikedSongs, SAVED_TRACKS_COLLECTION_ID)],
    )
    val collection: SpottyFlyCollection = koinInject()
    val library by collection.library.collectAsState()
    val plugins: org.spotube.spotube.modules.plugin.PluginManager = koinInject()
    val catalogue by plugins.selectedMetadataPlugin.collectAsState()
    val yours = stringResource(Res.string.spottyfly_yours)
    val made by own.playlists.collectAsState()
    val searched = data?.query.orEmpty()
    // A synced playlist is one here and one on its service: listed once, as a Cloud one.
    val synced = made.mapNotNullTo(HashSet()) { it.link?.remoteId }
    val ownRows = made.filter { it.name.contains(searched, ignoreCase = true) }.map { list ->
        LibraryRow(
            list.id, ownCover(own, list), list.name, "$playlist • " + if (list.link == null) yours else cloud,
            false, Routes.Playlist(list.id),
            item(SpottyFlyItemKind.Playlist, list.id, list.name, ownCover(own, list)),
            source = list.link?.pluginId ?: OWN_SOURCE_ID,
            state = states[SpottyFlyListId(SpottyFlyListKind.Playlist, list.id)],
        )
    }
    /** The source that holds an account's playlist. */
    fun holder(id: String): String =
        library?.sources?.firstOrNull { source -> source.playlists.any { it.playlist.id == id } }?.sourceId
            ?: catalogue?.pluginId.orEmpty()
    val rows = data?.items.orEmpty()
        .filterNot { it is LibraryPlaylistEntry.Online && it.id in synced }.map { entry ->
        when (entry) {
            is LibraryPlaylistEntry.Online -> LibraryRow(
                entry.id, entry.playlist.thumbnails.firstOrNull()?.url, entry.title,
                listOfNotNull(cloud, entry.playlist.owner?.displayName ?: entry.playlist.owner?.username)
                    .joinToString(" • "),
                false, Routes.Playlist(entry.id),
                item(SpottyFlyItemKind.Playlist, entry.id, entry.title, entry.playlist.thumbnails.firstOrNull()?.url),
                source = holder(entry.id),
                state = states[SpottyFlyListId(SpottyFlyListKind.Playlist, entry.id)],
            )
            is LibraryPlaylistEntry.Local -> LibraryRow(
                entry.id, null, entry.title, "$playlist • $onDevice", false, Routes.LocalPlaylist(entry.id),
                item(SpottyFlyItemKind.LocalPlaylist, entry.id, entry.title, null), source = PHONE_SOURCE_ID,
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
            "$cloud • " + pluralStringResource(Res.plurals.spottyfly_song_count, source.liked.size, source.liked.size), false,
            Routes.AccountLikes(source.sourceId), null, source = source.sourceId,
            state = states[SpottyFlyListId(SpottyFlyListKind.LikedSongs, ACCOUNT_LIKES_ID)],
        )
    }
    val everything = if (data != null && !searching) listOf(liked) + ownRows + accounts + rows else ownRows + rows
    val all = everything.filter {
        when (where) {
            SpottyFlyWhere.Yours -> it.source == OWN_SOURCE_ID || it.source == PHONE_SOURCE_ID
            SpottyFlyWhere.Cloud -> it.source != OWN_SOURCE_ID && it.source != PHONE_SOURCE_ID
            else -> true
        }
    }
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
    Column(Modifier.weight(1f)) {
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

/** The lists whose download switch is on: all of them, or those with songs still to come. */
@Composable
private fun ColumnScope.DownloadedRows(
    navigation: NavigationCommands,
    where: SpottyFlyWhere,
    query: String,
    missing: SpottyFlyMissing,
    wanted: (SpottyFlyListKind) -> Boolean,
) {
    val lists = spottyFlyDownloadedLists()
    val downloader: SpottyFlyDownloader = koinInject()
    val marked by downloader.lists.collectAsState()
    // In Missing, a list opens on what it lacks and why.
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    val inside = marked.firstOrNull { it.list.kind.name + it.list.id == opened }
    if (where == SpottyFlyWhere.Missing && inside != null) {
        Column(Modifier.weight(1f)) {
            SpottyFlyMissingList(inside, lists.firstOrNull { it.key == opened }, navigation) { opened = null }
        }
        return
    }
    val states = spottyFlyListStates(retryable = where == SpottyFlyWhere.Missing)
    val collection: SpottyFlyCollection = koinInject()
    val library by collection.library.collectAsState()
    val cloud = stringResource(Res.string.spottyfly_cloud)
    val local = stringResource(Res.string.spottyfly_yours)
    val ownStore: SpottyFlyPlaylists = koinInject()
    val ownLists by ownStore.playlists.collectAsState()
    val short = missing.lists.mapTo(HashSet()) { it.list.kind.name + it.list.id }
    val rows = lists.filter { wanted(it.kind) && it.title.contains(query, ignoreCase = true) }
        .filter { where != SpottyFlyWhere.Missing || it.key in short }
        .map { list ->
            val state = states.entries.firstOrNull { it.key.kind.name + it.key.id == list.key }?.value
            // Marked as in the other views: a downloaded list is the same list, not a copy of it.
            val id = list.item.id
            val mine = isOwnPlaylist(id) || id == SAVED_TRACKS_COLLECTION_ID || id == "saved_tracks"
            val linked = ownLists.firstOrNull { it.id == id }?.link?.pluginId
            val source = if (mine) linked ?: OWN_SOURCE_ID else library?.holderOfList(id)
                ?: library?.sources?.firstOrNull { held -> held.playlists.any { it.playlist.id == id } }?.sourceId
            val kept = if (mine && linked == null) local else cloud.takeIf { source != null || id == ACCOUNT_LIKES_ID }
            LibraryRow(
                list.key, list.image, list.title,
                state?.summary ?: listOfNotNull(kept, list.subtitle).joinToString(" • "), false, list.route, list.item,
                source = source.orEmpty(),
                state = state,
                play = if (where == SpottyFlyWhere.Missing) ({ opened = list.key }) else null,
            )
        }
    Column(Modifier.weight(1f)) {
        Entries(rows, false, null, {}, { _, _ -> }, navigation)
    }
}

@Composable
private fun ColumnScope.Albums(
    navigation: NavigationCommands,
    where: SpottyFlyWhere,
    query: String,
    missing: SpottyFlyMissing,
    viewModel: LibraryAlbumsViewModel = koinViewModel(),
) {
    if (where == SpottyFlyWhere.Missing) {
        DownloadedRows(navigation, where, query, missing) { it == SpottyFlyListKind.Album }
        return
    }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val album = stringResource(Res.string.spottyfly_type_album)
    val cloud = stringResource(Res.string.spottyfly_cloud)
    val onDevice = stringResource(Res.string.spottyfly_phone)
    val downloader: SpottyFlyDownloader = koinInject()
    val index: SpottyFlyDownloadIndex = koinInject()
    val marked by downloader.lists.collectAsState()
    val downloaded by index.tracks.collectAsState()
    val collection: SpottyFlyCollection = koinInject()
    val library by collection.library.collectAsState()
    val plugins: org.spotube.spotube.modules.plugin.PluginManager = koinInject()
    val catalogue by plugins.selectedMetadataPlugin.collectAsState()
    val states = spottyFlyListStates()
    fun stateOf(id: String) = states[SpottyFlyListId(SpottyFlyListKind.Album, id)]
    val data = state as? LibraryAlbumsState.Data
    val entries = data?.items.orEmpty()
    val saved = entries.filterIsInstance<LibraryAlbumEntry.Online>()
    val searched = data?.query.orEmpty()
    fun matches(mine: SpottyFlyDownloadedAlbum) = searched.isBlank() || mine.title.contains(searched, true) ||
        mine.artists.any { it.contains(searched, true) }
    val kept = spottyFlyDownloadedAlbums(marked).filter(::matches)
    val phone = remember(entries, downloaded) {
        spottyFlyPhoneAlbums(entries.filterIsInstance<LibraryAlbumEntry.Local>().map { it.album }, downloaded)
    }
    val cloudRows = saved.map { entry ->
        LibraryRow(
            entry.id, entry.album.thumbnails.firstOrNull()?.url, entry.title,
            "$cloud • " + entry.album.artists.joinToString { it.name }, false, Routes.Album(entry.id),
            item(SpottyFlyItemKind.Album, entry.id, entry.title, entry.album.thumbnails.firstOrNull()?.url),
            source = library?.holderOfList(entry.id) ?: catalogue?.pluginId.orEmpty(), state = stateOf(entry.id),
        )
    }
    val sources: SpottyFlySources = koinInject()
    val fetched by sources.kept.collectAsState()
    val played by sources.copies.collectAsState()
    fun keptRow(mine: SpottyFlyDownloadedAlbum): LibraryRow {
        val image = mine.image.ifBlank { null }
        return LibraryRow(
            mine.id, image, mine.title, "$album • " + mine.artists.joinToString(), false, Routes.Album(mine.id),
            item(SpottyFlyItemKind.Album, mine.id, mine.title, image),
            // Marked only when all of its songs came from the same place.
            source = marked.firstOrNull { it.list.id == mine.id }?.tracks.orEmpty().map {
                spottyFlyAudioSource(true, fetched[it.id]?.pluginId, played[it.id]?.pluginId, library.holderOf(it.id))
            }.distinct().singleOrNull().orEmpty(),
            state = stateOf(mine.id) ?: SpottyFlyRowState(done = true),
        )
    }
    val phoneRows = entries.filterIsInstance<LibraryAlbumEntry.Local>().filter { it.album in phone }.map { entry ->
        LibraryRow(
            entry.id, entry.album.coverBytes, entry.title, "$album • $onDevice", false, Routes.LocalAlbum(entry.id),
            item(SpottyFlyItemKind.LocalAlbum, entry.id, entry.title, null), source = PHONE_SOURCE_ID,
        )
    }
    val rows = when (where) {
        SpottyFlyWhere.Cloud -> cloudRows
        SpottyFlyWhere.Downloaded -> kept.map(::keptRow)
        SpottyFlyWhere.Phone -> phoneRows
        // Each once: a saved album may also be downloaded, and a downloaded one is also files here.
        else -> cloudRows + kept.filter { mine -> saved.none { it.id == mine.id } }.map(::keptRow) +
            phoneRows.filter { row ->
                kept.none { it.title.equals(row.title, true) } && saved.none { it.title.equals(row.title, true) }
            }
    }
    Column(Modifier.weight(1f)) {
        Entries(
            rows, state is LibraryAlbumsState.Loading && rows.isEmpty(),
            (state as? LibraryAlbumsState.Error)?.message?.takeIf { rows.isEmpty() },
            viewModel::refresh, viewModel::onItemsVisible, navigation,
        )
    }
}

@Composable
private fun ColumnScope.Artists(
    navigation: NavigationCommands,
    where: SpottyFlyWhere,
    query: String,
    viewModel: LibraryArtistsViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val artist = stringResource(Res.string.spottyfly_type_artist)
    val entries = (state as? LibraryArtistsState.Data)?.items.orEmpty()
    val index: SpottyFlyDownloadIndex = koinInject()
    val downloaded by index.tracks.collectAsState()
    val plugins: org.spotube.spotube.modules.plugin.PluginManager = koinInject()
    val catalogue by plugins.selectedMetadataPlugin.collectAsState()
    val library by koinInject<SpottyFlyCollection>().library.collectAsState()
    val cloud = stringResource(Res.string.spottyfly_cloud)
    val onDevice = stringResource(Res.string.spottyfly_phone)
    val rows = if (where == SpottyFlyWhere.Downloaded) {
        downloaded.flatMap { track -> track.artists.filter { it.id.isNotBlank() } }
            .groupBy { it.id }
            .filterValues { it.first().name.contains(query, ignoreCase = true) }
            .map { (id, songs) ->
                val name = songs.first().name
                val image = songs.first().thumbnails?.firstOrNull()?.url
                LibraryRow(
                    id, image, name, pluralStringResource(Res.plurals.spottyfly_song_count, songs.size, songs.size), true,
                    Routes.Artist(id), item(SpottyFlyItemKind.Artist, id, name, image),
                    source = library?.holderOfList(id).orEmpty(),
                )
            }
    } else entries.mapNotNull { entry ->
        when (entry) {
            is LibraryArtistEntry.Online -> if (where == SpottyFlyWhere.Phone) null else LibraryRow(
                entry.id, entry.artist.thumbnails.firstOrNull()?.url, entry.title, "$artist • $cloud", true,
                Routes.Artist(entry.id),
                item(SpottyFlyItemKind.Artist, entry.id, entry.title, entry.artist.thumbnails.firstOrNull()?.url),
                source = library?.holderOfList(entry.id) ?: catalogue?.pluginId.orEmpty(),
            )
            is LibraryArtistEntry.Local -> if (where == SpottyFlyWhere.Cloud) null else LibraryRow(
                entry.id, entry.artist.coverBytes, entry.title, "$artist • $onDevice", true,
                Routes.LocalArtist(entry.id),
                item(SpottyFlyItemKind.LocalArtist, entry.id, entry.title, null), source = PHONE_SOURCE_ID,
            )
        }
    }
    Column(Modifier.weight(1f)) {
        Entries(
            rows, state is LibraryArtistsState.Loading && rows.isEmpty(),
            (state as? LibraryArtistsState.Error)?.message?.takeIf { rows.isEmpty() },
            viewModel::refresh, viewModel::onItemsVisible, navigation,
        )
    }
}

/** Every song you have, one by one: downloaded, liked on an account, or a file on the phone. */
@Composable
private fun ColumnScope.Songs(
    navigation: NavigationCommands,
    where: SpottyFlyWhere,
    query: String,
    missing: SpottyFlyMissing,
    index: SpottyFlyDownloadIndex = koinInject(),
    files: DownloadedTracks = koinInject(),
    queue: AudioPlayerQueue = koinInject(),
    phone: LocalMediaCollectionsRepository = koinInject(),
    likes: SavedTracksRepository = koinInject(),
) {
    val scope = rememberCoroutineScope()
    if (where == SpottyFlyWhere.Missing) {
        var picked by remember { mutableStateOf<MetadataTrack?>(null) }
        val rows = missing.songRows(query) { picked = it }
        Column(Modifier.weight(1f)) { Entries(rows, false, null, {}, { _, _ -> }, navigation) }
        picked?.let { SpottyFlyMissingSong(it) { picked = null } }
        return
    }
    val known by index.tracks.collectAsState()
    val onPhone by phone.tracks.collectAsState()
    // Files deleted since they were downloaded drop out of the list.
    val downloaded by produceState(emptyList<MetadataTrack>(), known) {
        value = known.filter { files.find(it.id, it) != null }.asReversed()
    }
    // Read again when the library is, so that a pull shows what has changed.
    val synced by koinInject<SpottyFlyCollection>().library.collectAsState()
    val liked by produceState(emptyList<MetadataTrack>(), synced) {
        value = try {
            likes.accountLikes()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
    }
    val cloud = stringResource(Res.string.spottyfly_cloud)
    val onDevice = stringResource(Res.string.spottyfly_phone)
    val saved = remember(downloaded) { downloaded.mapTo(HashSet()) { it.id } }
    fun matches(title: String, artists: List<String>) = query.isBlank() || title.contains(query, true) ||
        artists.any { it.contains(query, true) }
    val online: List<MetadataTrack> = when (where) {
        SpottyFlyWhere.Cloud -> liked
        SpottyFlyWhere.Downloaded -> downloaded
        SpottyFlyWhere.Phone -> emptyList()
        else -> (downloaded + liked).distinctBy { it.id }
    }.filter { track -> matches(track.title, track.artists.map { it.name }) }
    val local = if (where == SpottyFlyWhere.Cloud || where == SpottyFlyWhere.Downloaded) emptyList() else {
        remember(onPhone, downloaded) { spottyFlyNotDownloads(onPhone, downloaded) }
            .filter { matches(it.name, it.artists) }
    }
    val entries = online.map { QueueEntry.StreamingTrack(track = it, url = "") } + local.map {
        QueueEntry.LocalTrack(
            name = it.name, artists = it.artists, duration = it.durationMs, album = it.album,
            coverBytes = it.coverBytes, url = it.path,
        )
    }
    fun play(from: Int) {
        scope.launch { queue.load(entries = entries, autoPlay = true, startPosition = from, collectionEntry = null) }
    }
    val sources: SpottyFlySources = koinInject()
    val choices: SpottyFlyChoices = koinInject()
    val fetched by sources.kept.collectAsState()
    val played by sources.copies.collectAsState()
    val collection: SpottyFlyCollection = koinInject()
    val library by collection.library.collectAsState()
    var menuFor by remember { mutableStateOf<MetadataTrack?>(null) }
    var fileFor by remember { mutableStateOf<Int?>(null) }
    val rows = online.mapIndexed { position, track ->
        val here = track.id in saved
        LibraryRow(
            track.id, track.art(), track.title,
            listOfNotNull(cloud.takeIf { !here }, track.artists.joinToString { it.name }).joinToString(" • "),
            false, null,
            source = spottyFlyAudioSource(
                here, fetched[track.id]?.pluginId, played[track.id]?.pluginId, library.holderOf(track.id),
            ),
            state = SpottyFlyRowState(done = true).takeIf { here },
            play = { play(position) },
            queue = { scope.launch { queue.addToQueue(entries[position]) } },
            menu = { menuFor = track },
        )
    } + local.mapIndexed { position, file ->
        val at = online.size + position
        LibraryRow(
            file.path, file.coverBytes, file.name,
            (listOf(onDevice) + file.artists).filter { it.isNotBlank() }.joinToString(" • "),
            false, null, source = PHONE_SOURCE_ID, play = { play(at) },
            queue = { scope.launch { queue.addToQueue(entries[at]) } },
            menu = { fileFor = at },
        )
    }
    menuFor?.let { track -> SpottyFlyOwnSongMenu(track, onClose = { menuFor = null }) }
    // A file on the phone is not a service's song, so it can only be played and queued.
    fileFor?.let { at ->
        val entry = entries.getOrNull(at) ?: return@let
        SpottyFlySheet(rows[at].title, { fileFor = null }) {
            DeviceRow(stringResource(Res.string.spottyfly_play), null) { play(at); fileFor = null }
            DeviceRow(stringResource(Res.string.spottyfly_play_next), null) {
                scope.launch { queue.addAllAfterCurrent(listOf(entry)) }
                fileFor = null
            }
            DeviceRow(stringResource(Res.string.spottyfly_add_queue), null) {
                scope.launch { queue.addToQueue(entry) }
                fileFor = null
            }
        }
    }
    if (entries.isNotEmpty()) Row(
        Modifier.padding(start = 16.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // All of them isn't one of them: Home doesn't take the first song for a choice.
        SpottyFlyAction(stringResource(Res.string.spottyfly_play_all), SpottyFlyIcons.Play) { choices.skipNext(); play(0) }
        SpottyFlyAction(stringResource(Res.string.spottyfly_shuffle), SpottyFlyIcons.Shuffle) {
            choices.skipNext()
            scope.launch {
                queue.load(entries = entries.shuffled(), autoPlay = true, startPosition = 0, collectionEntry = null)
            }
        }
    }
    Column(Modifier.weight(1f)) { Entries(rows, false, null, {}, { _, _ -> }, navigation) }
}

/** How much of a large library is queued at once, and how far back from the song picked. */
private const val HOLY_QUEUE = 500
private const val HOLY_BEFORE = 50

/** What the listener's own HolyArrs has files for, from the copy of its list kept on the phone. */
@Composable
private fun ColumnScope.HolyArrsRows(
    navigation: NavigationCommands,
    what: SpottyFlyWhat,
    query: String,
    collection: SpottyFlyCollection = koinInject(),
    holyArrs: SpottyFlyHolyArrs = koinInject(),
    index: SpottyFlyDownloadIndex = koinInject(),
    shelves: SpottyFlyShelves = koinInject(),
    queue: AudioPlayerQueue = koinInject(),
) {
    val shelf = collection.shelf ?: return
    val scope = rememberCoroutineScope()
    val held by shelf.library.collectAsState()
    val status by shelf.status.collectAsState()
    val reachable by holyArrs.reachable.collectAsState()
    val downloaded by index.tracks.collectAsState()
    val arrangement by shelves.state.collectAsState()
    val states = spottyFlyListStates()
    val artist = stringResource(Res.string.spottyfly_type_artist)
    fun play(songs: List<MetadataTrack>, from: Int) {
        val start = (from - HOLY_BEFORE).coerceAtLeast(0)
        scope.launch {
            queue.load(
                entries = songs.drop(start).take(HOLY_QUEUE).map { QueueEntry.StreamingTrack(track = it, url = "") },
                autoPlay = true, startPosition = from - start, collectionEntry = null,
            )
        }
    }
    // A household's songs run to many thousands, so they are put in order away from the screen's own thread.
    val songs by produceState(emptyList<MetadataTrack>(), held, what, query, arrangement) {
        value = if (what != SpottyFlyWhat.Songs) emptyList() else withContext(Dispatchers.Default) {
            val matching = held?.albums.orEmpty().flatMap { it.tracks }.filter { track ->
                query.isBlank() || track.title.contains(query, true) || track.artists.any { it.name.contains(query, true) }
            }
            spottyFlyArrange(matching, arrangement, { it.id }, { it.title })
        }
    }
    var menuFor by remember { mutableStateOf<MetadataTrack?>(null) }
    menuFor?.let { track -> SpottyFlyOwnSongMenu(track, onClose = { menuFor = null }) }
    val rows = when (what) {
        SpottyFlyWhat.Albums -> remember(held, query, states) {
            held?.albums.orEmpty().map { it.album }.filter { album ->
                query.isBlank() || album.title.contains(query, true) || album.artists.any { it.name.contains(query, true) }
            }.map { album ->
                val image = album.thumbnails.firstOrNull()?.url
                LibraryRow(
                    album.id, image, album.title,
                    listOfNotNull(album.artists.joinToString { it.name }, album.releaseDate?.take(4)).joinToString(" • "),
                    false, Routes.Album(album.id), item(SpottyFlyItemKind.Album, album.id, album.title, image),
                    source = HOLYARRS_ID, state = states[SpottyFlyListId(SpottyFlyListKind.Album, album.id)],
                )
            }
        }
        SpottyFlyWhat.Artists -> remember(held, query) {
            held?.artists.orEmpty().filter { it.name.contains(query, true) }.map { person ->
                val image = person.thumbnails.firstOrNull()?.url
                LibraryRow(
                    person.id, image, person.name, artist, true, Routes.Artist(person.id),
                    item(SpottyFlyItemKind.Artist, person.id, person.name, image), source = HOLYARRS_ID,
                )
            }
        }
        else -> remember(songs, downloaded) {
            val here = downloaded.mapTo(HashSet()) { it.id }
            songs.mapIndexed { position, track ->
                LibraryRow(
                    track.id, track.art(), track.title,
                    listOfNotNull(track.artists.joinToString { it.name }, track.album?.title).joinToString(" • "),
                    false, null, source = HOLYARRS_ID,
                    state = SpottyFlyRowState(done = true).takeIf { track.id in here },
                    play = { play(songs, position) },
                    queue = { scope.launch { queue.addToQueue(QueueEntry.StreamingTrack(track = track, url = "")) } },
                    menu = { menuFor = track },
                )
            }
        }
    }
    val note = when {
        !reachable -> Res.string.spottyfly_holyarrs_shelf_away
        held == null || (status.syncing && held?.albums.isNullOrEmpty()) -> Res.string.spottyfly_holyarrs_shelf_reading
        else -> null
    }
    if (note != null) Words(
        stringResource(note), 13, Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        color = MillenniumTheme.colors.muted, lines = 3,
    )
    val upgrades by koinInject<SpottyFlyUpgrader>().state.collectAsState()
    if (upgrades.replaced > 0) Words(
        pluralStringResource(
            Res.plurals.spottyfly_holy_replaced, upgrades.replaced, upgrades.replaced,
            sizeText(upgrades.extraBytes.coerceAtLeast(0)),
        ),
        13, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), color = MillenniumTheme.colors.muted, lines = 3,
    )
    if (upgrades.lowSpace) Words(
        stringResource(Res.string.spottyfly_holy_low_space), 13, Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        color = MillenniumTheme.colors.accent, lines = 3,
    )
    if (what == SpottyFlyWhat.Songs && songs.isNotEmpty()) Row(
        Modifier.padding(start = 16.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SpottyFlyAction(stringResource(Res.string.spottyfly_play_all), SpottyFlyIcons.Play) { play(songs, 0) }
        SpottyFlyAction(stringResource(Res.string.spottyfly_shuffle), SpottyFlyIcons.Shuffle) { play(songs.shuffled(), 0) }
    }
    CompositionLocalProvider(LocalPull provides {
        holyArrs.nudge()
        shelf.refresh(HOLYARRS_ID)
    }) {
        Column(Modifier.weight(1f)) { Entries(rows, note != null, null, {}, { _, _ -> }, navigation) }
    }
}

/** Albums asked of HolyArrs, and what has become of each. */
@Composable
private fun ColumnScope.RequestedRows(
    navigation: NavigationCommands, requested: List<HolyWish>, query: String, holyArrs: SpottyFlyHolyArrs,
) {
    val scope = rememberCoroutineScope()
    var picked by remember { mutableStateOf<HolyWish?>(null) }
    picked?.let { SpottyFlyRequestSheet(it, { picked = null }) }
    val collection: SpottyFlyCollection = koinInject()
    val shelf = collection.shelf?.library?.collectAsState()?.value
    val albums = remember(shelf) { shelf?.albums.orEmpty().map { it.album } }
    Words(
        stringResource(Res.string.spottyfly_holyarrs_requested_about), 13, Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        color = MillenniumTheme.colors.muted, lines = 3,
    )
    val rows = requested.filter { it.album.contains(query, true) || it.artist.contains(query, true) }.map { wish ->
        val text = requestText(wish)
        val stuck = wish.stage == HolyStage.Unmatched
        LibraryRow(
            wish.id, wish.image, wish.album, wish.artist, false, null,
            source = HOLYARRS_ID,
            state = if (stuck) SpottyFlyRowState(error = text, retry = { scope.launch { holyArrs.again(wish.id) } })
            else SpottyFlyRowState(done = wish.stage == HolyStage.Arrived, queued = wish.stage != HolyStage.Arrived),
            // One that has come opens like any album; holding it still offers the request's own choices.
            play = {
                val album = if (wish.stage == HolyStage.Arrived) spottyFlyArrivedAlbum(wish, albums) else null
                if (album == null) picked = wish else navigation.navigateTo(Routes.Album(album.id))
            },
            note = text.takeUnless { stuck }, menu = { picked = wish },
        )
    }
    CompositionLocalProvider(LocalPull provides { holyArrs.nudge() }) {
        Column(Modifier.weight(1f)) { Entries(rows, false, null, {}, { _, _ -> }, navigation) }
    }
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
    val listed = remember(rows, arrangement, top, bottom) {
        top + spottyFlyArrange(rows, arrangement, { it.item?.key ?: it.key }, { it.title }) + bottom
    }
    val wantsGrid by prefs.libraryGrid.collectAsState()
    // Songs, and anything with something to say about its download, read better as a list.
    val asList = LocalAsList.current
    val grid = wantsGrid && !asList && remember(rows) { rows.none { it.play != null || it.state?.retry != null } }
    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    val last by remember {
        derivedStateOf {
            if (gridState.layoutInfo.totalItemsCount > 0) gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index
            else listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index
        }
    }
    LaunchedEffect(last) {
        onViewport(last, if (grid) gridState.layoutInfo.totalItemsCount else listState.layoutInfo.totalItemsCount)
    }
    val inset = LocalAppShellBottomInset.current + 16.dp
    val searched by koinInject<LibraryState>().uiState.collectAsStateWithLifecycle()
    fun open(row: LibraryRow) {
        row.play?.let { return it() }
        val route = row.route
        if (route == null) onSpecial(row) else navigation.navigateTo(route)
    }
    fun hold(row: LibraryRow) {
        row.menu?.let { return it() }
        if (row.folder != null) ui?.menuFolder = row.folder else ui?.menuItem = row.item
    }
    fun subtitle(row: LibraryRow) = row.subtitle
    @Composable
    fun Pinned(row: LibraryRow, size: Dp) {
        if (row.item?.key in arrangement.pins) AppIcon(
            SpottyFlyIcons.Pin, null, Modifier.padding(end = 4.dp).size(size), tint = MillenniumTheme.colors.accent,
        )
    }
    @Composable
    fun Art(row: LibraryRow, modifier: Modifier) {
        if (row.folder != null) Cover(null, modifier)
        else if (row.route == Routes.SavedTracks) LikedCover(modifier)
        else Cover(row.image, modifier, if (row.round) CircleShape else RoundedCornerShape(4.dp))
    }
    val footer: @Composable () -> Unit = {
        if (error != null) SpottyFlyError(error, onRetry)
        else if (!loading && listed.isEmpty() && !asList) Words(
            stringResource(Res.string.spottyfly_nothing_here), 14, Modifier.padding(16.dp), color = MillenniumTheme.colors.muted,
        )
        val term = if (searched.searchMode) searched.searchState.text.toString().trim() else ""
        if (term.isNotEmpty()) SearchEverywhere(term)
    }
    if (!asList || listed.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
        SpottyFlySortChip(arrangement.sort, shelves::setSort)
        Spacer(Modifier.weight(1f))
        if (!asList && rows.none { it.play != null || it.state?.retry != null }) RoundButton(
            if (wantsGrid) SpottyFlyIcons.Rows else SpottyFlyIcons.Grid,
            stringResource(if (wantsGrid) Res.string.spottyfly_view_list else Res.string.spottyfly_view_grid),
            Modifier.padding(end = 8.dp), iconSize = 20.dp,
        ) { prefs.setLibraryGrid(!wantsGrid) }
    }
    SpottyFlyPullToRefresh(LocalPull.current ?: rememberSpottyFlyReread(onRetry), Modifier.fillMaxSize()) {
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
                        Pinned(row, 12.dp)
                        SpottyFlySourceBadge(row.source, Modifier.padding(end = 4.dp), 12.dp)
                        Words(subtitle(row), 11, color = MillenniumTheme.colors.muted, lines = 2)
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
                SpottyFlySwipeToQueue(row.queue != null, { row.queue?.invoke() }) {
                Row(
                    Modifier.fillMaxWidth().combinedClickable(onClick = { open(row) }, onLongClick = { hold(row) }).padding(horizontal = 16.dp, vertical = rowSpace(6.dp)),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Art(row, Modifier.size(64.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Words(row.title, 16, weight = FontWeight.Medium)
                        if (subtitle(row).isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                            Pinned(row, 14.dp)
                            SpottyFlySourceBadge(row.source, Modifier.padding(end = 4.dp))
                            Words(subtitle(row), 13, color = MillenniumTheme.colors.muted)
                        }
                        row.note?.let { Words(it, 12, color = MillenniumTheme.colors.muted, lines = 3) }
                        row.state?.error?.let { Words(it, 12, color = AppTheme.colors.error, lines = 3) }
                    }
                    row.state?.let { SpottyFlyRowMark(it) }
                    if (row.play != null && row.menu != null) RoundButton(
                        SpottyFlyIcons.More, stringResource(Res.string.spottyfly_menu), size = 36.dp, iconSize = 20.dp,
                        tint = MillenniumTheme.colors.muted, onClick = row.menu,
                    )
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
                if (onBack != null) SpottyFlyAction(stringResource(Res.string.spottyfly_back), SpottyFlyIcons.Back, onClick = onBack)
                if (tracks.isNotEmpty()) {
                    SpottyFlyAction(stringResource(Res.string.spottyfly_play_all), SpottyFlyIcons.Play) { play(tracks, 0) }
                    SpottyFlyAction(stringResource(Res.string.spottyfly_shuffle), SpottyFlyIcons.Shuffle) { play(tracks.shuffled(), 0) }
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
                Cover(track.art(), Modifier.size(64.dp))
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
