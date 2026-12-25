/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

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

/** Puts [entries] in the player and starts at [at]. */
@Composable
private fun rememberPlay(): (List<QueueEntry>, Int) -> Unit {
    val queue: AudioPlayerQueue = koinInject()
    val scope = rememberCoroutineScope()
    return remember(queue) { { entries, at -> scope.launch { queue.load(entries, autoPlay = true, startPosition = at) } } }
}

private fun entry(title: String, by: String, from: String, url: String, seconds: Long = 0) =
    QueueEntry.LocalTrack(name = title, artists = listOf(by), duration = seconds * 1000, album = from, url = url)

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
                trailing = if (kept) "★" else "☆", onTrailing = { broadcast.toggle(station) },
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
    val play = rememberPlay()
    val queue: AudioPlayerQueue = koinInject()
    val playing by queue.currentQueueEntryFlow.collectAsState()
    var open by remember { mutableStateOf<Show?>(null) }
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
                if (saved.shows.isEmpty()) item {
                    Words(stringResource(Res.string.spottyfly_broadcast_podcasts_about), 13, Modifier.padding(16.dp), color = MillenniumTheme.colors.muted, lines = 3)
                }
                items(saved.shows) { Line(it.title, it.author) { open = it } }
            } else {
                status(found, stringNone = Res.string.spottyfly_broadcast_none) {}
                items((found as? Answer.Got)?.items.orEmpty()) { Line(it.title, it.author) { open = it } }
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
                Line(
                    episode.title,
                    listOfNotNull(episode.date.ifEmpty { null }, episode.seconds.takeIf { it > 0 }?.let { "${it / 60} min" }).joinToString("  •  "),
                    current = playing?.url == episode.url,
                ) { play(list.map { entry(it.title, show.title, show.title, it.url, it.seconds) }, index) }
            }
        }
    }
}

@Composable
private fun BookTab(broadcast: SpottyFlyBroadcast = koinInject()) {
    val play = rememberPlay()
    val queue: AudioPlayerQueue = koinInject()
    val playing by queue.currentQueueEntryFlow.collectAsState()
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
        chapters = answer(broadcast.chapters(book))
    }
    SpottyFlyBack(book != null) { open = null }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalAppShellBottomInset.current + 24.dp)) {
        if (book == null) {
            item {
                MillenniumTextField(
                    state = field,
                    placeholder = stringResource(Res.string.spottyfly_broadcast_search_books),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                )
                Words(stringResource(Res.string.spottyfly_broadcast_books_about), 12, Modifier.padding(horizontal = 16.dp), color = MillenniumTheme.colors.muted, lines = 3)
            }
            if (term.length >= 3) status(found, stringNone = Res.string.spottyfly_broadcast_none) {}
            items((found as? Answer.Got)?.items.orEmpty()) {
                Line(it.title, listOf(it.author, it.length).filter { part -> part.isNotEmpty() }.joinToString("  •  ")) { open = it }
            }
        } else {
            item {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    FilterChip(stringResource(Res.string.spottyfly_broadcast_back), false) { open = null }
                }
                Words(book.title, 17, Modifier.padding(horizontal = 16.dp), weight = FontWeight.Bold, lines = 2)
            }
            status(chapters, stringNone = Res.string.spottyfly_broadcast_none) { attempt++ }
            val list = (chapters as? Answer.Got)?.items.orEmpty()
            itemsIndexed(list) { index, chapter ->
                Line(chapter.title, "${chapter.seconds / 60} min", current = playing?.url == chapter.url) {
                    play(list.map { entry(it.title, book.author, book.title, it.url, it.seconds) }, index)
                }
            }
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
    onTrailing: () -> Unit = {},
    onClick: () -> Unit,
) {
    val colors = MillenniumTheme.colors
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = rowSpace(8.dp)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Words(title, 15, color = if (current) colors.accent else colors.text, weight = FontWeight.Medium, lines = 2)
            if (detail.isNotEmpty()) Words(detail, 12, color = colors.muted)
        }
        if (trailing != null) Box(Modifier.clickable(onClick = onTrailing).padding(12.dp)) {
            Words(trailing, 20, color = colors.accent)
        }
    }
}
