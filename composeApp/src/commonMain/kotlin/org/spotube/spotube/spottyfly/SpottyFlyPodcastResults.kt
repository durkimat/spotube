/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.spotube.core.audioplayer.AudioPlayerQueue
import spotube.composeapp.generated.resources.*

/** Podcasts found by name that are listed before asking to see the rest. */
private const val PODCASTS_FIRST = 5
private const val EPISODES_PAGE = 100

/** What a search of the podcasts has found, for Radio and Search alike. */
internal class PodcastSearch(
    val term: String,
    val shows: Answer<Show>,
    val mentioned: Answer<EpisodeFind>,
    val episodes: List<EpisodeFind>,
    /** Where its list stands. */
    val list: LazyListState,
    val allShows: MutableState<Boolean>,
    val episodesShown: MutableState<Int>,
    val about: MutableState<EpisodeFind?>,
    val aboutShow: MutableState<Show?>,
    val charted: Boolean,
    val kept: List<Kept>,
    val fetching: Map<String, Fetching>,
    val places: List<Place>,
    val followed: List<Show>,
    val playingUrl: String?,
    val play: (EpisodeFind) -> Unit,
    val keep: (EpisodeFind, Boolean) -> Unit,
    val follow: (Show) -> Unit,
    val open: (Show) -> Unit,
    val retry: () -> Unit,
) {
    val found get() = (shows as? Answer.Got)?.items.orEmpty()
}

/** Asks the directories about [term], once it is three letters or more. With no [online], only the phone. */
@Composable
internal fun rememberPodcastSearch(
    term: String,
    onOpen: (Show) -> Unit,
    online: Boolean = true,
    broadcast: SpottyFlyBroadcast = koinInject(),
): PodcastSearch {
    val saved by broadcast.saved.collectAsState()
    val resume = rememberResume(broadcast)
    val saving: SpottyFlyEpisodes = koinInject()
    val kept by saving.kept.collectAsState()
    val fetching by saving.fetching.collectAsState()
    val indexReady = koinInject<SpottyFlyPodcastIndex>().account.collectAsState().value.ready
    val asked = term.length >= 3 && online
    var shows by remember { mutableStateOf<Answer<Show>>(Answer.Got(emptyList())) }
    var mentioned by remember { mutableStateOf<Answer<List<EpisodeFind>>>(Answer.Got(emptyList())) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(term, asked, attempt) {
        if (!asked) {
            shows = Answer.Got(emptyList())
            return@LaunchedEffect
        }
        shows = Answer.Asking
        // Apple allows about twenty searches a minute, so wait for the typing to stop.
        kotlinx.coroutines.delay(1200)
        shows = answer(broadcast.shows(term))
    }
    LaunchedEffect(term, asked, attempt) {
        if (!asked) {
            mentioned = Answer.Got(emptyList())
            return@LaunchedEffect
        }
        mentioned = Answer.Asking
        kotlinx.coroutines.delay(1200)
        mentioned = answer(broadcast.episodesAbout(term))
    }
    // What is on the phone is searched without asking anyone.
    val episodes = remember(term, mentioned, kept) {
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
    val queue: AudioPlayerQueue = koinInject()
    val playing by queue.currentQueueEntryFlow.collectAsState()
    fun originOf(show: Show) = Origin(false, show.feed, show.title, show.author, show.art)
    val asEpisodes: Answer<EpisodeFind> = when (val now = mentioned) {
        is Answer.Got -> Answer.Got(episodes)
        Answer.Asking -> Answer.Asking
        Answer.Failed -> Answer.Failed
    }
    return PodcastSearch(
        term = term,
        shows = shows,
        mentioned = asEpisodes,
        episodes = episodes,
        list = key(term) { rememberLazyListState() },
        allShows = rememberSaveable(term) { mutableStateOf(false) },
        episodesShown = rememberSaveable(term) { mutableStateOf(EPISODES_PAGE) },
        about = remember { mutableStateOf(null) },
        aboutShow = remember { mutableStateOf(null) },
        charted = saved.apple || (saved.podcastIndex && indexReady),
        kept = kept,
        fetching = fetching,
        places = saved.places,
        followed = saved.shows,
        playingUrl = playing?.url?.let(saving::webAddress),
        play = { find ->
            // Going by the full list where it is known, so that what comes next isn't forgotten.
            val urls = saved.origins.firstOrNull { it.id == find.show.feed }?.urls.orEmpty()
            resume(originOf(find.show).copy(urls = urls), listOf(find.episode), 0)
        },
        keep = { find, there ->
            if (there) saving.remove(setOf(find.episode.url)) else saving.keep(originOf(find.show), find.episode, 0)
        },
        follow = { broadcast.toggle(it) },
        open = onOpen,
        retry = { attempt++ },
    )
}

/** "Podcasts", then "Episodes". */
internal fun LazyListScope.podcastResults(search: PodcastSearch) {
    val shows = search.found
    val episodes = search.episodes
    val nothing = shows.isEmpty() && episodes.isEmpty() && search.shows is Answer.Got && search.mentioned is Answer.Got
    // With nothing to list under either heading, one message says it for both.
    val unreached = episodes.isEmpty() && search.shows is Answer.Failed && search.mentioned is Answer.Failed
    if (nothing || unreached) {
        status(
            search.shows,
            stringNone = if (search.charted) Res.string.spottyfly_broadcast_none
            else Res.string.spottyfly_podcasts_none_on,
            retry = search.retry,
        )
        return
    }
    if (shows.isNotEmpty() || search.shows !is Answer.Got) item(key = "podcasts") {
        SpottyFlySectionTitle(stringResource(Res.string.spottyfly_broadcast_podcasts))
    }
    if (search.shows !is Answer.Got) status(search.shows, stringNone = Res.string.spottyfly_broadcast_none, retry = search.retry)
    // A few at first, so that the episodes aren't a long way down.
    showRows(search, if (search.allShows.value) shows else shows.take(PODCASTS_FIRST))
    if (!search.allShows.value && shows.size > PODCASTS_FIRST) item(key = "all podcasts") {
        Centred {
            SpottyFlyAction(stringResource(Res.string.spottyfly_pod_show_all, shows.size), SpottyFlyIcons.Add) {
                search.allShows.value = true
            }
        }
    }
    if (episodes.isNotEmpty() || search.mentioned !is Answer.Got) item(key = "episodes") {
        SpottyFlySectionTitle(stringResource(Res.string.spottyfly_pod_found_episodes))
    }
    items(episodes.take(search.episodesShown.value)) { find -> EpisodeRow(search, find) }
    if (episodes.size > search.episodesShown.value) item(key = "more episodes") {
        Centred {
            SpottyFlyAction(stringResource(Res.string.spottyfly_pod_load_more), SpottyFlyIcons.Add) {
                search.episodesShown.value += EPISODES_PAGE
            }
        }
    }
    if (search.mentioned !is Answer.Got) {
        status(search.mentioned, stringNone = Res.string.spottyfly_broadcast_none, retry = search.retry)
    }
}

/** Podcasts found, each with its i button. */
internal fun LazyListScope.showRows(search: PodcastSearch, shows: List<Show>) = covers(
    shows.map { show ->
        Tile(show.title, show.author, show.art, onInfo = { search.aboutShow.value = show }) { search.open(show) }
    },
    grid = false,
)

@Composable
private fun EpisodeRow(search: PodcastSearch, find: EpisodeFind) {
    val episode = find.episode
    val there = search.kept.any { it.url == episode.url }
    Line(
        episode.title,
        find.show.title,
        more = listOfNotNull(
            episode.date.ifEmpty { null },
            search.places.firstOrNull { it.url == episode.url }?.let(::left)
                ?: episode.seconds.takeIf { it > 0 }?.let { "${it / 60} min" },
        ).joinToString("  •  "),
        current = search.playingUrl == episode.url,
        art = find.show.art,
        note = snippet(episode, search.term),
        onInfo = { search.about.value = find },
        mark = keepMark(there, search.fetching[episode.url]),
        onMark = { search.keep(find, there) },
    ) { search.play(find) }
}

/** What the i buttons open. */
@Composable
internal fun PodcastSearchSheets(search: PodcastSearch) {
    search.aboutShow.value?.let { show ->
        ShowSheet(
            show,
            followed = search.followed.any { it.feed == show.feed },
            onFollow = { search.follow(show) },
            onOpen = { search.open(show) },
            onDismiss = { search.aboutShow.value = null },
        )
    }
    search.about.value?.let { find ->
        EpisodeSheet(
            Origin(false, find.show.feed, find.show.title, find.show.author, find.show.art), find.episode, 0,
            find.show.title, onDismiss = { search.about.value = null }, play = { search.play(find) },
        ) {
            SpottyFlyAction(stringResource(Res.string.spottyfly_pod_open), SpottyFlyIcons.Rows) {
                search.about.value = null
                search.open(find.show)
            }
        }
    }
}
