/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.spotube.core.audioplayer.AudioPlayerQueue
import org.spotube.spotube.modules.settings.components.SwitchSettingCard
import org.spotube.spotube.modules.shell.LocalAppShellBottomInset
import spotube.composeapp.generated.resources.*

/** More than this many at once is asked about first. */
private const val ASK_OVER = 5

/**
 * A podcast's episodes or a book's chapters: playing, downloading and removing them.
 * With [downloadedOnly] it lists what is on the phone, which needs no connection.
 */
@Composable
internal fun SpottyFlyEpisodesPage(
    origin: Origin,
    answer: Answer<Episode>,
    downloadedOnly: Boolean,
    /** Typed into the header's search; only episodes matching it are listed. */
    term: String,
    retry: () -> Unit,
    onBack: () -> Unit,
    play: (List<Episode>, Int) -> Unit,
    /** Following the podcast; null where there is nothing to follow. */
    followed: Boolean? = null,
    onFollow: () -> Unit = {},
    broadcast: SpottyFlyBroadcast = koinInject(),
    saving: SpottyFlyEpisodes = koinInject(),
    space: SpottyFlySpace = koinInject(),
) {
    val saved by broadcast.saved.collectAsState()
    val kept by saving.kept.collectAsState()
    val fetching by saving.fetching.collectAsState()
    val full by space.full.collectAsState()
    val queue: AudioPlayerQueue = koinInject()
    val playing by queue.currentQueueEntryFlow.collectAsState()
    val playingUrl = playing?.url?.let(saving::webAddress)

    val book = origin.book
    val oldestFirst = !book && origin.id in saved.oldestFirst
    val mine = remember(kept, origin.id) { kept.filter { it.origin.id == origin.id } }
    val all = remember(answer, mine, downloadedOnly) {
        if (!downloadedOnly) (answer as? Answer.Got)?.items.orEmpty()
        else if (book) mine.sortedBy { it.order }.map { it.episode() }
        // Downloaded on different days, so gone by their dates.
        else mine.sortedWith(compareByDescending<Kept> { dateKey(it.date) }.thenBy { it.order }).map { it.episode() }
    }
    val sorted = remember(all, oldestFirst) { if (oldestFirst) all.asReversed() else all }
    val groups = remember(sorted, oldestFirst) {
        if (book) listOf(EpisodeGroup(0, "", sorted)) else groupEpisodes(sorted, oldestFirst)
    }
    // As listed, which is also the order they play in.
    val listed = remember(groups) { groups.flatMap { it.episodes } }
    val order = remember(all) { all.withIndex().associate { (index, episode) -> episode.url to index } }
    val keptUrls = remember(mine) { mine.mapTo(HashSet()) { it.url } }
    val keptBytes = remember(mine) { mine.associate { it.url to it.bytes } }
    val places = remember(saved.places) { saved.places.associateBy { it.url } }
    val found = remember(listed, term) { if (term.isBlank()) null else listed.filter { matches(it, term) } }

    var opened by remember(origin.id, oldestFirst) { mutableStateOf<Set<String>?>(null) }
    var about by remember { mutableStateOf<Episode?>(null) }
    var settingAuto by remember { mutableStateOf(false) }
    var more by remember(origin.id) { mutableStateOf(false) }

    val what = if (book) Res.plurals.spottyfly_pod_chapters else Res.plurals.spottyfly_pod_episodes
    val download = stringResource(Res.string.spottyfly_menu_download)
    val removeWord = stringResource(Res.string.spottyfly_pod_remove)

    fun waiting(list: List<Episode>) = list.filter { fetching[it.url]?.failed == false }.map { it.url }.toSet()

    // Whether it is removing that is asked about, and what.
    var asking by remember { mutableStateOf<Pair<Boolean, List<Episode>>?>(null) }

    fun keep(list: List<Episode>) {
        val new = list.filter { it.url !in keptUrls && fetching[it.url]?.failed != false }
        if (new.size > ASK_OVER) asking = false to new
        else saving.keepAll(origin, new.map { it to (order[it.url] ?: 0) })
    }

    fun remove(list: List<Episode>) {
        val there = list.filter { it.url in keptUrls }
        if (there.size > 1) asking = true to there else saving.remove(list.map { it.url }.toSet())
    }

    @Composable
    fun episodeLine(episode: Episode, among: List<Episode>, underSeries: Boolean = false) {
        val place = places[episode.url]
        val length = place?.let(::left) ?: episode.seconds.takeIf { it > 0 }?.let { "${it / 60} min" }
        Line(
            episode.title,
            // Under its series' heading, the series doesn't need saying again.
            listOfNotNull(numbering(if (underSeries) episode.copy(season = 0) else episode), episode.date.ifEmpty { null }, length).joinToString("  •  "),
            current = playingUrl == episode.url,
            onInfo = if (episode.about.isEmpty()) null else ({ about = episode }),
            mark = keepMark(episode.url in keptUrls, fetching[episode.url]),
            onMark = {
                if (episode.url in keptUrls) saving.remove(setOf(episode.url))
                else saving.keep(origin, episode, order[episode.url] ?: 0)
            },
        ) { play(among, among.indexOf(episode)) }
    }

    SpottyFlyPagePull(retry, Modifier.fillMaxSize(), enabled = !downloadedOnly) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalAppShellBottomInset.current + 24.dp)) {
        item {
            val going = waiting(all)
            val muted = MillenniumTheme.colors.muted
            val latest = saved.auto[origin.id]?.latest ?: 0
            val art = origin.art.ifEmpty { mine.firstOrNull()?.origin?.art.orEmpty() }
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.fillMaxWidth()) {
                    RoundButton(
                        SpottyFlyIcons.Back, stringResource(Res.string.spottyfly_broadcast_back),
                        Modifier.align(Alignment.TopStart), onClick = onBack,
                    )
                    Cover(art, Modifier.size(180.dp).align(Alignment.TopCenter))
                }
                Words(origin.title, 24, weight = FontWeight.ExtraBold, lines = 3)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SpottyFlySourceBadge(if (book) bookSource(origin.id) else "", size = 18.dp)
                    Words(origin.by, 13, color = muted, lines = 2)
                }
                if (followed == true && !book && latest > 0) Words(
                    stringResource(Res.string.spottyfly_auto_latest, latest), 12,
                    Modifier.clickable { settingAuto = true }, color = MillenniumTheme.colors.accent, lines = 2,
                )
                // Carries on with the one part way through, else the first not yet heard.
                val next = listed.filter { places[it.url]?.finished == false }.maxByOrNull { places[it.url]?.at ?: 0 }
                    ?: listed.firstOrNull { places[it.url]?.finished != true }
                    ?: listed.firstOrNull()
                val button = rememberCollectionPlayButton(listed.any { it.url == playingUrl }) {
                    if (next != null) play(listed, listed.indexOf(next))
                }
                SpottyFlyListRow(
                    finding = false,
                    onFind = null,
                    onMore = { more = true },
                    playing = button.playing,
                    onShuffle = null,
                    onPlay = button.onClick.takeIf { listed.isNotEmpty() },
                ) {
                    if (followed != null) RoundButton(
                        if (followed) SpottyFlyIcons.Liked else SpottyFlyIcons.Like,
                        stringResource(
                            if (followed) Res.string.spottyfly_broadcast_following else Res.string.spottyfly_broadcast_follow,
                        ),
                        tint = if (followed) MillenniumTheme.colors.accent else muted,
                        onClick = onFollow,
                    )
                    val missing = !downloadedOnly && all.any { it.url !in keptUrls }
                    if (going.isNotEmpty()) RoundButton(
                        SpottyFlyIcons.Stop, stringResource(Res.string.spottyfly_pod_stop), tint = MillenniumTheme.colors.accent,
                    ) { saving.stop(going) }
                    else if (missing || mine.isNotEmpty()) RoundButton(
                        SpottyFlyIcons.Download,
                        stringResource(if (missing) Res.string.spottyfly_pod_download_all else Res.string.spottyfly_pod_remove_all),
                        tint = if (missing) muted else MillenniumTheme.colors.accent,
                    ) { if (missing) keep(listed) else asking = true to mine.map { it.episode() } }
                }
            }
            if (going.isNotEmpty()) Note(stringResource(Res.string.spottyfly_pod_to_go, going.size))
            else if (full != null) Note(
                stringResource(
                    if (full == SpottyFlyFull.Limit) Res.string.spottyfly_pod_full_limit else Res.string.spottyfly_pod_full_phone
                )
            )
        }
        if (downloadedOnly) {
            if (all.isEmpty()) item { Note(stringResource(Res.string.spottyfly_pod_none_downloaded)) }
        } else status(answer, stringNone = Res.string.spottyfly_broadcast_none, retry = retry)
        if (found != null) {
            if (found.isEmpty() && all.isNotEmpty()) item { Note(stringResource(Res.string.spottyfly_pod_no_match)) }
            items(found) { episodeLine(it, found) }
        // Among the downloaded even one series keeps its heading, which is where it is removed.
        } else if (groups.size <= 1 && !(downloadedOnly && (groups.firstOrNull()?.season ?: 0) > 0)) {
            items(listed) { episodeLine(it, listed) }
        } else {
            val open = opened ?: setOf(groups.first().key)
            groups.forEach { group ->
                val isOpen = group.key in open
                item(key = "group ${group.key}") {
                    val there = group.episodes.count { it.url in keptUrls }
                    val going = waiting(group.episodes)
                    SpottyFlyFoldHeader(
                        groupName(group),
                        listOfNotNull(
                            pluralStringResource(what, group.episodes.size, group.episodes.size),
                            if (there > 0) stringResource(Res.string.spottyfly_pod_downloaded_count, there) else null,
                            if (going.isNotEmpty()) stringResource(Res.string.spottyfly_pod_to_go, going.size) else null,
                        ).joinToString("  •  "),
                        isOpen,
                        { opened = if (isOpen) open - group.key else open + group.key },
                    ) {
                        when {
                            going.isNotEmpty() -> RoundButton(
                                SpottyFlyIcons.Stop, stringResource(Res.string.spottyfly_pod_stop), iconSize = 18.dp,
                                tint = MillenniumTheme.colors.accent,
                            ) { saving.stop(going) }
                            there == group.episodes.size || (downloadedOnly && there > 0) -> RoundButton(
                                SpottyFlyIcons.Trash, stringResource(Res.string.spottyfly_download_remove), iconSize = 20.dp,
                                tint = MillenniumTheme.colors.muted,
                            ) { remove(group.episodes) }
                            else -> RoundButton(
                                SpottyFlyIcons.Download, download, iconSize = 22.dp, tint = MillenniumTheme.colors.muted,
                            ) { keep(group.episodes) }
                        }
                    }
                }
                if (isOpen) items(group.episodes) { episodeLine(it, listed, underSeries = group.season > 0) }
            }
        }
    }
    }

    if (more) SpottyFlySheet(origin.title, { more = false }) {
        if (!book && all.size > 1) DeviceRow(
            stringResource(Res.string.track_list_sort),
            stringResource(if (oldestFirst) Res.string.spottyfly_pod_oldest else Res.string.spottyfly_pod_newest),
        ) {
            more = false
            broadcast.oldestFirst(origin.id, !oldestFirst)
        }
        if (followed == true && !book) {
            val latest = saved.auto[origin.id]?.latest ?: 0
            DeviceRow(
                if (latest == 0) stringResource(Res.string.spottyfly_auto_off)
                else stringResource(Res.string.spottyfly_auto_latest, latest),
                null,
            ) {
                more = false
                settingAuto = true
            }
        }
        if (!downloadedOnly && all.any { it.url !in keptUrls }) DeviceRow(
            stringResource(Res.string.spottyfly_pod_download_all), null,
        ) {
            more = false
            keep(listed)
        }
        val played = mine.filter { places[it.url]?.finished == true }
        if (!book && played.isNotEmpty()) DeviceRow(stringResource(Res.string.spottyfly_pod_remove_played), null) {
            more = false
            remove(played.map { it.episode() })
        }
        if (mine.isNotEmpty()) DeviceRow(stringResource(Res.string.spottyfly_pod_remove_all), null) {
            more = false
            asking = true to mine.map { it.episode() }
        }
    }

    about?.let { episode ->
        EpisodeSheet(
            origin, episode, order[episode.url] ?: 0, numbering(episode), onDismiss = { about = null },
            play = {
                val among = found ?: listed
                play(among, among.indexOfFirst { it.url == episode.url }.coerceAtLeast(0))
            },
        )
    }

    if (settingAuto) AutoSheet(origin.id, onDismiss = { settingAuto = false })

    asking?.let { (removing, list) ->
        val count = pluralStringResource(what, list.size, list.size)
        val bytes = if (removing) list.sumOf { keptBytes[it.url] ?: 0 } else roughBytes(list)
        SpottyFlySheet(
            stringResource(
                if (removing) Res.string.spottyfly_pod_confirm_remove else Res.string.spottyfly_pod_confirm_download, count,
            ),
            { asking = null },
        ) {
            if (bytes > 0) Words(
                stringResource(
                    if (removing) Res.string.spottyfly_pod_confirm_free else Res.string.spottyfly_pod_confirm_size,
                    sizeText(bytes),
                ),
                14, Modifier.padding(vertical = 6.dp), lines = 4,
            )
            SpottyFlyActions(Modifier.padding(top = 8.dp)) {
                SpottyFlyAction(
                    if (removing) removeWord else download,
                    if (removing) SpottyFlyIcons.Trash else SpottyFlyIcons.Download,
                ) {
                    if (removing) saving.remove(list.map { it.url }.toSet())
                    else saving.keepAll(origin, list.map { it to (order[it.url] ?: 0) })
                    asking = null
                }
                SpottyFlyAction(stringResource(Res.string.spottyfly_cancel), SpottyFlyIcons.Close) { asking = null }
            }
        }
    }
}

/** What a podcast is about, read from its feed when asked for. */
@Composable
internal fun ShowSheet(
    show: Show,
    followed: Boolean,
    onFollow: () -> Unit,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
    broadcast: SpottyFlyBroadcast = koinInject(),
) {
    var attempt by remember { mutableIntStateOf(0) }
    var loading by remember(show.feed) { mutableStateOf(true) }
    var about by remember(show.feed) { mutableStateOf<ShowAbout?>(null) }
    LaunchedEffect(show.feed, attempt) {
        loading = true
        about = broadcast.about(show)
        loading = false
    }
    SpottyFlySheet(show.title, onDismiss) {
        val read = about
        val facts = listOfNotNull(
            show.author.takeIf { it.isNotEmpty() && it != show.title },
            read?.takeIf { it.episodes > 0 }?.let {
                pluralStringResource(Res.plurals.spottyfly_pod_episodes, it.episodes, it.episodes)
            },
            read?.latest?.takeIf { it.isNotEmpty() }?.let { stringResource(Res.string.spottyfly_pod_latest, it) },
        ).joinToString("  •  ")
        if (facts.isNotEmpty()) Words(facts, 13, color = MillenniumTheme.colors.muted, lines = 4)
        SpottyFlyActions(Modifier.padding(vertical = 10.dp)) {
            SpottyFlyAction(stringResource(Res.string.spottyfly_pod_open), SpottyFlyIcons.Rows) {
                onDismiss()
                onOpen()
            }
            SpottyFlyAction(
                stringResource(if (followed) Res.string.spottyfly_broadcast_following else Res.string.spottyfly_broadcast_follow),
                if (followed) SpottyFlyIcons.Check else SpottyFlyIcons.Add, onClick = onFollow,
            )
        }
        val muted = MillenniumTheme.colors.muted
        when {
            loading -> Words(stringResource(Res.string.spottyfly_broadcast_looking), 13, Modifier.padding(bottom = 16.dp), color = muted)
            read == null -> Words(
                stringResource(Res.string.spottyfly_pod_about_failed), 13,
                Modifier.fillMaxWidth().clickable { attempt++ }.padding(bottom = 16.dp), color = muted, lines = 3,
            )
            read.text.isEmpty() -> Words(stringResource(Res.string.spottyfly_pod_about_none), 13, Modifier.padding(bottom = 16.dp), color = muted)
            else -> Words(read.text, 14, Modifier.padding(bottom = 8.dp), lines = Int.MAX_VALUE)
        }
    }
}

/** What is said about one episode, with what can be done to it. */
@Composable
internal fun EpisodeSheet(
    origin: Origin,
    episode: Episode,
    /** Where it comes in its podcast or book. */
    order: Int,
    /** Its series and number, or whatever else places it. */
    place: String?,
    onDismiss: () -> Unit,
    play: () -> Unit,
    saving: SpottyFlyEpisodes = koinInject(),
    /** Anything else that can be done. */
    more: @Composable () -> Unit = {},
) {
    val kept by saving.kept.collectAsState()
    val fetching by saving.fetching.collectAsState()
    val download = stringResource(Res.string.spottyfly_menu_download)
    SpottyFlySheet(episode.title, onDismiss) {
        val facts = listOfNotNull(
            place, episode.date.ifEmpty { null },
            episode.seconds.takeIf { it > 0 }?.let { "${it / 60} min" },
        ).joinToString("  •  ")
        if (facts.isNotEmpty()) Words(facts, 13, color = MillenniumTheme.colors.muted, lines = 3)
        SpottyFlyActions(Modifier.padding(vertical = 10.dp)) {
            SpottyFlyAction(stringResource(Res.string.spottyfly_pod_play), SpottyFlyIcons.Play) {
                onDismiss()
                play()
            }
            when {
                kept.any { it.url == episode.url } -> SpottyFlyAction(
                    stringResource(Res.string.spottyfly_download_remove), SpottyFlyIcons.Trash,
                ) { saving.remove(setOf(episode.url)) }
                fetching[episode.url]?.failed == false -> SpottyFlyAction(
                    stringResource(Res.string.spottyfly_pod_stop), SpottyFlyIcons.Stop,
                ) { saving.stop(setOf(episode.url)) }
                else -> SpottyFlyAction(download, SpottyFlyIcons.Download) { saving.keep(origin, episode, order) }
            }
            more()
        }
        // A long description scrolls within the sheet.
        Words(episode.about, 14, Modifier.padding(bottom = 8.dp), lines = Int.MAX_VALUE)
    }
}

/** How many of a followed podcast's newest are downloaded by themselves. */
@Composable
private fun AutoSheet(
    feed: String,
    onDismiss: () -> Unit,
    broadcast: SpottyFlyBroadcast = koinInject(),
    auto: SpottyFlyAutoDownload = koinInject(),
    prefs: SpottyFlyPrefs = koinInject(),
) {
    val saved by broadcast.saved.collectAsState()
    val mobile by prefs.mobileDownloads.collectAsState()
    val wish = saved.auto[feed]
    val latest = wish?.latest ?: 0
    val tidy = wish?.tidy ?: true
    val off = stringResource(Res.string.spottyfly_auto_choice_off)
    SpottyFlySheet(stringResource(Res.string.spottyfly_auto_title), onDismiss) {
        // Picked here rather than from a menu, which doesn't sit well over a sheet.
        Words(stringResource(Res.string.spottyfly_auto_keep), 14, Modifier.padding(horizontal = 16.dp), weight = FontWeight.Medium)
        SpottyFlyActions(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            AUTO_CHOICES.forEach { choice ->
                SpottyFlySubChip(if (choice == 0) off else choice.toString(), latest == choice) { auto.change(feed, choice, tidy) }
            }
        }
        if (latest > 0) SwitchSettingCard(
            title = stringResource(Res.string.spottyfly_auto_tidy),
            subtitle = stringResource(Res.string.spottyfly_auto_tidy_help),
            checked = tidy,
            onCheckedChange = { auto.change(feed, latest, it) },
        )
        Note(stringResource(if (mobile) Res.string.spottyfly_auto_when else Res.string.spottyfly_auto_when_wifi))
        Note(stringResource(Res.string.spottyfly_auto_battery))
    }
}

private val EpisodeGroup.key get() = "$season/$year"

@Composable
private fun groupName(group: EpisodeGroup): String = when {
    group.season > 0 -> stringResource(Res.string.spottyfly_pod_series, group.season)
    group.year.isNotEmpty() -> group.year
    else -> stringResource(Res.string.spottyfly_pod_other)
}

/** "Series 86, episode 3", or as much of that as the feed says. */
@Composable
private fun numbering(episode: Episode): String? = when {
    episode.season > 0 && episode.number > 0 ->
        stringResource(Res.string.spottyfly_pod_series_episode, episode.season, episode.number)
    episode.season > 0 -> stringResource(Res.string.spottyfly_pod_series, episode.season)
    episode.number > 0 -> stringResource(Res.string.spottyfly_pod_episode, episode.number)
    else -> null
}

/** A short remark within a list. */
@Composable
internal fun Note(text: String) =
    Words(text, 13, Modifier.padding(horizontal = 16.dp, vertical = 10.dp), color = MillenniumTheme.colors.muted, lines = 3)

/** The button at the end of a line: an icon, or a few characters while something is being fetched. */
internal class RowMark(val icon: ImageVector?, val text: String = "", val description: String, val lit: Boolean = true)

/** Save it, how far the saving has got, or saved (tap to remove). */
@Composable
internal fun keepMark(kept: Boolean, fetching: Fetching?): RowMark {
    val save = stringResource(Res.string.spottyfly_menu_download)
    val remove = stringResource(Res.string.spottyfly_download_remove)
    return when {
        kept -> RowMark(SpottyFlyIcons.Check, description = remove)
        fetching == null -> RowMark(SpottyFlyIcons.Download, description = save, lit = false)
        fetching.failed -> RowMark(null, "!", save)
        else -> RowMark(null, fetching.percent?.let { "$it%" } ?: "…", save)
    }
}

@Composable
internal fun Line(
    title: String,
    detail: String,
    current: Boolean = false,
    mark: RowMark? = null,
    /** A cover's address, empty for one with no picture; null for a line that never has one. */
    art: String? = null,
    onMark: () -> Unit = {},
    /** A second line of detail, where one isn't enough to hold it all. */
    more: String = "",
    /** A further remark under the detail, such as the words that matched a search. */
    note: String = "",
    onInfo: (() -> Unit)? = null,
    /** Whose mark goes before the detail; blank for none. */
    source: String = "",
    onClick: () -> Unit,
) {
    val colors = MillenniumTheme.colors
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = rowSpace(6.dp)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (art != null) {
            Cover(art, Modifier.size(64.dp))
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Words(title, 16, color = if (current) colors.accent else colors.text, weight = FontWeight.Medium, lines = 2)
            if (detail.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                SpottyFlySourceBadge(source, Modifier.padding(end = 4.dp))
                Words(detail, 13, color = colors.muted, lines = 2)
            }
            if (more.isNotEmpty()) Words(more, 13, color = colors.muted, lines = 2)
            if (note.isNotEmpty()) Words(note, 12, color = colors.text, lines = 3)
        }
        if (onInfo != null) RoundButton(
            SpottyFlyIcons.Info, stringResource(Res.string.spottyfly_pod_info), iconSize = 20.dp, tint = colors.muted,
            onClick = onInfo,
        )
        if (mark?.icon != null) RoundButton(
            mark.icon, mark.description, iconSize = 22.dp,
            tint = if (mark.lit) colors.accent else colors.muted, onClick = onMark,
        ) else if (mark != null) Box(Modifier.clickable(onClick = onMark).padding(12.dp)) {
            Words(mark.text, 16, color = colors.accent)
        }
    }
}

/** A podcast, book or station: a [Line], or a cover in the grid. */
internal class Tile(
    val title: String,
    val detail: String,
    val art: String,
    val current: Boolean = false,
    val mark: RowMark? = null,
    val onMark: () -> Unit = {},
    /** Opens what there is to know about it; null where there is no such thing. */
    val onInfo: (() -> Unit)? = null,
    val source: String = "",
    val onClick: () -> Unit,
)

private const val ACROSS = 3

/** [tiles] as rows or, as in Library, a grid of covers, within a list that has headings of its own. */
internal fun LazyListScope.covers(tiles: List<Tile>, grid: Boolean) {
    if (!grid) {
        items(tiles) {
            Line(it.title, it.detail, it.current, it.mark, it.art, it.onMark, onInfo = it.onInfo, source = it.source, onClick = it.onClick)
        }
        return
    }
    itemsIndexed(tiles.chunked(ACROSS)) { _, row ->
        val colors = MillenniumTheme.colors
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            row.forEach { tile ->
                Column(Modifier.weight(1f).clickable(onClick = tile.onClick), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box {
                        Cover(tile.art, Modifier.fillMaxWidth().aspectRatio(1f))
                        tile.onInfo?.let { open ->
                            RoundButton(
                                SpottyFlyIcons.Info, stringResource(Res.string.spottyfly_pod_info),
                                Modifier.align(Alignment.TopEnd).padding(4.dp).background(colors.background.copy(alpha = 0.75f), CircleShape),
                                size = 32.dp, iconSize = 18.dp, tint = colors.text, onClick = open,
                            )
                        }
                        tile.mark?.icon?.let { icon ->
                            RoundButton(
                                icon, tile.mark.description,
                                Modifier.align(Alignment.TopEnd).padding(4.dp).background(colors.background.copy(alpha = 0.75f), CircleShape),
                                size = 32.dp, iconSize = 18.dp,
                                tint = if (tile.mark.lit) colors.accent else colors.text, onClick = tile.onMark,
                            )
                        }
                    }
                    Words(tile.title, 13, weight = FontWeight.Medium, color = if (tile.current) colors.accent else colors.text, lines = 2)
                    if (tile.detail.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                        SpottyFlySourceBadge(tile.source, Modifier.padding(end = 4.dp), 12.dp)
                        Words(tile.detail, 11, color = colors.muted, lines = 2)
                    }
                }
            }
            repeat(ACROSS - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

/** Where a book comes from: the listener's own library, or the free ones. */
internal fun bookSource(id: String) = if (id.startsWith(SHELF_ID)) SHELF_SOURCE_ID else FREE_BOOKS_ID
