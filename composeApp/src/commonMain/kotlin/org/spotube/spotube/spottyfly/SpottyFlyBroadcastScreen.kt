/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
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

/** What a directory has answered so far: still asking, unreachable, or a list. */
private sealed interface Answer<out T> {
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
    Column(Modifier.fillMaxSize().background(MillenniumTheme.colors.background).statusBarsPadding()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            SpottyFlyMenuAvatar()
            Spacer(Modifier.width(12.dp))
            Words(stringResource(Res.string.spottyfly_broadcast), 22, weight = FontWeight.ExtraBold)
        }
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(stringResource(Res.string.spottyfly_broadcast_radio), tab == Tab.Radio) { tab = Tab.Radio }
            FilterChip(stringResource(Res.string.spottyfly_broadcast_podcasts), tab == Tab.Podcasts) { tab = Tab.Podcasts }
            FilterChip(stringResource(Res.string.spottyfly_broadcast_books), tab == Tab.Books) { tab = Tab.Books }
        }
        Spacer(Modifier.height(8.dp))
        when (tab) {
            Tab.Radio -> RadioTab()
            Tab.Podcasts -> PodcastTab()
            Tab.Books -> BookTab()
        }
    }
}

/** Plays a podcast or book from [at], going back to where that one was left. */
@Composable
private fun rememberResume(broadcast: SpottyFlyBroadcast): (Origin, List<Episode>, Int) -> Unit {
    val queue: AudioPlayerQueue = koinInject()
    val player: AudioPlayerInterface = koinInject()
    val saving: SpottyFlyEpisodes = koinInject()
    val scope = rememberCoroutineScope()
    return remember(queue, player) {
        { origin, list, at ->
            val from = broadcast.place(list[at].url)?.takeIf { !it.finished }?.positionMs ?: 0
            val urls = list.map { it.url }
            broadcast.playing(origin.copy(urls = if (origin.urls.containsAll(urls)) origin.urls else urls))
            scope.launch {
                queue.load(list.map { entry(it.title, origin.by, origin.title, saving.playAddress(it.url), it.seconds, origin.art) }, autoPlay = true, startPosition = at)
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

private fun left(place: Place): String = when {
    place.finished -> "Played"
    place.durationMs > 0 -> "${((place.durationMs - place.positionMs) / 60_000).coerceAtLeast(1)} min left"
    else -> "Part heard"
}

private val podcastTopics = listOf(
    "Popular" to null, "Comedy" to 1303, "News" to 1489, "True crime" to 1488, "History" to 1487, "Science" to 1533,
    "Society" to 1324, "Sport" to 1545, "TV and film" to 1309, "Business" to 1321, "Arts" to 1301,
    "Kids" to 1305, "Music" to 1310,
)

private val bookCategories = listOf(
    "Popular" to null, "Mystery" to "mystery", "Science fiction" to "science fiction", "Adventure" to "adventure",
    "Children's" to "children", "Romance" to "romance", "History" to "history", "Poetry" to "poetry",
    "Philosophy" to "philosophy", "Horror" to "horror",
)

/** Puts [entries] in the player and starts at [at]. */
@Composable
private fun rememberPlay(): (List<QueueEntry>, Int) -> Unit {
    val queue: AudioPlayerQueue = koinInject()
    val scope = rememberCoroutineScope()
    return remember(queue) { { entries, at -> scope.launch { queue.load(entries, autoPlay = true, startPosition = at) } } }
}

private fun entry(title: String, by: String, from: String, url: String, seconds: Long = 0, art: String = "") =
    QueueEntry.LocalTrack(
        name = title, artists = listOf(by), duration = seconds * 1000, album = from, url = url,
        art = art.ifEmpty { null },
    )

@OptIn(FlowPreview::class)
@Composable
private fun RadioTab(broadcast: SpottyFlyBroadcast = koinInject()) {
    val saved by broadcast.saved.collectAsState()
    val play = rememberPlay()
    val queue: AudioPlayerQueue = koinInject()
    val playing by queue.currentQueueEntryFlow.collectAsState()
    var country by remember { mutableStateOf("GB") }
    var genre by remember { mutableStateOf("") }
    val field = rememberTextFieldState()
    var term by remember { mutableStateOf("") }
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
    fun tune(station: Station) = play(listOf(entry(station.name, station.about.ifEmpty { "Radio" }, LIVE_RADIO, station.url)), 0)
    // The dial holds your own stations, or the popular ones until you have some.
    val dial = saved.stations.ifEmpty { shown.take(20) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalAppShellBottomInset.current + 24.dp)) {
        item { TunerDial(dial, playing?.url) { tune(it) } }
        item {
            MillenniumTextField(
                state = field,
                placeholder = stringResource(Res.string.spottyfly_broadcast_search_stations),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        item {
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(listOf("GB", "IE", "US", "AU", "CA", "FR", "DE", "ES", "IT", "NL")) { code ->
                    FilterChip(code, country == code && genre.isEmpty()) { country = code; genre = "" }
                }
                items(genres) { name ->
                    FilterChip(name, genre == name) { genre = if (genre == name) "" else name }
                }
            }
        }
        status(found, stringNone = Res.string.spottyfly_broadcast_none) { attempt++ }
        items(shown) { station ->
            val kept = saved.stations.any { it.url == station.url }
            Line(
                station.name, station.about, current = playing?.url == station.url,
                trailing = if (kept) "♥" else "♡", onTrailing = { broadcast.toggle(station) },
            ) { tune(station) }
        }
    }
}

/**
 * An old-fashioned tuning scale: stations slide past a fixed needle, and whichever comes to rest under
 * it is tuned in.
 */
@OptIn(FlowPreview::class)
@Composable
private fun TunerDial(stations: List<Station>, playing: String?, onTune: (Station) -> Unit) {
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
        // The needle.
        Box(Modifier.align(Alignment.TopCenter).padding(top = 6.dp).width(3.dp).height(40.dp).clip(RoundedCornerShape(2.dp)).background(Color(0xFFFF453A)))
    }
}

@Composable
private fun PodcastTab(broadcast: SpottyFlyBroadcast = koinInject()) {
    val saved by broadcast.saved.collectAsState()
    val resume = rememberResume(broadcast)
    val queue: AudioPlayerQueue = koinInject()
    val playing by queue.currentQueueEntryFlow.collectAsState()
    val saving: SpottyFlyEpisodes = koinInject()
    val kept by saving.kept.collectAsState()
    val fetching by saving.fetching.collectAsState()
    val playingUrl = playing?.url?.let(saving::webAddress)
    var open by remember { mutableStateOf<Show?>(null) }
    var topic by rememberSaveable { mutableStateOf<Int?>(null) }
    var popular by remember { mutableStateOf<Answer<Show>>(Answer.Asking) }
    var popularAttempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(topic, popularAttempt) {
        popular = Answer.Asking
        popular = answer(broadcast.popularShows(topic))
    }
    // An episode picked from "Continue listening", to be played once its podcast's list has arrived.
    var wanted by remember { mutableStateOf<String?>(null) }
    fun originOf(show: Show) = Origin(false, show.feed, show.title, show.author, show.art)
    val field = rememberTextFieldState()
    var term by remember { mutableStateOf("") }
    LaunchedEffect(field) { snapshotFlow { field.text.toString().trim() }.map { it }.distinctUntilChanged().collect { term = it } }
    var found by remember { mutableStateOf<Answer<Show>>(Answer.Got(emptyList())) }
    LaunchedEffect(term) {
        if (term.length < 3) {
            found = Answer.Got(emptyList())
            return@LaunchedEffect
        }
        // Apple allows about twenty searches a minute, so wait for the typing to stop.
        kotlinx.coroutines.delay(1200)
        found = Answer.Asking
        found = answer(broadcast.shows(term))
    }
    val show = open
    var episodes by remember { mutableStateOf<Answer<Episode>>(Answer.Asking) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(show, attempt) {
        if (show == null) return@LaunchedEffect
        episodes = Answer.Asking
        episodes = answer(broadcast.episodes(show))
        val list = (episodes as? Answer.Got)?.items.orEmpty()
        val index = list.indexOfFirst { it.url == wanted }
        wanted = null
        if (index >= 0) resume(originOf(show), list, index)
    }
    SpottyFlyBack(show != null) { open = null }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalAppShellBottomInset.current + 24.dp)) {
        if (show == null) {
            item {
                MillenniumTextField(
                    state = field,
                    placeholder = stringResource(Res.string.spottyfly_broadcast_search_podcasts),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            if (term.length < 3) {
                keptRows(kept.filter { it.origin.book == false }, saved, onRemove = saving::remove) { list, at ->
                    val origin = list.first().origin
                    // Going by the full list where it is known, so that what comes next isn't forgotten.
                    val urls = saved.origins.firstOrNull { it.id == origin.id }?.urls.orEmpty()
                    resume(
                        origin.copy(urls = urls),
                        list.map { Episode(it.title, it.url, it.seconds, "") }, at,
                    )
                }
                val going = resumes(saved, books = false)
                if (going.isNotEmpty()) {
                    item { Heading(stringResource(Res.string.spottyfly_broadcast_continue)) }
                    items(going.take(5)) { (origin, place) ->
                        Line(place.name, "${origin.title}  •  ${left(place)}", art = origin.art) {
                            wanted = place.url
                            open = Show(origin.title, origin.by, origin.id, origin.art)
                        }
                    }
                }
                if (saved.shows.isNotEmpty()) {
                    item { Heading(stringResource(Res.string.spottyfly_broadcast_following)) }
                    items(saved.shows) { Line(it.title, it.author, art = it.art) { open = it } }
                }
                item { Chips(podcastTopics, topic) { topic = it } }
                status(popular, stringNone = Res.string.spottyfly_broadcast_none) { popularAttempt++ }
                items((popular as? Answer.Got)?.items.orEmpty()) { Line(it.title, it.author, art = it.art) { open = it } }
            } else {
                status(found, stringNone = Res.string.spottyfly_broadcast_none) {}
                items((found as? Answer.Got)?.items.orEmpty()) { Line(it.title, it.author, art = it.art) { open = it } }
            }
        } else {
            val followed = saved.shows.any { it.feed == show.feed }
            item {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(stringResource(Res.string.spottyfly_broadcast_back), false) { open = null }
                    FilterChip(
                        stringResource(if (followed) Res.string.spottyfly_broadcast_following else Res.string.spottyfly_broadcast_follow),
                        followed,
                    ) { broadcast.toggle(show) }
                }
                Words(show.title, 17, Modifier.padding(horizontal = 16.dp), weight = FontWeight.Bold, lines = 2)
            }
            status(episodes, stringNone = Res.string.spottyfly_broadcast_none) { attempt++ }
            val list = (episodes as? Answer.Got)?.items.orEmpty()
            itemsIndexed(list) { index, episode ->
                val place = saved.places.firstOrNull { it.url == episode.url }
                val length = place?.let(::left) ?: episode.seconds.takeIf { it > 0 }?.let { "${it / 60} min" }
                Line(
                    episode.title,
                    listOfNotNull(episode.date.ifEmpty { null }, length).joinToString("  •  "),
                    current = playingUrl == episode.url,
                    trailing = keepMark(kept.any { it.url == episode.url }, fetching[episode.url]),
                    onTrailing = {
                        if (kept.any { it.url == episode.url }) saving.remove(setOf(episode.url))
                        else saving.keep(originOf(show), episode, index)
                    },
                ) { resume(originOf(show), list, index) }
            }
        }
    }
}

@Composable
private fun BookTab(broadcast: SpottyFlyBroadcast = koinInject(), shelf: SpottyFlyAudiobookshelf = koinInject()) {
    val account by shelf.account.collectAsState()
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
    var category by rememberSaveable { mutableStateOf<String?>(null) }
    var popular by remember { mutableStateOf<Answer<Book>>(Answer.Asking) }
    var popularAttempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(category, popularAttempt) {
        popular = Answer.Asking
        popular = answer(broadcast.popularBooks(category))
    }
    var wanted by remember { mutableStateOf<String?>(null) }
    fun originOf(book: Book) = Origin(true, book.id, book.title, book.author, book.art)
    val queue: AudioPlayerQueue = koinInject()
    val playing by queue.currentQueueEntryFlow.collectAsState()
    val saving: SpottyFlyEpisodes = koinInject()
    val kept by saving.kept.collectAsState()
    val fetching by saving.fetching.collectAsState()
    val playingUrl = playing?.url?.let(saving::webAddress)
    var open by remember { mutableStateOf<Book?>(null) }
    val field = rememberTextFieldState()
    var term by remember { mutableStateOf("") }
    LaunchedEffect(field) { snapshotFlow { field.text.toString().trim() }.distinctUntilChanged().collect { term = it } }
    var found by remember { mutableStateOf<Answer<Book>>(Answer.Got(emptyList())) }
    LaunchedEffect(term) {
        if (term.length < 3) {
            found = Answer.Got(emptyList())
            return@LaunchedEffect
        }
        kotlinx.coroutines.delay(900)
        found = Answer.Asking
        found = answer(broadcast.books(term))
    }
    val book = open
    var chapters by remember { mutableStateOf<Answer<Episode>>(Answer.Asking) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(book, attempt) {
        if (book == null) return@LaunchedEffect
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

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalAppShellBottomInset.current + 24.dp)) {
        // What is saved on the phone, and what was part way through, wherever it came from.
        fun goingOn() {
            keptRows(kept.filter { it.origin.book == true }, saved, onRemove = saving::remove) { list, at ->
                val origin = list.first().origin
                // Going by the full list where it is known, so that what comes next isn't forgotten.
                val urls = saved.origins.firstOrNull { it.id == origin.id }?.urls.orEmpty()
                resume(
                    origin.copy(urls = urls),
                    list.map { Episode(it.title, it.url, it.seconds, "") }, at,
                )
            }
            val going = resumes(saved, books = true)
            if (going.isNotEmpty()) {
                item { Heading(stringResource(Res.string.spottyfly_broadcast_continue)) }
                items(going.take(5)) { (origin, place) ->
                    Line(origin.title, "${place.name}  •  ${left(place)}", art = origin.art) {
                        wanted = place.url
                        open = Book(origin.id, origin.title, origin.by, "", origin.art)
                    }
                }
            }
        }
        if (book == null) {
            item {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(stringResource(Res.string.spottyfly_books_free), !own) { own = false }
                    FilterChip(stringResource(Res.string.spottyfly_books_shelf), own) { own = true }
                }
            }
            if (own && !account.signedIn) {
                item { ShelfSignInForm(shelf) }
                goingOn()
            } else {
                item {
                    MillenniumTextField(
                        state = field,
                        placeholder = stringResource(if (own) Res.string.spottyfly_books_find else Res.string.spottyfly_broadcast_search_books),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                    if (!own) Words(stringResource(Res.string.spottyfly_broadcast_books_about), 12, Modifier.padding(horizontal = 16.dp), color = MillenniumTheme.colors.muted, lines = 3)
                }
                if (own) {
                    if (term.isEmpty()) goingOn()
                    item { Heading(stringResource(Res.string.spottyfly_books_library)) }
                    status(library, stringNone = Res.string.spottyfly_broadcast_none) { libraryAttempt++ }
                    val books = (library as? Answer.Got)?.items.orEmpty()
                        .filter { it.title.contains(term, ignoreCase = true) || it.author.contains(term, ignoreCase = true) }
                    items(books) {
                        Line(it.title, listOf(it.author, it.length).filter { part -> part.isNotEmpty() }.joinToString("  •  "), art = it.art) { open = it }
                    }
                    item {
                        Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                            FilterChip(stringResource(Res.string.spottyfly_books_sign_out, account.user), false, shelf::signOut)
                        }
                    }
                } else if (term.length >= 3) {
                    status(found, stringNone = Res.string.spottyfly_broadcast_none) {}
                    items((found as? Answer.Got)?.items.orEmpty()) {
                        Line(it.title, listOf(it.author, it.length).filter { part -> part.isNotEmpty() }.joinToString("  •  ")) { open = it }
                    }
                } else {
                    goingOn()
                    item { Chips(bookCategories, category) { category = it } }
                    status(popular, stringNone = Res.string.spottyfly_broadcast_none) { popularAttempt++ }
                    items((popular as? Answer.Got)?.items.orEmpty()) { Line(it.title, it.author, art = it.art) { open = it } }
                }
            }
        } else {
            item {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    FilterChip(stringResource(Res.string.spottyfly_broadcast_back), false) { open = null }
                }
                Words(book.title, 17, Modifier.padding(horizontal = 16.dp), weight = FontWeight.Bold, lines = 2)
                val all = (chapters as? Answer.Got)?.items.orEmpty()
                if (all.any { chapter -> kept.none { it.url == chapter.url } }) Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    FilterChip(stringResource(Res.string.spottyfly_broadcast_save_all), false) {
                        all.forEachIndexed { index, chapter -> saving.keep(originOf(book), chapter, index) }
                    }
                }
            }
            status(chapters, stringNone = Res.string.spottyfly_broadcast_none) { attempt++ }
            val list = (chapters as? Answer.Got)?.items.orEmpty()
            itemsIndexed(list) { index, chapter ->
                val place = saved.places.firstOrNull { it.url == chapter.url }
                Line(
                    chapter.title, place?.let(::left) ?: "${chapter.seconds / 60} min", current = playingUrl == chapter.url,
                    trailing = keepMark(kept.any { it.url == chapter.url }, fetching[chapter.url]),
                    onTrailing = {
                        if (kept.any { it.url == chapter.url }) saving.remove(setOf(chapter.url))
                        else saving.keep(originOf(book), chapter, index)
                    },
                ) { resume(originOf(book), list, index) }
            }
        }
    }
}

@Composable
private fun ShelfSignInForm(shelf: SpottyFlyAudiobookshelf) {
    val server = rememberTextFieldState(shelf.account.value.server)
    val user = rememberTextFieldState(shelf.account.value.user)
    val password = rememberTextFieldState()
    var trying by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf<ShelfSignIn?>(null) }
    val scope = rememberCoroutineScope()
    val muted = MillenniumTheme.colors.muted
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Words(stringResource(Res.string.spottyfly_books_shelf_about), 12, color = muted, lines = 4)
        MillenniumTextField(state = server, placeholder = stringResource(Res.string.spottyfly_books_server), modifier = Modifier.fillMaxWidth())
        MillenniumTextField(state = user, placeholder = stringResource(Res.string.spottyfly_books_user), modifier = Modifier.fillMaxWidth())
        Password(stringResource(Res.string.spottyfly_books_password), password)
        failed?.let {
            Words(
                stringResource(if (it == ShelfSignIn.Refused) Res.string.spottyfly_books_refused else Res.string.spottyfly_books_unreachable),
                13, color = muted, lines = 3,
            )
        }
        FilterChip(stringResource(if (trying) Res.string.spottyfly_books_signing_in else Res.string.spottyfly_books_sign_in), true) {
            val address = server.text.toString()
            if (trying || address.isBlank() || user.text.isBlank()) return@FilterChip
            trying = true
            failed = null
            scope.launch {
                failed = shelf.signIn(address, user.text.toString(), password.text.toString()).takeIf { it != ShelfSignIn.Ok }
                trying = false
            }
        }
    }
}

/** The mark at the end of a line: save it, how far the saving has got, or saved (tap to remove). */
private fun keepMark(kept: Boolean, fetching: Fetching?): String = when {
    kept -> "✓"
    fetching == null -> "↓"
    fetching.failed -> "!"
    else -> fetching.percent?.let { "$it%" } ?: "…"
}

/** The saved podcasts or books, each played from the first one not finished. */
private fun androidx.compose.foundation.lazy.LazyListScope.keptRows(
    kept: List<Kept>,
    saved: Saved,
    onRemove: (Set<String>) -> Unit,
    play: (List<Kept>, Int) -> Unit,
) {
    if (kept.isEmpty()) return
    item { Heading(stringResource(Res.string.spottyfly_broadcast_saved)) }
    items(kept.groupBy { it.origin.id }.values.toList()) { group ->
        val list = group.sortedBy { it.order }
        val origin = list.first().origin
        Line(
            origin.title, "${list.size} saved  •  ${sizeText(list.sumOf { it.bytes })}", art = origin.art,
            trailing = "✕", onTrailing = { onRemove(list.map { it.url }.toSet()) },
        ) {
            val at = list.indexOfFirst { item -> saved.places.firstOrNull { it.url == item.url }?.finished != true }
            play(list, at.coerceAtLeast(0))
        }
    }
}

private fun <T> androidx.compose.foundation.lazy.LazyListScope.status(
    answer: Answer<T>,
    stringNone: org.jetbrains.compose.resources.StringResource,
    retry: () -> Unit,
) {
    val text = when {
        answer is Answer.Asking -> Res.string.spottyfly_broadcast_looking
        answer is Answer.Failed -> Res.string.spottyfly_broadcast_failed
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

@Composable
private fun Line(
    title: String,
    detail: String,
    current: Boolean = false,
    trailing: String? = null,
    /** A cover's address; null for a line that has none. */
    art: String? = null,
    onTrailing: () -> Unit = {},
    onClick: () -> Unit,
) {
    val colors = MillenniumTheme.colors
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = rowSpace(8.dp)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (art != null) {
            Cover(art, Modifier.size(52.dp))
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Words(title, 15, color = if (current) colors.accent else colors.text, weight = FontWeight.Medium, lines = 2)
            if (detail.isNotEmpty()) Words(detail, 12, color = colors.muted)
        }
        if (trailing != null) Box(Modifier.clickable(onClick = onTrailing).padding(12.dp)) {
            Words(trailing, 20, color = colors.accent)
        }
    }
}

@Composable
private fun Heading(text: String) =
    Words(text, 17, Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp), weight = FontWeight.Bold)

@Composable
private fun <T> Chips(choices: List<Pair<String, T?>>, chosen: T?, choose: (T?) -> Unit) {
    LazyRow(
        Modifier.padding(vertical = 8.dp),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(choices) { (label, value) -> FilterChip(label, chosen == value) { choose(value) } }
    }
}
