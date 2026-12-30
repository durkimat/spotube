/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.spotube.core.navigation.NavigationCommands
import org.spotube.spotube.core.navigation.Routes
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import spotube.composeapp.generated.resources.spottyfly_broadcast_continue
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import org.spotube.spotube.core.audioplayer.PlayerState
import org.spotube.spotube.core.audioplayer.AudioPlayerInterface
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.millennium.composables.MillenniumTextField
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.spotube.core.audioplayer.AudioPlayerQueue
import org.spotube.spotube.core.audioplayer.QueueEntry
import org.spotube.spotube.modules.shell.LocalAppShellBottomInset
import spotube.composeapp.generated.resources.*

/** The "album" of a live station, by which the player knows there is no length. */
internal const val LIVE_RADIO = "Live radio"

private enum class Tab { Radio, Podcasts, Books }

/** The pages within podcasts and audiobooks; books have no Following. */
private enum class Section { Following, Continue, Downloaded, Discover }

/** The podcast being looked at: all of it, or what of it is on the phone. */
private data class OpenShow(val show: Show, val downloaded: Boolean)

/** What a directory has answered so far: still asking, unreachable, or a list. */
internal sealed interface Answer<out T> {
    data object Asking : Answer<Nothing>
    data object Failed : Answer<Nothing>
    data class Got<T>(val items: List<T>) : Answer<T>
}

private fun <T> answer(items: List<T>?): Answer<T> = if (items == null) Answer.Failed else Answer.Got(items)

private val genres = listOf("pop", "rock", "dance", "classical", "jazz", "country", "70s", "80s", "90s", "chillout", "news", "talk", "sport")

/** Live radio, podcasts and public-domain audiobooks. */
@Composable
internal fun SpottyFlyBroadcastScreen() {
    var tab by rememberSaveable { mutableStateOf(Tab.Radio) }
    // Each of the three has its own search, opened from the top row as Library's is.
    // The text lasts only as long as the box is open: kept any longer, it would go on filtering unseen.
    val field = key(tab) { remember { TextFieldState() } }
    var searching by remember(tab) { mutableStateOf(false) }
    // With a podcast open, the same search looks through its episodes instead.
    var openShow by remember { mutableStateOf<OpenShow?>(null) }
    val within = key(openShow?.show?.feed) { remember { TextFieldState() } }
    var searchingWithin by remember(openShow?.show?.feed) { mutableStateOf(false) }
    val inShow = tab == Tab.Podcasts && openShow != null
    val shownSearching = if (inShow) searchingWithin else searching
    val shownField = if (inShow) within else field
    val prefs: SpottyFlyPrefs = koinInject()
    val grid by prefs.libraryGrid.collectAsState()
    fun setSearching(on: Boolean) = if (inShow) searchingWithin = on else searching = on
    Column(Modifier.fillMaxSize().background(MillenniumTheme.colors.background).statusBarsPadding()) {
        SpottyFlyTopBar(stringResource(Res.string.spottyfly_broadcast)) {
            if (shownSearching) RoundButton(SpottyFlyIcons.Close, stringResource(Res.string.spottyfly_close)) {
                shownField.clearText()
                setSearching(false)
            } else RoundButton(SpottyFlyIcons.Find, stringResource(Res.string.spottyfly_find)) { setSearching(true) }
        }
        if (shownSearching) {
            val hint = when {
                inShow -> Res.string.spottyfly_pod_search_episodes
                tab == Tab.Radio -> Res.string.spottyfly_broadcast_search_stations
                tab == Tab.Podcasts -> Res.string.spottyfly_broadcast_search_podcasts
                else -> Res.string.spottyfly_broadcast_search_books
            }
            key(shownField) {
                ClearableField(shownField, Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { fieldModifier ->
                    MillenniumTextField(
                        state = shownField,
                        placeholder = stringResource(hint),
                        modifier = fieldModifier,
                        contentPadding = ClearableFieldPadding,
                    )
                }
            }
        }
        SpottyFlyTabs {
            item { FilterChip(stringResource(Res.string.spottyfly_broadcast_radio), tab == Tab.Radio) { tab = Tab.Radio } }
            item { FilterChip(stringResource(Res.string.spottyfly_broadcast_podcasts), tab == Tab.Podcasts) { tab = Tab.Podcasts } }
            item { FilterChip(stringResource(Res.string.spottyfly_broadcast_books), tab == Tab.Books) { tab = Tab.Books } }
        }
        when (tab) {
            Tab.Radio -> RadioTab(field, grid)
            Tab.Podcasts -> PodcastTab(field, within, grid, openShow, onOpen = { openShow = it })
            Tab.Books -> BookTab(field, grid)
        }
    }
}

/** The pages within podcasts or audiobooks, closer set than other choices so that all can be seen at once. */
@Composable
private fun SectionChips(sections: List<Section>, chosen: Section, choose: (Section) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(start = 16.dp, end = 12.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(sections) { SpottyFlySubChip(sectionName(it), chosen == it, side = 9.dp) { choose(it) } }
    }
}

/** A row of choices with Library's list or grid button at its end. */
@Composable
private fun WithViewButton(grid: Boolean, prefs: SpottyFlyPrefs = koinInject(), choices: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.Top) {
        Box(Modifier.weight(1f)) { choices() }
        RoundButton(
            if (grid) SpottyFlyIcons.Rows else SpottyFlyIcons.Grid,
            stringResource(if (grid) Res.string.spottyfly_view_list else Res.string.spottyfly_view_grid),
            Modifier.padding(end = 8.dp), size = 32.dp, iconSize = 20.dp,
        ) { prefs.setLibraryGrid(!grid) }
    }
}

@Composable
private fun sectionName(section: Section) = stringResource(
    when (section) {
        Section.Following -> Res.string.spottyfly_broadcast_following
        Section.Continue -> Res.string.spottyfly_pod_continue
        Section.Downloaded -> Res.string.spottyfly_pod_downloaded
        Section.Discover -> Res.string.spottyfly_pod_discover
    }
)

/** Plays a podcast or book from [at], going back to where that one was left. */
@Composable
private fun rememberResume(broadcast: SpottyFlyBroadcast): (Origin, List<Episode>, Int) -> Unit {
    val queue: AudioPlayerQueue = koinInject()
    val player: AudioPlayerInterface = koinInject()
    val saving: SpottyFlyEpisodes = koinInject()
    val scope = rememberCoroutineScope()
    return remember(queue, player) {
        { origin, list, at ->
            val kept = broadcast.place(list[at].url)?.takeIf { !it.finished }
            val from = kept?.let { rewound(it, broadcast.saved.value.listening.rewind) } ?: 0
            val window = queueWindow(list.size, at)
            val part = list.slice(window)
            val urls = part.map { it.url }
            broadcast.playing(origin.copy(
                urls = if (origin.urls.containsAll(urls)) origin.urls else urls,
                marks = part.filter { it.marks.isNotEmpty() }.associate { it.url to it.marks },
            ))
            scope.launch {
                queue.load(part.map { entry(it.title, origin.by, origin.title, saving.playAddress(it.url), it.seconds, origin.art) }, autoPlay = true, startPosition = at - window.first)
                if (from > 0) {
                    // It can't be moved until the player knows how long it is.
                    withTimeoutOrNull(20_000) {
                        player.durationFlow.first { it.inWholeMilliseconds > from && player.playerStateFlow.value == PlayerState.PLAYING }
                        player.seekTo(from.milliseconds)
                    }
                }
            }
        }
    }
}

/** What was being listened to, and how much of it is left. */
private fun resumes(saved: Saved, books: Boolean): List<Resume> = saved.origins.filter { it.book == books }.mapNotNull { origin ->
    // Places are newest first.
    val place = saved.places.firstOrNull { it.url in origin.urls } ?: return@mapNotNull null
    // A finished book chapter leads on to the next; a finished podcast episode is done with.
    val done = place.finished && (!books || place.url == origin.urls.last())
    if (done) null else Resume(origin, place)
}

internal fun left(place: Place): String = when {
    place.finished -> "Played"
    place.durationMs > 0 -> "${((place.durationMs - place.positionMs) / 60_000).coerceAtLeast(1)} min left"
    else -> "Part heard"
}

private val podcastTopics = listOf(
    "Popular" to null, "Comedy" to 1303, "News" to 1489, "True crime" to 1488, "History" to 1487, "Science" to 1533,
    "Society" to 1324, "Sport" to 1545, "TV and film" to 1309, "Business" to 1321, "Arts" to 1301,
    "Kids" to 1305, "Music" to 1310,
)

private const val DISCOVER_PAGE = 100
/** Podcasts found by name that are listed before asking to see the rest. */
private const val PODCASTS_FIRST = 5

private val bookCategories = listOf(
    "Popular" to null, "Mystery" to "mystery", "Science fiction" to "science fiction", "Adventure" to "adventure",
    "Children's" to "children", "Romance" to "romance", "History" to "history", "Poetry" to "poetry",
    "Philosophy" to "philosophy", "Horror" to "horror",
)

/** Puts [entries] in the player and starts at [at]. */
internal fun radioEntry(station: Station) =
    entry(station.name, station.about.ifEmpty { NO_ABOUT }, LIVE_RADIO, station.url, art = station.art)

/** The station a queued [radioEntry] was made from. */
internal fun stationOf(entry: QueueEntry.LocalTrack) =
    Station(entry.name, entry.artists.firstOrNull()?.takeIf { it != NO_ABOUT }.orEmpty(), entry.url, entry.art.orEmpty())

private const val NO_ABOUT = "Radio"

internal fun entry(title: String, by: String, from: String, url: String, seconds: Long = 0, art: String = "") =
    QueueEntry.LocalTrack(
        name = title, artists = listOf(by), duration = seconds * 1000, album = from, url = url,
        art = art.ifEmpty { null },
    )

@OptIn(FlowPreview::class)
@Composable
private fun RadioTab(
    field: TextFieldState, grid: Boolean,
    broadcast: SpottyFlyBroadcast = koinInject(), tuner: SpottyFlyTuner = koinInject(),
) {
    val saved by broadcast.saved.collectAsState()
    val queue: AudioPlayerQueue = koinInject()
    val playing by queue.currentQueueEntryFlow.collectAsState()
    var country by remember { mutableStateOf("GB") }
    var genre by remember { mutableStateOf("") }
    var term by remember(field) { mutableStateOf("") }
    LaunchedEffect(field) { snapshotFlow { field.text.toString().trim() }.debounce(600).collect { term = it } }
    var found by remember { mutableStateOf<Answer<Station>>(Answer.Asking) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(country, genre, term, attempt) {
        found = Answer.Asking
        found = answer(
            if (term.isNotEmpty()) broadcast.stations(name = term)
            else broadcast.stations(tag = genre, country = country)
        )
    }
    val shown = (found as? Answer.Got)?.items.orEmpty()
    LaunchedEffect(shown) { broadcast.learnArt(shown) }
    fun tune(station: Station) = tuner.tune(radioEntry(station))
    // The dial holds your own stations, or the popular ones until you have some.
    val dial = saved.stations.ifEmpty { shown.take(20) }

    val save = stringResource(Res.string.spottyfly_station_save)
    val unsave = stringResource(Res.string.spottyfly_station_remove)
    val stations = shown.map { station ->
        val kept = saved.stations.any { it.url == station.url }
        Tile(
            station.name, station.about, station.art, current = playing?.url == station.url,
            mark = RowMark(
                if (kept) SpottyFlyIcons.Liked else SpottyFlyIcons.Like, description = if (kept) unsave else save, lit = kept,
            ),
            onMark = { broadcast.toggle(station) },
        ) { tune(station) }
    }

    WithViewButton(grid) { SpottyFlyFilters {
        items(listOf("GB", "IE", "US", "AU", "CA", "FR", "DE", "ES", "IT", "NL")) { code ->
            SpottyFlySubChip(code, country == code && genre.isEmpty()) { country = code; genre = "" }
        }
        items(genres) { name ->
            SpottyFlySubChip(name, genre == name) { genre = if (genre == name) "" else name }
        }
    } }
    SpottyFlyPagePull({ attempt++ }, Modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalAppShellBottomInset.current + 24.dp)) {
        item {
            // The dial says whose stations it holds: it isn't obvious otherwise.
            val label = if (saved.stations.isEmpty()) Res.string.spottyfly_broadcast_dial_popular
            else Res.string.spottyfly_broadcast_dial_favourites
            TunerDial(dial, stringResource(label), playing?.url) { tune(it) }
        }
        status(found, stringNone = Res.string.spottyfly_broadcast_none) { attempt++ }
        covers(stations, grid)
    }
    }
}

/**
 * An old-fashioned tuning scale: stations slide past a fixed needle, and whichever comes to rest under
 * it is tuned in.
 */
@OptIn(FlowPreview::class)
@Composable
private fun TunerDial(stations: List<Station>, label: String, playing: String?, onTune: (Station) -> Unit) {
    if (stations.isEmpty()) return
    val colors = MillenniumTheme.colors
    val state = rememberLazyListState()
    val tune by rememberUpdatedState(onTune)
    val list by rememberUpdatedState(stations)
    // Only a drag by hand tunes; loading the list or following the player must not start anything.
    var touched by remember { mutableStateOf(false) }
    LaunchedEffect(state) {
        state.interactionSource.interactions.collect {
            if (it is androidx.compose.foundation.interaction.DragInteraction.Start) touched = true
        }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.isScrollInProgress }.distinctUntilChanged().drop(1).debounce(350).collect { moving ->
            if (moving || !touched) return@collect
            touched = false
            val middle = (state.layoutInfo.viewportStartOffset + state.layoutInfo.viewportEndOffset) / 2
            state.layoutInfo.visibleItemsInfo.minByOrNull { kotlin.math.abs(it.offset + it.size / 2 - middle) }
                ?.let { list.getOrNull(it.index) }?.let(tune)
        }
    }
    LaunchedEffect(playing, stations) {
        val at = stations.indexOfFirst { it.url == playing }
        if (at >= 0 && !state.isScrollInProgress) state.animateScrollToItem(at)
    }
    val behind = rememberHazeState()
    val item = 112.dp
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(128.dp)) {
        val side = (maxWidth - item) / 2
        // The lamp behind the glass of the scale.
        Box(
            Modifier.matchParentSize().hazeSource(behind).clip(RoundedCornerShape(24.dp))
                .background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(colors.raised, colors.accent.copy(alpha = 0.35f), colors.raised)))
        )
        val calm = LocalCalm.current
        Box(
            Modifier.matchParentSize().then(
                if (calm != null) Modifier.calmGlass(RoundedCornerShape(24.dp), colors.raised, behind) else Modifier
            )
        )
        LazyRow(
            Modifier.matchParentSize().clip(RoundedCornerShape(24.dp)),
            state = state,
            flingBehavior = rememberSnapFlingBehavior(state),
            contentPadding = PaddingValues(horizontal = side),
        ) {
            itemsIndexed(stations) { index, station ->
                Column(
                    Modifier.width(item).fillMaxHeight().clickable { tune(station) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Canvas(Modifier.fillMaxWidth().height(48.dp)) {
                        val ticks = 9
                        for (i in 0 until ticks) {
                            val x = size.width * (i + 0.5f) / ticks
                            val long = i == ticks / 2
                            drawLine(
                                colors.text.copy(alpha = if (long) 0.8f else 0.35f),
                                Offset(x, 12.dp.toPx()), Offset(x, if (long) 40.dp.toPx() else 28.dp.toPx()),
                                strokeWidth = if (long) 2.dp.toPx() else 1.dp.toPx(), cap = StrokeCap.Round,
                            )
                        }
                    }
                    Words(
                        station.name, 12, Modifier.padding(horizontal = 6.dp),
                        color = if (station.url == playing) colors.accent else colors.text,
                        weight = FontWeight.Bold, lines = 2,
                    )
                }
            }
        }
        Words(label, 11, Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp), color = colors.muted, weight = FontWeight.Bold)
        // The needle.
        Box(Modifier.align(Alignment.TopCenter).padding(top = 6.dp).width(3.dp).height(40.dp).clip(RoundedCornerShape(2.dp)).background(Color(0xFFFF453A)))
    }
}

@Composable
private fun PodcastTab(
    field: TextFieldState,
    within: TextFieldState,
    grid: Boolean,
    open: OpenShow?,
    onOpen: (OpenShow?) -> Unit,
    broadcast: SpottyFlyBroadcast = koinInject(),
) {
    val saved by broadcast.saved.collectAsState()
    val resume = rememberResume(broadcast)
    val saving: SpottyFlyEpisodes = koinInject()
    val kept by saving.kept.collectAsState()
    val indexReady = koinInject<SpottyFlyPodcastIndex>().account.collectAsState().value.ready
    var section by rememberSaveable {
        mutableStateOf(if (saved.shows.isEmpty()) Section.Discover else Section.Following)
    }
    var topic by rememberSaveable { mutableStateOf<Int?>(null) }
    var popular by remember { mutableStateOf<Answer<Show>>(Answer.Asking) }
    var popularAttempt by remember { mutableIntStateOf(0) }
    val charted = saved.apple || (saved.podcastIndex && indexReady)
    LaunchedEffect(topic, popularAttempt, saved.apple, saved.podcastIndex, indexReady) {
        popular = Answer.Asking
        popular = answer(broadcast.popularShows(topic))
    }
    var shown by rememberSaveable(topic) { mutableIntStateOf(DISCOVER_PAGE) }
    // Kept here, so that coming back from a podcast doesn't lose the place in a long list.
    val discovering = rememberLazyListState()
    // An episode picked from "Continue", to be played once its podcast's list has arrived.
    var wanted by remember { mutableStateOf<String?>(null) }
    fun originOf(show: Show) = Origin(false, show.feed, show.title, show.author, show.art)
    var term by remember(field) { mutableStateOf("") }
    LaunchedEffect(field) { snapshotFlow { field.text.toString().trim() }.map { it }.distinctUntilChanged().collect { term = it } }
    var found by remember { mutableStateOf<Answer<Show>>(Answer.Got(emptyList())) }
    var foundAttempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(term, foundAttempt) {
        if (term.length < 3) {
            found = Answer.Got(emptyList())
            return@LaunchedEffect
        }
        // Apple allows about twenty searches a minute, so wait for the typing to stop.
        kotlinx.coroutines.delay(1200)
        found = Answer.Asking
        found = answer(broadcast.shows(term))
    }
    var mentioned by remember { mutableStateOf<Answer<List<EpisodeFind>>>(Answer.Got(emptyList())) }
    var mentionedAttempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(term, mentionedAttempt) {
        if (term.length < 3) {
            mentioned = Answer.Got(emptyList())
            return@LaunchedEffect
        }
        mentioned = Answer.Asking
        kotlinx.coroutines.delay(1200)
        mentioned = answer(broadcast.episodesAbout(term))
    }
    // What is on the phone is searched without asking anyone.
    val episodesFound = remember(term, mentioned, kept) {
        if (term.length < 3) emptyList() else rankFinds(
            term,
            kept.filter { !it.origin.book && matches(it.episode(), term) }
                // Newest first, not in the order they happened to be downloaded.
                .sortedByDescending { dateKey(it.date) }.map {
                EpisodeFind(Show(it.origin.title, it.origin.by, it.origin.id, it.origin.art), it.episode())
            },
            (mentioned as? Answer.Got)?.items.orEmpty(),
        )
    }
    var allPodcasts by rememberSaveable(term) { mutableStateOf(false) }
    var episodesShown by rememberSaveable(term) { mutableIntStateOf(DISCOVER_PAGE) }
    var about by remember { mutableStateOf<EpisodeFind?>(null) }
    var aboutShow by remember { mutableStateOf<Show?>(null) }
    val results = key(term) { rememberLazyListState() }
    val queue: AudioPlayerQueue = koinInject()
    val playing by queue.currentQueueEntryFlow.collectAsState()
    val playingUrl = playing?.url?.let(saving::webAddress)
    val fetching by saving.fetching.collectAsState()
    fun playFound(find: EpisodeFind) {
        // Going by the full list where it is known, so that what comes next isn't forgotten.
        val urls = saved.origins.firstOrNull { it.id == find.show.feed }?.urls.orEmpty()
        resume(originOf(find.show).copy(urls = urls), listOf(find.episode), 0)
    }
    SpottyFlyBack(open != null) { onOpen(null) }

    if (open != null) {
        val show = open.show
        var inShow by remember(within) { mutableStateOf("") }
        LaunchedEffect(within) { snapshotFlow { within.text.toString().trim() }.distinctUntilChanged().collect { inShow = it } }
        var episodes by remember(show.feed) { mutableStateOf<Answer<Episode>>(Answer.Asking) }
        var attempt by remember { mutableIntStateOf(0) }
        LaunchedEffect(show.feed, open.downloaded, attempt) {
            // What is on the phone is listed without asking anyone.
            if (open.downloaded) return@LaunchedEffect
            episodes = Answer.Asking
            episodes = answer(broadcast.episodes(show))
            val list = (episodes as? Answer.Got)?.items.orEmpty()
            val index = list.indexOfFirst { it.url == wanted }
            wanted = null
            if (index >= 0) resume(originOf(show), list, index)
        }
        SpottyFlyEpisodesPage(
            originOf(show), episodes, open.downloaded, inShow,
            retry = { attempt++ },
            onBack = { onOpen(null) },
            play = { list, at ->
                // Going by the full list where it is known, so that what comes next isn't forgotten.
                val urls = saved.origins.firstOrNull { it.id == show.feed }?.urls.orEmpty()
                resume(originOf(show).copy(urls = urls), list, at)
            },
            followed = saved.shows.any { it.feed == show.feed },
            onFollow = { broadcast.toggle(show) },
        )
        return
    }

    fun tiles(shows: List<Show>) = shows.map { show ->
        Tile(show.title, show.author, show.art, onInfo = { aboutShow = show }) { onOpen(OpenShow(show, false)) }
    }
    val searching = term.length >= 3
    if (!searching) {
        SectionChips(Section.entries, section) { section = it }
    }
    // Search results carry too much to read for a grid, so they are a list and offer no choice.
    if (!searching) WithViewButton(grid) {
        if (section == Section.Discover && charted) SpottyFlyFilters {
            items(podcastTopics) { (label, value) -> SpottyFlySubChip(label, topic == value) { topic = value } }
        }
    }
    val downloaded = downloadedTiles(kept.filter { !it.origin.book }, Res.plurals.spottyfly_pod_episodes) { origin ->
        onOpen(OpenShow(Show(origin.title, origin.by, origin.id, origin.art), true))
    }
    val going = resumes(saved, books = false).map { (origin, place) ->
        Tile(place.name, "${left(place)}  •  ${origin.title}", origin.art) {
            wanted = place.url
            onOpen(OpenShow(Show(origin.title, origin.by, origin.id, origin.art), false))
        }
    }
    SpottyFlyPagePull(
        {
            if (searching) {
                foundAttempt++
                mentionedAttempt++
            } else popularAttempt++
        },
        Modifier.fillMaxSize(),
        // The other pages are what is on the phone.
        enabled = searching || (section == Section.Discover && charted),
    ) {
    LazyColumn(
        Modifier.fillMaxSize(),
        state = when {
            searching -> results
            section == Section.Discover -> discovering
            else -> rememberLazyListState()
        },
        contentPadding = PaddingValues(bottom = LocalAppShellBottomInset.current + 24.dp),
    ) {
        if (searching) {
            val shows = (found as? Answer.Got)?.items.orEmpty()
            val nothing = shows.isEmpty() && episodesFound.isEmpty() && found is Answer.Got && mentioned is Answer.Got
            // With nothing to list under either heading, one message says it for both.
            val unreached = episodesFound.isEmpty() && found is Answer.Failed && mentioned is Answer.Failed
            if (nothing || unreached) status(
                found,
                stringNone = if (charted) Res.string.spottyfly_broadcast_none
                else Res.string.spottyfly_podcasts_none_on,
            ) {
                foundAttempt++
                mentionedAttempt++
            } else {
                if (shows.isNotEmpty() || found !is Answer.Got) item {
                    SpottyFlySectionTitle(stringResource(Res.string.spottyfly_broadcast_podcasts))
                }
                if (found !is Answer.Got) status(found, stringNone = Res.string.spottyfly_broadcast_none) { foundAttempt++ }
                // A few at first, so that the episodes aren't a long way down.
                covers(tiles(if (allPodcasts) shows else shows.take(PODCASTS_FIRST)), grid = false)
                if (!allPodcasts && shows.size > PODCASTS_FIRST) item {
                    Centred {
                        SpottyFlyAction(stringResource(Res.string.spottyfly_pod_show_all, shows.size), SpottyFlyIcons.Add) {
                            allPodcasts = true
                        }
                    }
                }
                if (episodesFound.isNotEmpty() || mentioned !is Answer.Got) item {
                    SpottyFlySectionTitle(stringResource(Res.string.spottyfly_pod_found_episodes))
                }
                items(episodesFound.take(episodesShown)) { find ->
                    val episode = find.episode
                    val there = kept.any { it.url == episode.url }
                    Line(
                        episode.title,
                        find.show.title,
                        more = listOfNotNull(
                            episode.date.ifEmpty { null },
                            saved.places.firstOrNull { it.url == episode.url }?.let(::left)
                                ?: episode.seconds.takeIf { it > 0 }?.let { "${it / 60} min" },
                        ).joinToString("  •  "),
                        current = playingUrl == episode.url,
                        art = find.show.art,
                        note = snippet(episode, term),
                        onInfo = { about = find },
                        mark = keepMark(there, fetching[episode.url]),
                        onMark = {
                            if (there) saving.remove(setOf(episode.url))
                            else saving.keep(originOf(find.show), episode, 0)
                        },
                    ) { playFound(find) }
                }
                if (episodesFound.size > episodesShown) item {
                    Centred {
                        SpottyFlyAction(stringResource(Res.string.spottyfly_pod_load_more), SpottyFlyIcons.Add) {
                            episodesShown += DISCOVER_PAGE
                        }
                    }
                }
                if (mentioned !is Answer.Got) status(mentioned, stringNone = Res.string.spottyfly_broadcast_none) {
                    mentionedAttempt++
                }
            }
        } else when (section) {
            Section.Following -> {
                if (saved.shows.isEmpty()) item { Note(stringResource(Res.string.spottyfly_broadcast_podcasts_about)) }
                covers(tiles(saved.shows), grid)
            }
            Section.Continue -> {
                if (going.isEmpty()) item { Note(stringResource(Res.string.spottyfly_pod_none_continue)) }
                covers(going, grid)
            }
            Section.Downloaded -> {
                if (downloaded.isEmpty()) item { Note(stringResource(Res.string.spottyfly_pod_none_downloaded)) }
                covers(downloaded, grid)
            }
            Section.Discover -> {
                if (charted) status(popular, stringNone = Res.string.spottyfly_broadcast_none) { popularAttempt++ }
                // With no chart there is nothing here but the way to find one.
                else item { Note(stringResource(Res.string.spottyfly_broadcast_podcasts_about)) }
                val all = (popular as? Answer.Got)?.items.orEmpty()
                covers(tiles(all.take(shown)), grid)
                if (all.size > shown) item {
                    Centred {
                        SpottyFlyAction(stringResource(Res.string.spottyfly_pod_load_more), SpottyFlyIcons.Add) {
                            shown += DISCOVER_PAGE
                        }
                    }
                }
            }
        }
    }

    }

    aboutShow?.let { show ->
        ShowSheet(
            show,
            followed = saved.shows.any { it.feed == show.feed },
            onFollow = { broadcast.toggle(show) },
            onOpen = { onOpen(OpenShow(show, false)) },
            onDismiss = { aboutShow = null },
        )
    }

    about?.let { find ->
        EpisodeSheet(
            originOf(find.show), find.episode, 0, find.show.title, onDismiss = { about = null },
            play = { playFound(find) },
        ) {
            SpottyFlyAction(stringResource(Res.string.spottyfly_pod_open), SpottyFlyIcons.Rows) {
                about = null
                onOpen(OpenShow(find.show, false))
            }
        }
    }
}

/** A button on its own in the middle of a list. */
@Composable
private fun Centred(content: @Composable () -> Unit) =
    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { content() }

/** One tile for each podcast or book with something saved, saying how much. */
@Composable
private fun downloadedTiles(
    kept: List<Kept>,
    counted: org.jetbrains.compose.resources.PluralStringResource,
    open: (Origin) -> Unit,
): List<Tile> = kept.groupBy { it.origin.id }.values.map { group ->
    val origin = group.first().origin
    val count = pluralStringResource(counted, group.size, group.size)
    Tile(
        origin.title, "$count  •  ${sizeText(group.sumOf { it.bytes }).replace(' ', '\u00a0')}", origin.art,
        source = if (origin.book) bookSource(origin.id) else "",
    ) { open(origin) }
}

@Composable
private fun BookTab(
    field: TextFieldState,
    grid: Boolean,
    broadcast: SpottyFlyBroadcast = koinInject(),
    shelf: SpottyFlyAudiobookshelf = koinInject(),
) {
    val account by shelf.account.collectAsState()
    val navigation: NavigationCommands = koinInject()
    var own by rememberSaveable { mutableStateOf(account.signedIn) }
    var library by remember { mutableStateOf<Answer<Book>>(Answer.Asking) }
    var libraryAttempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(own, account.signedIn, libraryAttempt) {
        if (!own || !account.signedIn) return@LaunchedEffect
        library = Answer.Asking
        library = answer(shelf.books())
    }
    val resume = rememberResume(broadcast)
    val saved by broadcast.saved.collectAsState()
    var section by rememberSaveable {
        mutableStateOf(if (resumes(saved, books = true).isEmpty()) Section.Discover else Section.Continue)
    }
    var category by rememberSaveable { mutableStateOf<String?>(null) }
    var popular by remember { mutableStateOf<Answer<Book>>(Answer.Asking) }
    var popularAttempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(category, popularAttempt) {
        popular = Answer.Asking
        popular = answer(broadcast.popularBooks(category))
    }
    var wanted by remember { mutableStateOf<String?>(null) }
    fun originOf(book: Book) = Origin(true, book.id, book.title, book.author, book.art)
    val saving: SpottyFlyEpisodes = koinInject()
    val kept by saving.kept.collectAsState()
    var open by remember { mutableStateOf<Book?>(null) }
    var openDownloaded by remember { mutableStateOf(false) }
    var term by remember(field) { mutableStateOf("") }
    LaunchedEffect(field) { snapshotFlow { field.text.toString().trim() }.distinctUntilChanged().collect { term = it } }
    var found by remember { mutableStateOf<Answer<Book>>(Answer.Got(emptyList())) }
    var foundAttempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(term, foundAttempt) {
        if (term.length < 3) {
            found = Answer.Got(emptyList())
            return@LaunchedEffect
        }
        kotlinx.coroutines.delay(900)
        found = Answer.Asking
        found = answer(broadcast.books(term))
    }
    // Kept here, so that coming back from a book doesn't lose the place in a long list.
    var shown by rememberSaveable(own, category, term) { mutableIntStateOf(DISCOVER_PAGE) }
    val places = key(own, category, term, section) { rememberLazyListState() }
    val book = open
    var chapters by remember { mutableStateOf<Answer<Episode>>(Answer.Asking) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(book, openDownloaded, attempt) {
        if (book == null || openDownloaded) return@LaunchedEffect
        chapters = Answer.Asking
        chapters = answer(if (shelf.owns(book.id)) shelf.chapters(book) else broadcast.chapters(book))
        val list = (chapters as? Answer.Got)?.items.orEmpty()
        var index = list.indexOfFirst { it.url == wanted }
        // Carry on with the next chapter if that one was heard to the end.
        if (index >= 0 && saved.places.firstOrNull { it.url == wanted }?.finished == true && index < list.lastIndex) index++
        wanted = null
        if (index >= 0) resume(originOf(book), list, index)
    }
    SpottyFlyBack(book != null) { open = null }

    if (book != null) {
        SpottyFlyEpisodesPage(
            originOf(book), chapters, openDownloaded, term = "",
            retry = { attempt++ },
            onBack = { open = null },
            play = { list, at ->
                val urls = saved.origins.firstOrNull { it.id == book.id }?.urls.orEmpty()
                resume(originOf(book).copy(urls = urls), list, at)
            },
        )
        return
    }

    fun show(it: Book, downloaded: Boolean = false) {
        openDownloaded = downloaded
        open = it
    }
    fun tiles(books: List<Book>) = books.map {
        // A cover's two lines hold the author; the running time needs a row to itself.
        val detail = listOf(it.author, if (grid) "" else it.length).filter { part -> part.isNotEmpty() }.joinToString("  •  ")
        Tile(it.title, detail, it.art, source = bookSource(it.id)) { show(it) }
    }
    // Typing looks for a book wherever one was.
    val searching = if (own && section == Section.Discover) term.isNotEmpty() else term.length >= 3
    if (!searching) SectionChips(Section.entries - Section.Following, section) { section = it }
    val discovering = searching || section == Section.Discover
    if (discovering) SpottyFlyFilters {
        item { SpottyFlySubChip(stringResource(Res.string.spottyfly_books_free), !own) { own = false } }
        item { SpottyFlySubChip(stringResource(Res.string.spottyfly_books_shelf), own) { own = true } }
    }
    WithViewButton(grid) {
        if (!searching && section == Section.Discover && !own) SpottyFlyFilters {
            items(bookCategories) { (label, value) -> SpottyFlySubChip(label, category == value) { category = value } }
        }
    }
    val downloaded = downloadedTiles(kept.filter { it.origin.book }, Res.plurals.spottyfly_pod_chapters) {
        show(Book(it.id, it.title, it.by, "", it.art), downloaded = true)
    }
    val going = resumes(saved, books = true).map { (origin, place) ->
        Tile(origin.title, "${left(place)}  •  ${place.name}", origin.art, source = bookSource(origin.id)) {
            wanted = place.url
            show(Book(origin.id, origin.title, origin.by, "", origin.art))
        }
    }
    fun LazyListScope.paged(books: List<Book>) {
        covers(tiles(books.take(shown)), grid)
        if (books.size > shown) item {
            Centred {
                SpottyFlyAction(stringResource(Res.string.spottyfly_pod_load_more), SpottyFlyIcons.Add) {
                    shown += DISCOVER_PAGE
                }
            }
        }
    }
    SpottyFlyPagePull(
        {
            when {
                own -> libraryAttempt++
                searching -> foundAttempt++
                else -> popularAttempt++
            }
        },
        Modifier.fillMaxSize(),
        enabled = discovering && (!own || account.signedIn),
    ) {
    LazyColumn(Modifier.fillMaxSize(), state = places, contentPadding = PaddingValues(bottom = LocalAppShellBottomInset.current + 24.dp)) {
        if (!discovering) {
            if (section == Section.Continue) {
                if (going.isEmpty()) item { Note(stringResource(Res.string.spottyfly_pod_none_continue)) }
                covers(going, grid)
            } else {
                if (downloaded.isEmpty()) item { Note(stringResource(Res.string.spottyfly_pod_none_downloaded)) }
                covers(downloaded, grid)
            }
        } else if (own && !account.signedIn) {
            item {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Words(stringResource(Res.string.spottyfly_books_shelf_not_set_up), 13, color = MillenniumTheme.colors.muted, lines = 3)
                    SpottyFlyAction(stringResource(Res.string.spottyfly_books_shelf_set_up), SpottyFlyIcons.Add) {
                        navigation.navigateTo(Routes.Plugins)
                    }
                }
            }
        } else if (own) {
            item {
                Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    SpottyFlySourceBadge(SHELF_SOURCE_ID, size = 22.dp)
                    SpottyFlySectionTitle(stringResource(Res.string.spottyfly_books_library))
                }
            }
            status(library, stringNone = Res.string.spottyfly_broadcast_none, failed = Res.string.spottyfly_books_shelf_failed) {
                libraryAttempt++
            }
            val books = (library as? Answer.Got)?.items.orEmpty()
                .filter { it.title.contains(term, ignoreCase = true) || it.author.contains(term, ignoreCase = true) }
            paged(books)
        } else {
            item {
                Words(stringResource(Res.string.spottyfly_broadcast_books_about), 12, Modifier.padding(horizontal = 16.dp), color = MillenniumTheme.colors.muted, lines = 3)
            }
            if (searching) {
                status(found, stringNone = Res.string.spottyfly_broadcast_none) { foundAttempt++ }
                paged((found as? Answer.Got)?.items.orEmpty())
            } else {
                status(popular, stringNone = Res.string.spottyfly_broadcast_none) { popularAttempt++ }
                paged((popular as? Answer.Got)?.items.orEmpty())
            }
        }
    }
    }
}

internal fun <T> LazyListScope.status(
    answer: Answer<T>,
    stringNone: org.jetbrains.compose.resources.StringResource,
    failed: org.jetbrains.compose.resources.StringResource = Res.string.spottyfly_broadcast_failed,
    retry: () -> Unit,
) {
    val text = when {
        answer is Answer.Asking -> Res.string.spottyfly_broadcast_looking
        answer is Answer.Failed -> failed
        answer is Answer.Got && answer.items.isEmpty() -> stringNone
        else -> return
    }
    item {
        Words(
            stringResource(text), 13,
            Modifier.fillMaxWidth().clickable(enabled = answer is Answer.Failed, onClick = retry).padding(16.dp),
            color = MillenniumTheme.colors.muted, lines = 3,
        )
    }
}
