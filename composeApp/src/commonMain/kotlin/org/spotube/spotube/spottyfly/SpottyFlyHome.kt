/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import co.touchlab.kermit.Logger
import compose.icons.FeatherIcons
import compose.icons.feathericons.Edit2
import compose.icons.feathericons.Mic
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.plugin_interfaces.plugin_apis.metadata.browse.MetadataBrowseItem
import org.spotube.plugin_interfaces.plugin_apis.metadata.common.PaginationStrategy
import org.spotube.plugin_interfaces.plugin_apis.metadata.playlist.MetadataPlaylist
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.audioplayer.AudioPlayerInterface
import org.spotube.spotube.core.audioplayer.AudioPlayerQueue
import org.spotube.spotube.core.audioplayer.PlayerState
import org.spotube.spotube.core.audioplayer.QueueEntry
import org.spotube.spotube.modules.downloads.DownloadedTracks
import org.spotube.spotube.core.navigation.NavigationCommands
import org.spotube.spotube.core.navigation.Routes
import org.spotube.spotube.core.network.connectivity.NetworkMonitor
import org.spotube.spotube.core.network.connectivity.NetworkStatus
import org.spotube.spotube.core.ui.theming.AppIcon
import org.spotube.spotube.modules.library.LibraryRepository
import org.spotube.spotube.modules.library.LibraryState
import org.spotube.spotube.modules.library.LibraryTab
import org.spotube.spotube.modules.playlist.PlaylistRepository
import org.spotube.spotube.modules.plugin.PluginAbility
import org.spotube.spotube.modules.plugin.PluginManager
import org.spotube.spotube.modules.plugin.PluginManagerStates
import org.spotube.spotube.modules.shell.ConnectStatusBanner
import org.spotube.spotube.modules.shell.LocalAppShellBottomInset
import spotube.composeapp.generated.resources.*

/** How many of a category's things its row on Home holds. */
private const val CATEGORY_ROW = 20
/** How much of "Recently played" the row holds; "See all" has the rest. */
private const val RECENT_ROW = 16
/** How many of a section's things are shown small while Home is being edited. */
private const val PREVIEW = 8

/** One of the tiles at the top: a list, or something else that was played. */
private data class HomeTile(
    val key: String, val title: String, val image: String, val item: SpottyFlyItem?, val played: Played?,
)

private sealed interface SeeAll {
    data object Recents : SeeAll
    data class Group(val section: String) : SeeAll
    data class Category(val name: String) : SeeAll
    /** [back] is where it was opened from, when that was a section's own page. */
    data class Row(val row: HomeRow, val back: SeeAll? = null) : SeeAll
}

/** What a section holds: a mix, or something from a service. */
private sealed interface Entry {
    data class Mix(val offer: Offer) : Entry
    data class Thing(val thing: HomeItem) : Entry
}

/** A mix "For you" offers, from ListenBrainz or made on the phone. */
private data class Offer(val id: String, val title: String, val line: String, val source: String, val play: () -> Unit)

/** A row's or a section's name and what to do about it, from holding its title. */
private data class HeldTitle(val title: String, val hide: () -> Unit)

@Composable
internal fun SpottyFlyHome() {
    val ui = LocalSpottyFly.current ?: return
    val navigation: NavigationCommands = koinInject()
    val libraryState: LibraryState = koinInject()
    val network: NetworkMonitor = koinInject()
    val prefs: SpottyFlyPrefs = koinInject()
    val store: SpottyFlyHomeStore = koinInject()
    val sources: SpottyFlyHomeSources = koinInject()
    val forYou: SpottyFlyForYou = koinInject()
    val networkStatus by network.status.collectAsState()
    val online = networkStatus == NetworkStatus.Online
    val chosenOffline by prefs.offline.collectAsState()
    val layout by store.layout.collectAsState()
    var pulls by remember { mutableStateOf(0) }
    var seeAll by remember { mutableStateOf<SeeAll?>(null) }
    var held by remember { mutableStateOf<HeldTitle?>(null) }
    var adding by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    var dj by remember { mutableStateOf(false) }
    val djay: SpottyFlyDj = koinInject()
    val editing = ui.editingHome
    // Leaving Home ends the editing.
    DisposableEffect(Unit) { onDispose { ui.editingHome = false } }
    SpottyFlyBack(editing) { ui.editingHome = false }
    SpottyFlyBack(seeAll != null) { seeAll = (seeAll as? SeeAll.Row)?.back }

    val tiles = homeTiles(pulls)
    val played by koinInject<SpottyFlyPlayed>().items.collectAsState()
    val recents = played.take(RECENT_ROW)
    val offers = offers(forYou, online, pulls)
    val suggestions by sources.suggestions.collectAsState()
    val categories by sources.categories.collectAsState()

    val plugins: PluginManager = koinInject()
    val pluginState by plugins.state.collectAsState()
    val service by plugins.selectedMetadataPlugin.collectAsState()
    val signedIn by remember(service) { service?.loggedInFlow ?: kotlinx.coroutines.flow.flowOf(false) }.collectAsState(false)
    val librarySources by prefs.librarySources.collectAsState()
    val suggesting = homeSections(layout).any { takesRows(it) && shows(layout, it) }
    LaunchedEffect(online, pluginState, service, signedIn, librarySources, suggesting, editing, pulls) {
        if (online && (suggesting || editing)) sources.load()
    }
    val wanted = layout.categories.filter { editing || categorySection(it) !in layout.hidden }
    LaunchedEffect(online, wanted, categories.keys, suggestions.loading) {
        if (online) wanted.forEach(sources::loadCategory)
    }

    val listState = rememberLazyListState()
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val rows = suggestions.rows.orEmpty()
    val feeds = remember(rows, layout) { homeFeeds(rows, layout) }

    fun feedsOf(section: String) = feeds.filter { it.section == section }

    fun categoryItems(name: String): List<HomeItem> =
        combined(categories[name.lowercase()]?.rows.orEmpty().groupBy { it.source }.values.toList())

    fun entries(section: String): List<Entry> {
        val things = if (online) combined(feedsOf(section).filter { it.on }.map { it.rows }).map { Entry.Thing(it) } else emptyList()
        // "For you" takes a mix made here and a thing from a service in turn.
        return if (section != HOME_FOR_YOU) things else inTurn(listOf(offers.map { Entry.Mix(it) }, things))
    }

    fun marks(section: String): List<String> = if (!takesRows(section)) emptyList() else
        ((if (section == HOME_FOR_YOU) offers.map { it.source } else emptyList()) +
            (if (online) feedsOf(section).filter { it.on }.map { it.source } else emptyList())).distinct()

    fun name(section: String): String = categoryOf(section) ?: ""

    /** A section as Home shows it; false from [has] when there is nothing to put in it. */
    fun has(section: String): Boolean = when {
        section == HOME_TILES -> tiles.isNotEmpty()
        section == HOME_RECENTS -> recents.isNotEmpty()
        takesRows(section) -> entries(section).isNotEmpty()
        else -> online && categoryItems(name(section)).isNotEmpty()
    }

    /** Where a section's "See all" leads: straight to the row, when there is only the one. */
    fun all(section: String): SeeAll {
        val only = feedsOf(section).filter { it.on }.singleOrNull()?.rows?.singleOrNull()
        return if (only != null && section != HOME_FOR_YOU) SeeAll.Row(only) else SeeAll.Group(section)
    }

    fun hold(title: String, hide: () -> Unit) { held = HeldTitle(title, hide) }

    @Composable
    fun Section(section: String) {
        val hide = { store.show(section, false) }
        val holdable = !editing
        when (section) {
            HOME_TILES -> Tiles(tiles, navigation)
            HOME_RECENTS -> {
                val title = stringResource(Res.string.spottyfly_recently_played)
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ShelfTitle(title, onHold = if (holdable) ({ hold(title, hide) }) else null, onSeeAll = { seeAll = SeeAll.Recents })
                    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(recents, key = { it.key }) { PlayedTile(it) }
                    }
                }
            }
            else -> if (takesRows(section)) {
                val title = sectionName(section)
                val found = entries(section)
                if (editing) Preview(found.take(PREVIEW))
                else Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ShelfTitle(
                        title, marks = marks(section),
                        onHold = if (holdable) ({ hold(title, hide) }) else null,
                        onSeeAll = { seeAll = all(section) },
                    )
                    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(found.take(CATEGORY_ROW)) { entry ->
                            when (entry) {
                                is Entry.Mix -> MixTile(entry.offer)
                                is Entry.Thing -> BrowseTile(entry.thing.item, entry.thing.source)
                            }
                        }
                    }
                }
            } else {
                val category = name(section)
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ShelfTitle(
                        category, onHold = if (holdable) ({ hold(category, hide) }) else null,
                        onSeeAll = { seeAll = SeeAll.Category(category) },
                    )
                    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(categoryItems(category).take(CATEGORY_ROW)) { BrowseTile(it.item, it.source) }
                    }
                }
            }
        }
    }

    Box(Modifier.fillMaxSize().background(MillenniumTheme.colors.background)) {
        val page = seeAll
        val featured = stringResource(Res.string.spottyfly_featured)
        when {
            page != null -> SeeAllPage(
                page, played, offers, ::categoryItems, { section -> feedsOf(section).filter { it.on } }, top,
                onOpen = { seeAll = it },
                onHide = { row ->
                    val key = rowKey(row.source, row.title, row.featured)
                    hold(if (row.featured) featured else row.title) {
                        store.tickRow(key, listOf(if (row.featured) "featured" else row.title), false)
                    }
                },
            ) { seeAll = (page as? SeeAll.Row)?.back }
            editing -> HomeEditor(
                sections = homeSections(layout),
                layout = layout,
                title = { section -> sectionName(section) },
                has = ::has,
                empty = { section -> emptyReason(section, online, categories[name(section).lowercase()], suggestions) },
                content = { Section(it) },
                rows = { section ->
                    if (takesRows(section)) feedsOf(section).map {
                        EditedRow(it.key, it.source, feedName(it, featured), it.usual, it.on)
                    } else null
                },
                marks = ::marks,
                onTick = { row, on ->
                    val titles = feeds.firstOrNull { it.key == row.key }?.rows.orEmpty()
                        .map { if (it.featured) "featured" else it.title }
                    store.tickRow(row.key, titles, on)
                },
                onMove = { row, to -> store.moveRow(row.key, to, row.usual) },
                onRemove = store::removeSection,
                onNewSection = { naming = true },
                onShown = store::show,
                onArranged = store::arrange,
                onAdd = { adding = true },
                onDone = { ui.editingHome = false },
                top = top,
            )
            else -> SpottyFlyPullToRefresh(
                // The tiles come from the library kept on the phone, so the services are asked first.
                rememberSpottyFlyReread { pulls++; sources.load(force = true) },
                Modifier.fillMaxSize(),
                top = top,
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = top + 4.dp, bottom = LocalAppShellBottomInset.current + 16.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    item(key = "profile") {
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            SpottyFlyMenuAvatar()
                            Spacer(Modifier.weight(1f))
                            SpottyFlyAction(stringResource(Res.string.spottyfly_dj), FeatherIcons.Mic, Modifier.padding(end = 8.dp)) {
                                // One tap to get going; once on, the same button shows the DJ.
                                if (!djay.state.value.on) djay.start()
                                dj = true
                            }
                            SpottyFlyAction(stringResource(Res.string.spottyfly_home_edit), FeatherIcons.Edit2) { ui.editingHome = true }
                        }
                    }
                    item(key = "connect") {
                        ConnectStatusBanner(
                            onOpenRemote = { navigation.navigateTo(Routes.RemoteControl) },
                            onOpenJam = { navigation.navigateTo(Routes.Jam) },
                        )
                    }
                    if (!online) item(key = "offline") {
                        if (chosenOffline) SpottyFlyOfflineNotice() else HomeNotice(
                            stringResource(Res.string.spottyfly_offline), stringResource(Res.string.spottyfly_go_to_downloads),
                        ) {
                            libraryState.onTabSelected(LibraryTab.Downloads)
                            navigation.navigateTo(Routes.Library)
                        }
                    }
                    var waiting = online && suggesting && suggestions.loading && rows.isEmpty()
                    homeSections(layout).filter { shows(layout, it) }.forEach { section ->
                        // Where the services' rows will appear.
                        if (waiting && section in HOME_GROUPS) {
                            item(key = "loading") { PlaceholderRow() }
                            waiting = false
                        }
                        if (has(section)) item(key = section) { Section(section) }
                    }
                    // No service, signed out, or nothing to be had: said plainly, with what to do.
                    if (online && suggesting && !suggestions.loading && suggestions.rows?.isEmpty() == true &&
                        (service == null || suggestions.error != null)
                    ) item(key = "error") {
                        SpottyFlyError(suggestions.error.orEmpty(), { sources.load(force = true) })
                    }
                }
            }
        }
        // Keeps the clock and icons readable over whatever is scrolling past.
        Box(Modifier.fillMaxWidth().height(top).background(MillenniumTheme.colors.background.copy(alpha = 0.85f)))
    }

    if (dj) SpottyFlyDjSheet({ dj = false })

    held?.let { what ->
        SpottyFlySheet(what.title, { held = null }) {
            DeviceRow(stringResource(Res.string.spottyfly_home_hide), null) {
                what.hide()
                held = null
            }
            DeviceRow(stringResource(Res.string.spottyfly_home_move), null) {
                ui.editingHome = true
                held = null
            }
        }
    }
    if (adding) AddCategory(layout.categories, sources, online, store::toggleCategory) { adding = false }
    if (naming) NewSection(store::addSection) { naming = false }
}

/** A row's name in Edit Home; several that differ only in how they end go by their start. */
private fun feedName(feed: HomeFeed, featured: String): String {
    val row = feed.rows.first()
    return when {
        row.featured -> featured
        feed.rows.distinctBy { it.title }.size == 1 -> row.title
        else -> row.title.take(feed.key.substringAfter('|').removeSuffix(" *").length) + " …"
    }
}

@Composable
private fun NewSection(onAdd: (String) -> Boolean, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var taken by remember { mutableStateOf(false) }
    SpottyFlySheet(stringResource(Res.string.spottyfly_home_new_section), onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SpottyFlyEntry(
                stringResource(Res.string.spottyfly_home_section_name), name, { name = it; taken = false },
                help = stringResource(if (taken) Res.string.spottyfly_home_section_taken else Res.string.spottyfly_home_section_help),
            )
            SpottyFlyAction(
                stringResource(Res.string.spottyfly_home_add_section), SpottyFlyIcons.Add, Modifier.padding(horizontal = 16.dp),
            ) {
                if (name.isBlank()) return@SpottyFlyAction
                if (onAdd(name)) onDismiss() else taken = true
            }
        }
    }
}

/** A few of a section's things, small: enough to judge it by while editing. */
@Composable
private fun Preview(entries: List<Entry>) {
    LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(entries) { entry ->
            val colors = MillenniumTheme.colors
            val (image, title) = when (entry) {
                is Entry.Mix -> null to entry.offer.title
                is Entry.Thing -> pictureAndName(entry.thing.item)
            }
            val source = when (entry) {
                is Entry.Mix -> entry.offer.source
                is Entry.Thing -> entry.thing.source
            }
            Column(Modifier.width(86.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (entry is Entry.Mix) Box(
                    Modifier.size(86.dp).clip(RoundedCornerShape(4.dp))
                        .background(Brush.linearGradient(listOf(colors.accent.copy(alpha = 0.75f), colors.raised))),
                ) else Cover(image, Modifier.size(86.dp), RoundedCornerShape(4.dp))
                Row {
                    SpottyFlySourceBadge(source, Modifier.padding(top = 1.dp, end = 3.dp), 12.dp)
                    Words(title, 11)
                }
            }
        }
    }
}

@Composable
private fun pictureAndName(item: MetadataBrowseItem): Pair<String?, String> = when (item) {
    is MetadataBrowseItem.Album -> item.data.thumbnails.firstOrNull()?.url to item.data.title
    is MetadataBrowseItem.Playlist -> item.data.thumbnails.firstOrNull()?.url to item.data.title
    is MetadataBrowseItem.Artist -> item.data.thumbnails.firstOrNull()?.url to item.data.name
    is MetadataBrowseItem.Track -> item.data.art() to item.data.title
    is MetadataBrowseItem.User -> item.data.thumbnails.firstOrNull()?.url to (item.data.displayName ?: item.data.username)
}

@Composable
private fun sectionName(section: String): String = when (section) {
    HOME_FEATURED -> stringResource(Res.string.spottyfly_featured)
    HOME_NEW -> stringResource(Res.string.spottyfly_home_new)
    HOME_CHARTS -> stringResource(Res.string.spottyfly_home_charts)
    HOME_MOODS -> stringResource(Res.string.spottyfly_home_moods)
    HOME_RADIO -> stringResource(Res.string.spottyfly_home_radio)
    HOME_OTHER -> stringResource(Res.string.spottyfly_home_other)
    HOME_TILES -> stringResource(Res.string.spottyfly_home_tiles)
    HOME_RECENTS -> stringResource(Res.string.spottyfly_recently_played)
    HOME_FOR_YOU -> stringResource(Res.string.spottyfly_for_you)
    else -> ownName(section) ?: categoryOf(section).orEmpty()
}

@Composable
private fun emptyReason(section: String, online: Boolean, category: HomeRows?, suggestions: HomeRows): String {
    val loading = if (takesRows(section)) suggestions.loading else category?.loading == true
    return stringResource(
        when {
            section == HOME_TILES -> Res.string.spottyfly_home_empty_tiles
            section == HOME_RECENTS -> Res.string.spottyfly_home_empty_recents
            section == HOME_FOR_YOU -> Res.string.spottyfly_home_empty_for_you
            !online -> Res.string.spottyfly_needs_connection
            loading -> Res.string.spottyfly_home_looking
            ownName(section) != null -> Res.string.spottyfly_home_empty_own
            else -> Res.string.spottyfly_home_empty_category
        }
    )
}

@Composable
private fun AddCategory(
    chosen: List<String>, sources: SpottyFlyHomeSources, online: Boolean, onToggle: (String) -> Unit, onDismiss: () -> Unit,
) {
    val names by sources.names.collectAsState()
    LaunchedEffect(online) { if (online) sources.loadNames() }
    SpottyFlySheet(stringResource(Res.string.spottyfly_home_add_category), onDismiss) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Chosen ones are listed even if nothing has them just now, so that they can be taken off.
            val all = (chosen + names).distinctBy { it.lowercase() }
            Words(
                stringResource(
                    when {
                        all.isNotEmpty() -> Res.string.spottyfly_home_category_hint
                        !online -> Res.string.spottyfly_needs_connection
                        else -> Res.string.spottyfly_home_looking
                    }
                ),
                13, color = MillenniumTheme.colors.muted, lines = 3,
            )
            SpottyFlyActions {
                all.forEach { name ->
                    FilterChip(name, chosen.any { it.equals(name, true) }) { onToggle(name) }
                }
            }
        }
    }
}

/** The tiles at the top: Liked Songs, pins, then what is played. */
@Composable
private fun homeTiles(pulls: Int): List<HomeTile> {
    val library: LibraryRepository = koinInject()
    val shelves: SpottyFlyShelves = koinInject()
    val own: SpottyFlyPlaylists = koinInject()
    val arrangement by shelves.state.collectAsState()
    val played by koinInject<SpottyFlyPlayed>().items.collectAsState()
    val made by own.playlists.collectAsState()
    val savedIds by library.savedPlaylistIdsFlow.collectAsState()
    // Kept by the repositories for offline use.
    var saved by remember { mutableStateOf<List<SpottyFlyItem>>(emptyList()) }
    var albums by remember { mutableStateOf<List<SpottyFlyItem>>(emptyList()) }
    suspend fun read(block: suspend () -> List<SpottyFlyItem>): List<SpottyFlyItem> = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Logger.withTag("SpottyFly").d(e) { "No library lists for the tiles" }
        emptyList()
    }
    LaunchedEffect(savedIds, pulls) {
        saved = read {
            library.savedPlaylists()?.items.orEmpty()
                .map { SpottyFlyItem(SpottyFlyItemKind.Playlist, it.id, it.title, it.thumbnails.firstOrNull()?.url.orEmpty()) }
        }
        albums = read {
            library.savedAlbums()?.items.orEmpty()
                .map { SpottyFlyItem(SpottyFlyItemKind.Album, it.id, it.title, it.thumbnails.firstOrNull()?.url.orEmpty()) }
        }
    }
    val liked = stringResource(Res.string.spottyfly_liked_songs)
    val mine = made.map {
        SpottyFlyItem(SpottyFlyItemKind.Playlist, it.id, it.name, it.asPlaylist(own, null).thumbnails.firstOrNull()?.url.orEmpty())
    }
    // Later ones win, so the freshest name and picture come last.
    val known = (arrangement.seen + arrangement.recents + played.mapNotNull { it.item } + albums + saved + mine)
        .filter { it.title.isNotBlank() }.associateBy { it.key }

    fun tile(item: SpottyFlyItem) = HomeTile(item.key, item.title, item.image, item, null)
    fun tile(one: Played) = one.item?.let { known[it.key] ?: it }?.takeIf { it.title.isNotBlank() }?.let(::tile)
        ?: HomeTile(one.key, one.title, one.image, null, one)

    return homeTiles(
        liked = HomeTile("Liked", liked, "", SpottyFlyItem(SpottyFlyItemKind.Liked, "saved_tracks", liked), null),
        pinned = arrangement.pins.mapNotNull { known[it]?.let(::tile) },
        most = mostPlayed(played, Clock.System.now().toEpochMilliseconds()).filter { it.title.isNotBlank() }.map(::tile),
        recent = played.filter { it.title.isNotBlank() }.map(::tile),
        library = (mine + saved).map(::tile),
        key = { it.key },
    )
}

/** True when what was played can be played again with no connection. */
@Composable
private fun onPhone(item: SpottyFlyItem?, one: Played?): Boolean {
    if (!spottyFlyOffline()) return true
    if (item != null) {
        if (item.kind == SpottyFlyItemKind.LocalPlaylist || item.kind == SpottyFlyItemKind.LocalAlbum ||
            item.kind == SpottyFlyItemKind.LocalArtist || isOwnPlaylist(item.id)
        ) return true
        return spottyFlyDownloadedLists().any { it.item.key == item.key }
    }
    val entry = one?.entries?.firstOrNull() ?: return false
    if (one.kind == PlayedKind.Station) return false
    if (entry is QueueEntry.StreamingTrack) return rememberDownloaded(entry.track)
    val episodes: SpottyFlyEpisodes = koinInject()
    return one.entries.filterIsInstance<QueueEntry.LocalTrack>()
        .any { !it.url.startsWith("http") || episodes.playAddress(it.url) != it.url }
}

/** Plays again, or opens, something from "Recently played". */
@Composable
private fun rememberAgain(): (Played) -> Unit {
    val navigation: NavigationCommands = koinInject()
    val queue: AudioPlayerQueue = koinInject()
    val player: AudioPlayerInterface = koinInject()
    val broadcast: SpottyFlyBroadcast = koinInject()
    val episodes: SpottyFlyEpisodes = koinInject()
    val forYou: SpottyFlyForYou = koinInject()
    val history: SpottyFlyHistory = koinInject()
    val suggestions: SpottyFlySuggestions = koinInject()
    val scope = rememberCoroutineScope()
    return remember(queue, player) {
        again@{ one ->
            val item = one.item
            if (item != null) {
                navigation.navigateTo(item.route)
                return@again
            }
            when (one.kind) {
                PlayedKind.Mix -> {
                    val now = Clock.System.now().toEpochMilliseconds()
                    val listened = history.history.value
                    val artist = one.id.substringAfter("like:", "")
                    when {
                        one.id == NOT_HEARD -> forYou.play(one.id, one.title) { notHeardLately(listened, now) }
                        artist.isNotEmpty() -> favouriteArtists(listened, now).firstOrNull { it.artist == artist }?.let { seed ->
                            forYou.play(one.id, one.title) { suggestions.like(seed.songs, 25) }
                        }
                        else -> forYou.state.value.saved.mixes.firstOrNull { it.name == one.id }?.let(forYou::play)
                    }
                    Unit
                }
                PlayedKind.Podcast, PlayedKind.Book -> scope.launch {
                    val origin = broadcast.saved.value.origins.firstOrNull { it.id == one.id }
                    // Saved copies may have come or gone since.
                    val entries = one.entries.filterIsInstance<QueueEntry.LocalTrack>().map {
                        it.copy(url = episodes.playAddress(broadcast.address(it.url)))
                    }
                    if (entries.isEmpty()) return@launch
                    val addresses = entries.map { broadcast.address(it.url) }
                    val latest = broadcast.saved.value.places.firstOrNull { it.url in origin?.urls.orEmpty() }
                    var at = latest?.let { addresses.indexOf(it.url) }?.coerceAtLeast(0) ?: 0
                    var from = 0L
                    if (latest != null && addresses.getOrNull(at) == latest.url) {
                        if (!latest.finished) from = rewound(latest, broadcast.saved.value.listening.rewind)
                        else if (at + 1 < entries.size) at++
                    }
                    origin?.let(broadcast::playing)
                    queue.load(entries, autoPlay = true, startPosition = at)
                    if (from > 0) {
                        // It can't be moved until the player knows how long it is.
                        withTimeoutOrNull(20_000) {
                            player.durationFlow.first { it.inWholeMilliseconds > from && player.playerStateFlow.value == PlayerState.PLAYING }
                            player.seekTo(from.milliseconds)
                        }
                    }
                }.let {}
                else -> scope.launch { if (one.entries.isNotEmpty()) queue.load(one.entries, autoPlay = true) }.let {}
            }
        }
    }
}

private const val NOT_HEARD = "notheard"

/** What "For you" has to offer; nothing means the section doesn't appear. */
@Composable
private fun offers(forYou: SpottyFlyForYou, online: Boolean, pulls: Int): List<Offer> {
    val history by koinInject<SpottyFlyHistory>().history.collectAsState()
    val suggestions: SpottyFlySuggestions = koinInject()
    val files: DownloadedTracks = koinInject()
    val state by forYou.state.collectAsState()
    val service by koinInject<PluginManager>().selectedMetadataPlugin.collectAsState()
    LaunchedEffect(online, pulls) { if (online) forYou.refresh(force = pulls > 0) }
    val now = remember(history, pulls) { Clock.System.now().toEpochMilliseconds() }
    val forgotten = remember(history, now) { notHeardLately(history, now) }
    // With no connection, only the songs that are on the phone.
    val playable by produceState(forgotten, forgotten, online) {
        value = if (online) forgotten else forgotten.filter { files.find(it.id, it) != null }
    }
    val artists = remember(history, now) { favouriteArtists(history, now) }

    @Composable
    fun line(id: String, songs: Int): String = when (id) {
        state.starting -> stringResource(Res.string.spottyfly_for_you_finding)
        state.empty -> stringResource(Res.string.spottyfly_for_you_none_found)
        else -> if (songs > 0) pluralStringResource(Res.plurals.spottyfly_for_you_songs, songs, songs) else ""
    }

    val offers = mutableListOf<Offer>()
    if (playable.isNotEmpty()) {
        val title = stringResource(Res.string.spottyfly_mix_not_heard)
        offers += Offer(NOT_HEARD, title, line(NOT_HEARD, playable.size), OWN_SOURCE_ID) { forYou.play(NOT_HEARD, title) { playable } }
    }
    if (online && service != null) artists.forEach { seed ->
        val id = "like:${seed.artist}"
        val title = stringResource(Res.string.spottyfly_mix_more_like, seed.artist)
        offers += Offer(id, title, line(id, 0), OWN_SOURCE_ID) { forYou.play(id, title) { suggestions.like(seed.songs, 25) } }
    }
    if (online && state.saved.listener != null) state.saved.mixes.forEach { mix ->
        offers += Offer(mix.name, mix.name, line(mix.name, mix.songs.size), BRAINZ_ID) { forYou.play(mix) }
    }
    return offers
}

@Composable
private fun MixTile(offer: Offer) {
    val colors = MillenniumTheme.colors
    Column(Modifier.width(148.dp).clickable(onClick = offer.play), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier.size(148.dp).clip(RoundedCornerShape(4.dp))
                .background(Brush.linearGradient(listOf(colors.accent.copy(alpha = 0.75f), colors.raised)))
                .padding(12.dp),
            contentAlignment = Alignment.BottomStart,
        ) {
            Words(offer.title, 20, weight = FontWeight.ExtraBold, lines = 3)
        }
        Row {
            SpottyFlySourceBadge(offer.source, Modifier.padding(top = 2.dp, end = 4.dp), 12.dp)
            Words(offer.line, 12, color = colors.muted, lines = 2)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PlayedTile(one: Played, size: Int = 112) {
    val ui = LocalSpottyFly.current
    val again = rememberAgain()
    val item = one.item
    val liked = stringResource(Res.string.spottyfly_liked_songs)
    val title = if (one.kind == PlayedKind.Liked) liked else one.title
    val line = when (one.kind) {
        PlayedKind.Playlist, PlayedKind.LocalPlaylist -> stringResource(Res.string.spottyfly_type_playlist)
        PlayedKind.Album, PlayedKind.LocalAlbum -> stringResource(Res.string.spottyfly_type_album)
        PlayedKind.Artist, PlayedKind.LocalArtist -> stringResource(Res.string.spottyfly_type_artist)
        PlayedKind.Station -> stringResource(Res.string.spottyfly_type_station)
        PlayedKind.Podcast -> stringResource(Res.string.spottyfly_type_podcast)
        PlayedKind.Book -> stringResource(Res.string.spottyfly_type_book)
        PlayedKind.Mix -> stringResource(Res.string.spottyfly_type_mix)
        PlayedKind.Song -> one.by
        PlayedKind.Liked -> ""
    }
    Column(
        Modifier.width(size.dp).spottyFlyDimmed(!onPhone(item, one)).combinedClickable(
            onClick = { again(one) },
            onLongClick = { if (item != null) ui?.menuItem = item },
        ),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (one.kind == PlayedKind.Liked) LikedCover(Modifier.size(size.dp))
        else Cover(one.image, Modifier.size(size.dp))
        Row {
            if (item != null) SpottyFlyItemBadge(item, Modifier.padding(top = 2.dp, end = 4.dp))
            Words(title, 12, weight = FontWeight.Bold, lines = 2)
        }
        if (line.isNotBlank()) Words(line, 11, color = MillenniumTheme.colors.muted)
    }
}

/** The two-column grid at the top. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Tiles(tiles: List<HomeTile>, navigation: NavigationCommands) {
    val ui = LocalSpottyFly.current
    val again = rememberAgain()
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        tiles.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { tile ->
                    key(tile.key) {
                        val item = tile.item
                        Row(
                            Modifier.weight(1f).height(56.dp).spottyFlyDimmed(!onPhone(item, tile.played))
                                .clip(RoundedCornerShape(4.dp)).background(MillenniumTheme.colors.raised).combinedClickable(
                                    onClick = { if (item != null) navigation.navigateTo(item.route) else tile.played?.let(again) },
                                    onLongClick = { if (item != null) ui?.menuItem = item },
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (item?.kind == SpottyFlyItemKind.Liked) LikedCover(Modifier.size(56.dp), 0)
                            else Cover(tile.image, Modifier.size(56.dp), RoundedCornerShape(0.dp))
                            Words(tile.title, 12, Modifier.weight(1f).padding(horizontal = 8.dp), FontWeight.Bold, lines = 2)
                            item?.let { SpottyFlyItemBadge(it, Modifier.padding(end = 6.dp)) }
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** Everything behind one row, two across. */
@Composable
private fun SeeAllPage(
    what: SeeAll,
    played: List<Played>,
    offers: List<Offer>,
    category: (String) -> List<HomeItem>,
    feeds: (String) -> List<HomeFeed>,
    top: androidx.compose.ui.unit.Dp,
    onOpen: (SeeAll) -> Unit,
    onHide: (HomeRow) -> Unit,
    onBack: () -> Unit,
) {
    val sources: SpottyFlyHomeSources = koinInject()
    // A service's row can have more behind it, a page at a time.
    val featured = stringResource(Res.string.spottyfly_featured)
    var more by remember(what) { mutableStateOf<List<MetadataBrowseItem>?>(null) }
    var next by remember(what) { mutableStateOf<PaginationStrategy?>(null) }
    var asked by remember(what) { mutableStateOf(0) }
    var asking by remember(what) { mutableStateOf(false) }
    if (what is SeeAll.Row) LaunchedEffect(what, asked) {
        asking = true
        sources.rest(what.row, next)?.let { (items, after) ->
            if (items.isNotEmpty()) more = (more.orEmpty() + items).distinctBy { it.browseId }
            next = after
        }
        asking = false
    }
    val title = when (what) {
        SeeAll.Recents -> stringResource(Res.string.spottyfly_recently_played)
        is SeeAll.Group -> sectionName(what.section)
        is SeeAll.Category -> what.name
        is SeeAll.Row -> if (what.row.featured) stringResource(Res.string.spottyfly_featured) else what.row.title
    }
    val count = when (what) {
        SeeAll.Recents -> played.size
        is SeeAll.Group -> if (what.section == HOME_FOR_YOU) offers.size else 0
        else -> 0
    }
    val items = when (what) {
        is SeeAll.Category -> category(what.name)
        is SeeAll.Row -> (more ?: what.row.items).map { HomeItem(what.row.source, it) }
        else -> emptyList()
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = top + 4.dp, bottom = LocalAppShellBottomInset.current + 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(key = "title") { SpottyFlyTopBar(title, onBack = onBack) }
        val total = if (items.isEmpty()) count else items.size
        items((total + 1) / 2) { line ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                for (at in line * 2 until line * 2 + 2) {
                    Box(Modifier.width(148.dp)) {
                        if (at < total) when (what) {
                            SeeAll.Recents -> PlayedTile(played[at], 148)
                            is SeeAll.Group -> MixTile(offers[at])
                            else -> BrowseTile(items[at].item, items[at].source)
                        }
                    }
                }
            }
        }
        // Each of the section's rows under its own name, so that it is clear where things came from.
        if (what is SeeAll.Group) items(feeds(what.section).flatMap { it.rows }) { row ->
            Shelf(
                if (row.featured) featured else row.title, row.items, row.source,
                onHold = { onHide(row) }, onSeeAll = { onOpen(SeeAll.Row(row, what)) },
            )
        }
        if (what is SeeAll.Row) {
            if (asking) item(key = "asking") { PlaceholderRow() }
            else if (next != null) item(key = "more") {
                SpottyFlyAction(
                    stringResource(Res.string.spottyfly_pod_load_more), SpottyFlyIcons.Add, Modifier.padding(horizontal = 16.dp),
                ) { asked++ }
            }
        }
    }
}

@Composable
internal fun HomeNotice(message: String, action: String, onClick: () -> Unit) {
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

/** A row's title: its source's mark where it has one, and "See all". Held, it offers to hide or move the row. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ShelfTitle(
    title: String,
    source: String = "",
    onHold: (() -> Unit)? = null,
    onSeeAll: (() -> Unit)? = null,
    /** The services feeding a combined section, shown after its name. */
    marks: List<String> = emptyList(),
) {
    Row(
        Modifier.fillMaxWidth().combinedClickable(onClick = {}, onLongClick = onHold, indication = null, interactionSource = null)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (source.isNotEmpty()) SpottyFlySourceBadge(source, Modifier.padding(end = 6.dp), 16.dp)
        Words(title, 18, Modifier.weight(1f), FontWeight.ExtraBold)
        marks.forEach { SpottyFlySourceBadge(it, Modifier.padding(start = 3.dp), 16.dp) }
        if (onSeeAll != null) Words(
            stringResource(Res.string.spottyfly_see_all), 13,
            Modifier.clickable(onClick = onSeeAll).padding(start = 12.dp, top = 8.dp, bottom = 8.dp),
            color = MillenniumTheme.colors.accent, weight = FontWeight.Bold,
        )
    }
}

/** A titled row of square covers. */
@Composable
internal fun Shelf(
    title: String,
    items: List<MetadataBrowseItem>,
    source: String = "",
    onHold: (() -> Unit)? = null,
    onSeeAll: (() -> Unit)? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ShelfTitle(title, source, onHold, onSeeAll)
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(items) { item -> BrowseTile(item, source) }
        }
    }
}

/** One thing from a service: opened, or for a song, played. */
@Composable
internal fun BrowseTile(item: MetadataBrowseItem, from: String = "") {
    val navigation: NavigationCommands = koinInject()
    val queue: AudioPlayerQueue = koinInject()
    val scope = rememberCoroutineScope()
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
                        item.data.art(), item.data.title,
                        item.data.artists.joinToString { it.name },
                        // The service that sent it, where known; a song in a list is otherwise taken as the one browsed's.
                        source = from.ifEmpty { songSource(item.data) },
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
internal fun PlaceholderRow() {
    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        repeat(2) { Box(Modifier.size(148.dp).clip(RoundedCornerShape(4.dp)).background(MillenniumTheme.colors.raised)) }
    }
}
