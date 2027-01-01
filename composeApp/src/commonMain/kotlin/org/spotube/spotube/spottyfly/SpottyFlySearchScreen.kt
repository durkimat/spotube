/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.millennium.composables.MillenniumTextField
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.plugin_interfaces.plugin_apis.metadata.search.MetadataSearchResult
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.ui.theming.AppIcon
import org.spotube.spotube.modules.plugin.PluginManager
import org.spotube.spotube.modules.search.SearchScreenViewModel
import org.spotube.spotube.modules.search.matching
import org.spotube.spotube.modules.shell.LocalAppShellBottomInset
import org.spotube.spotube.resources.iconsax.Iconsax
import org.spotube.spotube.resources.iconsax.InconsaxClock
import spotube.composeapp.generated.resources.*

private enum class Filter(val label: StringResource) {
    All(Res.string.spottyfly_search_all),
    Tracks(Res.string.spottyfly_search_tracks),
    Artists(Res.string.spottyfly_search_artists),
    Albums(Res.string.spottyfly_search_albums),
    Playlists(Res.string.spottyfly_search_playlists),
    Radio(Res.string.spottyfly_search_radio),
    Podcasts(Res.string.spottyfly_broadcast_podcasts),
    Books(Res.string.spottyfly_broadcast_books),
}

/** How many of each kind "All" shows before "See all". */
private const val FEW = 3
private const val RECENT_SHOWN = 6

private data class OpenedShow(val show: Show, val downloaded: Boolean = false)

/** The listener's own list: made here, or downloaded. */
private class OwnList(val item: SpottyFlyItem, val about: String)

/** Everything found under the words typed that is the listener's own. */
private class Yours(val lists: List<OwnList>, val songs: List<Pair<MetadataTrack, String>>) {
    val size get() = lists.size + songs.size
}

/**
 * The one search over everything: songs, artists, albums, playlists, stations, podcasts and audiobooks. Its
 * rows are those of Library and Radio, whose own searches stay as narrower ones.
 */
@Composable
internal fun SpottyFlySearchScreen(viewModel: SearchScreenViewModel, actions: SpottyFlySongActions) {
    val searcher: SpottyFlySearcher = koinInject()
    val broadcast: SpottyFlyBroadcast = koinInject()
    val request: SpottyFlyHistoryRequest = koinInject()
    val field = rememberTextFieldState()
    var term by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(Filter.All) }
    var openShow by remember { mutableStateOf<OpenedShow?>(null) }
    var openBook by remember { mutableStateOf<Book?>(null) }
    val focus = LocalFocusManager.current

    LaunchedEffect(field) {
        snapshotFlow { field.text.toString().trim() }.distinctUntilChanged().collectLatest {
            // Not on every letter.
            if (it.isNotEmpty() && it != term) delay(600)
            term = it
        }
    }
    // The radio's station words, or a local search's, asked for here.
    val words by request.search.collectAsState()
    LaunchedEffect(words) {
        words?.let {
            field.setTextAndPlaceCursorAtEnd(it)
            filter = Filter.All
            openShow = null
            openBook = null
            request.search.value = null
        }
    }
    LaunchedEffect(term) {
        if (term.length >= 2) {
            delay(2000)
            viewModel.rememberSearch(term)
        }
    }

    val offline = spottyFlyOffline()
    val catalogue by koinInject<PluginManager>().selectedMetadataPlugin.collectAsState()
    val selected = catalogue?.pluginId.orEmpty()
    LaunchedEffect(term, offline, selected) { searcher.search(term, online = !offline, via = selected) }
    val music by searcher.found.collectAsState()
    var attempt by remember { mutableIntStateOf(0) }

    var stations by remember { mutableStateOf<Answer<Station>>(Answer.Got(emptyList())) }
    LaunchedEffect(term, offline, attempt) {
        if (term.length < 2 || offline) {
            stations = Answer.Got(emptyList())
            return@LaunchedEffect
        }
        stations = Answer.Asking
        delay(600)
        stations = answer(broadcast.stations(name = term))
    }
    val shelf: SpottyFlyAudiobookshelf = koinInject()
    val shelfAccount by shelf.account.collectAsState()
    var books by remember { mutableStateOf<Answer<Book>>(Answer.Got(emptyList())) }
    LaunchedEffect(term, offline, attempt, shelfAccount.signedIn) {
        if (term.length < 3 || offline) {
            books = Answer.Got(emptyList())
            return@LaunchedEffect
        }
        books = Answer.Asking
        delay(900)
        val mine = if (shelfAccount.signedIn) {
            shelf.books()?.filter { nameHas("${it.title} ${it.author}", term) }.orEmpty()
        } else emptyList()
        val free = broadcast.books(term)
        books = if (free == null && mine.isEmpty()) Answer.Failed else Answer.Got(mine + free.orEmpty())
    }
    val podcasts = rememberPodcastSearch(term, onOpen = { openShow = OpenedShow(it) }, online = !offline)
    val stationRows = stationTiles((stations as? Answer.Got)?.items.orEmpty(), broadcast)

    val own = yours(term)
    val keptBooks = koinInject<SpottyFlyEpisodes>().kept.collectAsState().value.filter { it.origin.book }
    val downloadedBooks = remember(term, keptBooks) {
        if (term.length < 3) emptyList() else keptBooks.map { it.origin }.distinctBy { it.id }
            .filter { nameHas("${it.title} ${it.by}", term) }
    }
    val bookList = if (offline) downloadedBooks.map { Book(it.id, it.title, it.by, "", it.art) }
    else (books as? Answer.Got)?.items.orEmpty()
    fun bookTiles(list: List<Book>) = list.map { book ->
        Tile(
            book.title, listOf(book.author, book.length).filter { it.isNotEmpty() }.joinToString("  •  "), book.art,
            source = bookSource(book.id),
        ) { openBook = book }
    }

    SpottyFlyBack(openShow != null) { openShow = null }
    SpottyFlyBack(openBook != null) { openBook = null }
    val show = openShow
    val book = openBook

    Column(Modifier.fillMaxSize().background(MillenniumTheme.colors.background)) {
        if (show != null) {
            ShowWithSearch(show) { openShow = null }
            return@Column
        }
        if (book != null) {
            SpottyFlyBookPage(book, downloaded = offline, wanted = null, used = {}, onBack = { openBook = null })
            return@Column
        }
        SpottyFlyTopBar(stringResource(Res.string.spottyfly_tab_search))
        ClearableField(field, Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { fieldModifier ->
            MillenniumTextField(
                state = field,
                placeholder = stringResource(Res.string.spottyfly_search_hint),
                modifier = fieldModifier,
                contentPadding = ClearableFieldPadding,
            )
        }
        // Gone as soon as the box is emptied, without waiting for the typing to settle.
        if (field.text.isBlank() || term.isEmpty()) {
            if (offline) {
                // With no connection there is nothing to browse, so what has been downloaded is listed.
                SpottyFlyOfflineNotice(Modifier.padding(vertical = 8.dp))
                Box(Modifier.weight(1f)) { Downloaded() }
            } else Recent(viewModel, field) { browse -> SpottyFlyBrowse(Modifier.fillMaxSize(), browse) }
            return@Column
        }
        val chips = rememberLazyListState()
        LaunchedEffect(filter) { chips.animateScrollToItem((filter.ordinal - 1).coerceAtLeast(0)) }
        SpottyFlyTabs(state = chips) {
            items(Filter.entries) { one ->
                FilterChip(stringResource(one.label), filter == one) {
                    focus.clearFocus()
                    filter = one
                }
            }
        }
        key(term, filter) {
            val list = rememberLazyListState()
            var allYours by remember { mutableStateOf(false) }
            val settled = !music.asking
            // Chosen once everyone has answered, so that it doesn't change under a finger.
            val best = remember(term, settled, music.hits.isEmpty()) { if (settled) bestMatch(term, music.hits) else null }
            SpottyFlyPagePull(
                {
                    searcher.search(term, online = !offline, via = selected, force = true)
                    attempt++
                    podcasts.retry()
                },
                Modifier.fillMaxSize(),
            ) {
                LazyColumn(
                    Modifier.fillMaxSize(), state = list,
                    contentPadding = PaddingValues(bottom = LocalAppShellBottomInset.current + 24.dp),
                ) {
                    // Holds the list at its top, so that what arrives above the first row is seen.
                    item(key = "top") { Spacer(Modifier.height(1.dp)) }
                    if (offline) item(key = "offline") { Note(stringResource(Res.string.spottyfly_search_offline)) }
                    else if (music.error != null) item(key = "missed") { Note(stringResource(Res.string.spottyfly_search_missed)) }
                    fun tracks(hits: List<Hit>) = items(hits, key = { "song:${(it.result as MetadataSearchResult.Track).data.id}" }) {
                        SongRow((it.result as MetadataSearchResult.Track).data, actions, source = it.source, also = it.also)
                    }
                    fun others(hits: List<Hit>) = items(hits, key = { rowKey(it) }) { ResultRow(it, actions, selected) }
                    // What is the listener's own isn't listed a second time below.
                    val ownSongs = own.songs.mapTo(HashSet()) { it.first.id }
                    val ownLists = own.lists.mapTo(HashSet()) { it.item.id }
                    fun found(kind: MusicKind) = music.of(kind).filterNot {
                        when (val r = it.result) {
                            is MetadataSearchResult.Track -> r.data.id in ownSongs
                            is MetadataSearchResult.Album -> r.data.id in ownLists
                            is MetadataSearchResult.Playlist -> r.data.id in ownLists
                            else -> false
                        }
                    }
                    fun ownRows(lists: List<OwnList>) = items(lists, key = { "own:${it.item.id}" }) {
                        ShelfRow(it.item, it.about, RoundedCornerShape(4.dp), actions)
                    }
                    fun ownTracks(songs: List<Pair<MetadataTrack, String>>) = items(songs, key = { "own:${it.first.id}" }) {
                        SongRow(it.first, actions, about = it.second)
                    }
                    fun nothing(empty: Boolean) {
                        if (empty) item(key = "none") {
                            Note(stringResource(if (music.asking) Res.string.spottyfly_searching else Res.string.search_no_results))
                        }
                    }
                    fun paged(kind: MusicKind) {
                        if (kind in music.more) item(key = "more") {
                            LaunchedEffect(music.of(kind).size, kind in music.fetching) { searcher.more(kind) }
                            if (kind in music.fetching) Note(stringResource(Res.string.spottyfly_searching))
                        }
                    }
                    when (filter) {
                        Filter.All -> {
                            fun heading(text: StringResource, to: Filter) = item(key = "head:$to") { Heading(stringResource(text)) { filter = to } }
                            val top = best
                            if (top != null) {
                                item(key = "best head") { SpottyFlySectionTitle(stringResource(Res.string.spottyfly_search_best)) }
                                item(key = "best") {
                                    Box(
                                        Modifier.padding(horizontal = 8.dp).clip(RoundedCornerShape(12.dp))
                                            .background(MillenniumTheme.colors.raised).padding(vertical = 4.dp),
                                    ) {
                                        val result = top.result
                                        if (result is MetadataSearchResult.Track) {
                                            SongRow(result.data, actions, source = top.source, also = top.also)
                                        } else ResultRow(top, actions, selected)
                                    }
                                }
                            }
                            // A few from each in turn, or the quickest service would fill every place.
                            fun few(kind: MusicKind) =
                                inTurn(found(kind).filter { it !== top }.groupBy { it.source }.values.toList()).take(FEW)
                            if (own.size > 0) {
                                item(key = "yours") {
                                    Heading(
                                        stringResource(Res.string.spottyfly_search_yours),
                                        if (own.size > FEW && !allYours) ({ allYours = true }) else null,
                                    )
                                }
                                val lists = if (allYours) own.lists else own.lists.take(FEW - own.songs.size.coerceAtMost(1))
                                ownRows(lists)
                                ownTracks(if (allYours) own.songs else own.songs.take(FEW - lists.size))
                            }
                            if (music.asking) item(key = "asking") { Note(stringResource(Res.string.spottyfly_searching)) }
                            else {
                                few(MusicKind.Tracks).takeIf { it.isNotEmpty() }?.let { heading(Res.string.spottyfly_search_tracks, Filter.Tracks); tracks(it) }
                                few(MusicKind.Artists).filter { nameHas(it.result.name, term) }.takeIf { it.isNotEmpty() }
                                    ?.let { heading(Res.string.spottyfly_search_artists, Filter.Artists); others(it) }
                                few(MusicKind.Albums).takeIf { it.isNotEmpty() }?.let { heading(Res.string.spottyfly_search_albums, Filter.Albums); others(it) }
                                few(MusicKind.Playlists).takeIf { it.isNotEmpty() }?.let { heading(Res.string.spottyfly_search_playlists, Filter.Playlists); others(it) }
                                // These come below the music, so that they never push it down.
                                if (stationRows.isNotEmpty()) {
                                    heading(Res.string.spottyfly_search_radio, Filter.Radio)
                                    covers(stationRows.take(FEW), grid = false)
                                }
                                if (podcasts.found.isNotEmpty()) {
                                    heading(Res.string.spottyfly_broadcast_podcasts, Filter.Podcasts)
                                    showRows(podcasts, podcasts.found.take(FEW))
                                } else if (podcasts.episodes.isNotEmpty()) {
                                    heading(Res.string.spottyfly_broadcast_podcasts, Filter.Podcasts)
                                    covers(podcasts.episodes.take(FEW).map { find ->
                                        Tile(find.episode.title, find.show.title, find.show.art) { podcasts.play(find) }
                                    }, grid = false)
                                }
                                if (bookList.isNotEmpty()) {
                                    heading(Res.string.spottyfly_broadcast_books, Filter.Books)
                                    covers(bookTiles(bookList.take(FEW)), grid = false)
                                }
                                nothing(
                                    best == null && own.size == 0 && music.hits.isEmpty() && stationRows.isEmpty() &&
                                        podcasts.found.isEmpty() && podcasts.episodes.isEmpty() && bookList.isEmpty()
                                )
                            }
                        }
                        Filter.Tracks -> {
                            ownTracks(own.songs)
                            val hits = found(MusicKind.Tracks)
                            tracks(hits)
                            nothing(hits.isEmpty() && own.songs.isEmpty())
                            paged(MusicKind.Tracks)
                        }
                        Filter.Artists -> {
                            val hits = found(MusicKind.Artists)
                            others(hits)
                            // With no connection, the artists of what is here.
                            val here = if (!offline) emptyList() else own.songs.flatMap { it.first.artists }
                                .distinctBy { it.id }.filter { nameHas(it.name, term) }
                            items(here, key = { "here:${it.id}" }) {
                                ShelfRow(
                                    SpottyFlyItem(SpottyFlyItemKind.Artist, it.id, it.name, it.thumbnails.firstOrNull()?.url.orEmpty()),
                                    stringResource(Res.string.spottyfly_kind_artist), CircleShape, actions,
                                )
                            }
                            nothing(hits.isEmpty() && here.isEmpty())
                            paged(MusicKind.Artists)
                        }
                        Filter.Albums, Filter.Playlists -> {
                            val albums = filter == Filter.Albums
                            val mine = own.lists.filter { (it.item.kind == SpottyFlyItemKind.Album) == albums }
                            ownRows(mine)
                            val kind = if (albums) MusicKind.Albums else MusicKind.Playlists
                            val hits = found(kind)
                            others(hits)
                            nothing(hits.isEmpty() && mine.isEmpty())
                            paged(kind)
                        }
                        Filter.Radio -> {
                            if (!offline) status(stations, stringNone = Res.string.spottyfly_broadcast_none) { attempt++ }
                            covers(stationRows, grid = false)
                        }
                        Filter.Podcasts -> if (term.length >= 3) podcastResults(podcasts) else nothing(true)
                        Filter.Books -> {
                            if (!offline) status(books, stringNone = Res.string.spottyfly_broadcast_none) { attempt++ }
                            covers(bookTiles(bookList), grid = false)
                        }
                    }
                }
            }
        }
    }
    PodcastSearchSheets(podcasts)
}

private fun rowKey(hit: Hit): String = when (val r = hit.result) {
    is MetadataSearchResult.Artist -> "artist:${r.data.id}"
    is MetadataSearchResult.Album -> "album:${r.data.id}"
    is MetadataSearchResult.Playlist -> "playlist:${r.data.id}"
    is MetadataSearchResult.Track -> "song:${r.data.id}"
    is MetadataSearchResult.User -> "user:${r.data.id}"
}

/** An artist, album or playlist that was found. */
@Composable
private fun ResultRow(hit: Hit, actions: SpottyFlySongActions, selected: String) {
    fun about(kind: String, by: String) = listOf(kind, by).filter { it.isNotBlank() }.joinToString(" • ")
    when (val r = hit.result) {
        is MetadataSearchResult.Artist -> ShelfRow(
            SpottyFlyItem(SpottyFlyItemKind.Artist, r.data.id, r.data.name, r.data.thumbnails.firstOrNull()?.url.orEmpty()),
            stringResource(Res.string.spottyfly_kind_artist), CircleShape, actions, hit.also,
        )
        is MetadataSearchResult.Album -> ShelfRow(
            SpottyFlyItem(SpottyFlyItemKind.Album, r.data.id, r.data.title, r.data.thumbnails.firstOrNull()?.url.orEmpty()),
            about(stringResource(Res.string.spottyfly_kind_album), r.data.artists.joinToString { it.name }),
            RoundedCornerShape(4.dp), actions, hit.also,
        )
        is MetadataSearchResult.Playlist -> ShelfRow(
            SpottyFlyItem(SpottyFlyItemKind.Playlist, r.data.id, r.data.title, r.data.thumbnails.firstOrNull()?.url.orEmpty()),
            about(
                stringResource(Res.string.spottyfly_kind_playlist),
                r.data.owner?.displayName ?: r.data.owner?.username.orEmpty(),
            ),
            RoundedCornerShape(4.dp), actions, hit.also,
        )
        else -> Unit
    }
}

@Composable
private fun yours(
    term: String,
    playlists: SpottyFlyPlaylists = koinInject(),
    downloader: SpottyFlyDownloader = koinInject(),
    favourites: SpottyFlyFavourites = koinInject(),
    downloads: SpottyFlyDownloadIndex = koinInject(),
): Yours {
    val made by playlists.playlists.collectAsState()
    val marked by downloader.lists.collectAsState()
    val liked by favourites.tracks.collectAsState()
    val kept by downloads.tracks.collectAsState()
    if (term.isEmpty()) return Yours(emptyList(), emptyList())
    val playlist = stringResource(Res.string.spottyfly_kind_playlist)
    val album = stringResource(Res.string.spottyfly_kind_album)
    val song = stringResource(Res.string.spottyfly_kind_song)
    val local = stringResource(Res.string.spottyfly_search_local, playlist)
    val downloadedPlaylist = stringResource(Res.string.spottyfly_search_downloaded, playlist)
    val downloadedAlbum = stringResource(Res.string.spottyfly_search_downloaded, album)
    val downloadedSong = stringResource(Res.string.spottyfly_search_downloaded, song)
    val likedSong = stringResource(Res.string.spottyfly_search_liked, song)
    return remember(term, made, marked, liked, kept) {
        val own = made.filter { nameHas(it.name, term) }.map {
            val image = playlists.picturePath(it) ?: it.songs.firstOrNull()?.track?.album?.thumbnails?.firstOrNull()?.url
            OwnList(SpottyFlyItem(SpottyFlyItemKind.Playlist, it.id, it.name, image.orEmpty()), local)
        }
        val downloaded = marked.filter {
            it.list.kind != SpottyFlyListKind.LikedSongs && nameHas(it.title, term) && made.none { mine -> mine.id == it.list.id }
        }.map {
            val isAlbum = it.list.kind == SpottyFlyListKind.Album
            OwnList(
                SpottyFlyItem(if (isAlbum) SpottyFlyItemKind.Album else SpottyFlyItemKind.Playlist, it.list.id, it.title, it.image),
                if (isAlbum) downloadedAlbum else downloadedPlaylist,
            )
        }
        val here = kept.mapTo(HashSet()) { it.id }
        val songs = matching(kept + liked, term).map { it to if (it.id in here) downloadedSong else likedSong }
        Yours(own + downloaded, songs)
    }
}

/** A heading, with "See all" where there is more. */
@Composable
private fun Heading(title: String, onSeeAll: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        SpottyFlySectionTitle(title, Modifier.weight(1f))
        if (onSeeAll != null) Words(
            stringResource(Res.string.spottyfly_see_all), 13,
            Modifier.clickable(onClick = onSeeAll).padding(start = 12.dp, top = 8.dp, bottom = 4.dp),
            color = MillenniumTheme.colors.accent, weight = FontWeight.Bold,
        )
    }
}

/** The recent searches, above the categories, while the box is empty. */
@Composable
private fun Recent(viewModel: SearchScreenViewModel, field: TextFieldState, below: @Composable (LazyListScope.() -> Unit) -> Unit) {
    val state by viewModel.state.collectAsState()
    val focus = LocalFocusManager.current
    val recent = state.recentSearches.take(RECENT_SHOWN)
    below {
        if (recent.isNotEmpty()) {
            item(key = "recent") {
                Row(Modifier.fillMaxWidth().padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    SpottyFlySectionTitle(stringResource(Res.string.spottyfly_search_recent), Modifier.weight(1f))
                    Words(
                        stringResource(Res.string.spottyfly_search_clear), 13,
                        Modifier.clickable { viewModel.clearAllRecentSearches() }.padding(8.dp),
                        color = MillenniumTheme.colors.accent, weight = FontWeight.Bold,
                    )
                }
                Column {
                    recent.forEach { words ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                focus.clearFocus()
                                field.setTextAndPlaceCursorAtEnd(words)
                            }.padding(start = 16.dp, end = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AppIcon(Iconsax.InconsaxClock, null, Modifier.size(18.dp), tint = MillenniumTheme.colors.muted)
                            Words(words, 15, Modifier.weight(1f).padding(horizontal = 12.dp))
                            RoundButton(
                                SpottyFlyIcons.Close, stringResource(Res.string.spottyfly_search_forget),
                                iconSize = 16.dp, tint = MillenniumTheme.colors.muted,
                            ) { viewModel.removeRecentSearch(words) }
                        }
                    }
                }
            }
        }
    }
}

/** A podcast opened from here, with the same search through its episodes as on Radio. */
@Composable
private fun ShowWithSearch(open: OpenedShow, onBack: () -> Unit) {
    val field = key(open.show.feed) { rememberTextFieldState() }
    var searching by remember(open.show.feed) { mutableStateOf(false) }
    var term by remember(field) { mutableStateOf("") }
    LaunchedEffect(field) { snapshotFlow { field.text.toString().trim() }.distinctUntilChanged().collect { term = it } }
    SpottyFlyTopBar(stringResource(Res.string.spottyfly_tab_search)) {
        if (searching) RoundButton(SpottyFlyIcons.Close, stringResource(Res.string.spottyfly_close)) {
            field.clearText()
            searching = false
        } else RoundButton(SpottyFlyIcons.Find, stringResource(Res.string.spottyfly_find)) { searching = true }
    }
    if (searching) ClearableField(field, Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { fieldModifier ->
        MillenniumTextField(
            state = field,
            placeholder = stringResource(Res.string.spottyfly_pod_search_episodes),
            modifier = fieldModifier,
            contentPadding = ClearableFieldPadding,
        )
    }
    SpottyFlyShowPage(open.show, open.downloaded, term, wanted = null, used = {}, onBack = onBack)
}
