/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.spotube.core.share.ShareService
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.audioplayer.AudioPlayerQueue
import org.spotube.spotube.core.audioplayer.QueueEntry
import org.spotube.spotube.modules.downloads.DownloadManager
import org.spotube.spotube.core.navigation.NavigationCommands
import org.spotube.spotube.core.navigation.Routes
import org.spotube.spotube.modules.saved_tracks.SavedTracksRepository
import org.spotube.spotube.modules.shell.LocalAppShellBottomInset
import spotube.composeapp.generated.resources.*

/** What another screen has asked the History, or Search, to show. */
internal class SpottyFlyHistoryRequest {
    val open = MutableStateFlow(false)
    val station = MutableStateFlow<String?>(null)
    val search = MutableStateFlow<String?>(null)
}

internal enum class HistoryFilter { All, Music, Radio, Liked }

internal fun historyShown(
    history: History, filter: HistoryFilter, station: String?, liked: Set<String>, query: String,
): List<Play> = history.plays.filter { play ->
    val song = history.songs[play.song] ?: return@filter false
    when (filter) {
        HistoryFilter.All -> true
        HistoryFilter.Music -> play.station.isEmpty()
        HistoryFilter.Radio -> play.station.isNotEmpty()
        HistoryFilter.Liked -> play.song in liked
    } && (station == null || play.station == station) &&
        (query.isBlank() || listOf(song.title, song.artists, play.station).any { it.contains(query, true) })
}

private fun local(at: Long): LocalDateTime =
    Instant.fromEpochMilliseconds(at).toLocalDateTime(TimeZone.currentSystemDefault())

private fun clock(at: Long): String =
    local(at).let { "${it.hour.toString().padStart(2, '0')}:${it.minute.toString().padStart(2, '0')}" }

/** "Today", "Yesterday", or the date, with the year only when it isn't this one. */
@Composable
internal fun dayName(day: LocalDate): String {
    val today = local(Clock.System.now().toEpochMilliseconds()).date
    return when (day) {
        today -> stringResource(Res.string.spottyfly_history_today)
        today.minus(1, DateTimeUnit.DAY) -> stringResource(Res.string.spottyfly_history_yesterday)
        else -> "${day.day} ${day.month.name.take(3).lowercase().replaceFirstChar(Char::uppercase)}" +
            if (day.year == today.year) "" else " ${day.year}"
    }
}

@Composable
internal fun dayName(at: Long): String = dayName(local(at).date)

internal fun HeardSong.queueEntry(): QueueEntry? = track?.let { QueueEntry.StreamingTrack(it, "") }
    ?: file?.let {
        QueueEntry.LocalTrack(name = it.name, artists = it.artists, duration = it.duration, album = it.album, url = it.path)
    }

/** The listening history, as the Library shows it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SpottyFlyHistoryRows(
    filter: HistoryFilter, station: String?, query: String, onClearStation: () -> Unit,
) {
    val colors = MillenniumTheme.colors
    val store: SpottyFlyHistory = koinInject()
    val queue: AudioPlayerQueue = koinInject()
    val playlists: SpottyFlyPlaylists = koinInject()
    val favourites: SavedTracksRepository = koinInject()
    val keeps: SpottyFlyRadioKeeps = koinInject()
    val history by store.history.collectAsState()
    val lists by playlists.playlists.collectAsState()
    val saved by favourites.savedTracksIdsFlow.collectAsState()
    val scope = rememberCoroutineScope()
    var menuFor by remember { mutableStateOf<Play?>(null) }
    var adding by remember { mutableStateOf<Pair<Play, MetadataTrack>?>(null) }
    val onRadioList = lists.firstOrNull { it.id == RADIO_PLAYLIST_ID }?.songs.orEmpty().mapTo(HashSet()) { it.track.id }
    val liked = saved + onRadioList
    val shown = remember(history, filter, station, liked, query) { historyShown(history, filter, station, liked, query) }
    val days = remember(shown) { shown.groupBy { local(it.at).date }.toList() }
    val likedName = stringResource(Res.string.spottyfly_liked_radio)

    fun play(song: HeardSong) {
        val entry = song.queueEntry() ?: return
        scope.launch { queue.load(listOf(entry), autoPlay = true) }
    }

    fun toggle(play: Play, id: String) {
        scope.launch {
            if (id in liked) {
                if (id in onRadioList) keeps.unlike(id)
                if (id in saved) favourites.toggleSavedTrack(id, true)
            } else if (play.station.isNotEmpty()) keeps.like(play, likedName)
            else favourites.toggleSavedTrack(id, false)
        }
    }

    if (station != null) Row(Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp)) {
        SpottyFlyAction(station, SpottyFlyIcons.Close, onClick = onClearStation)
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalAppShellBottomInset.current + 16.dp)) {
        if (shown.isEmpty()) item {
            Words(
                stringResource(
                    if (history.plays.isEmpty()) Res.string.spottyfly_history_empty else Res.string.spottyfly_history_none,
                ),
                14, Modifier.padding(16.dp), color = colors.muted, lines = 3,
            )
        }
        days.forEach { (day, plays) ->
            item(key = day.toString()) {
                Words(
                    dayName(day), 13, Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    weight = FontWeight.Bold, color = colors.muted,
                )
            }
            items(plays, key = { it.at }) { play ->
                val song = history.songs[play.song] ?: return@items
                Row(
                    Modifier.fillMaxWidth()
                        .combinedClickable(onClick = { play(song) }, onLongClick = { menuFor = play })
                        .padding(start = 16.dp, end = 8.dp, top = rowSpace(6.dp), bottom = rowSpace(6.dp)),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Cover(song.track?.art(), Modifier.size(48.dp))
                    Column(Modifier.weight(1f)) {
                        Words(song.title, 15, weight = FontWeight.Medium)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SpottyFlySourceBadge(
                                when {
                                    play.station.isNotEmpty() -> RADIO_SOURCE_ID
                                    song.file != null -> PHONE_SOURCE_ID
                                    else -> song.source
                                },
                                Modifier.padding(end = 4.dp), 13.dp,
                            )
                            Words(song.artists, 12, color = colors.muted)
                        }
                        if (play.station.isNotEmpty()) Words(play.station, 11, color = colors.accent)
                    }
                    Words(clock(play.at), 11, color = colors.muted)
                    if (song.track != null) {
                        val heart = play.song in liked
                        RoundButton(
                            if (heart) SpottyFlyIcons.Liked else SpottyFlyIcons.Like,
                            stringResource(if (heart) Res.string.spottyfly_menu_unlike else Res.string.spottyfly_menu_like),
                            size = 36.dp, iconSize = 20.dp, tint = if (heart) colors.accent else colors.muted,
                        ) { toggle(play, play.song) }
                    }
                    RoundButton(
                        SpottyFlyIcons.More, stringResource(Res.string.track_list_bulk_actions),
                        size = 36.dp, iconSize = 20.dp, tint = colors.muted,
                    ) { menuFor = play }
                }
            }
        }
    }

    menuFor?.let { play ->
        val song = history.songs[play.song]
        if (song != null) HistorySongMenu(
            play, song,
            onPlay = { play(song) },
            onAdd = { track -> adding = play to track },
            onClose = { menuFor = null },
        )
    }
    adding?.let { (play, track) ->
        AddSong(track, onAdded = { keeps.kept(play) }) { adding = null }
    }
}

@Composable
private fun HistorySongMenu(
    play: Play, song: HeardSong, onPlay: () -> Unit, onAdd: (MetadataTrack) -> Unit, onClose: () -> Unit,
) {
    val store: SpottyFlyHistory = koinInject()
    val queue: AudioPlayerQueue = koinInject()
    val downloads: DownloadManager = koinInject()
    val keeps: SpottyFlyRadioKeeps = koinInject()
    val navigation: NavigationCommands = koinInject()
    val radio: SpottyFlyRadio = koinInject()
    val share: ShareService = koinInject()
    val favourites: SavedTracksRepository = koinInject()
    val liked by favourites.savedTracksIdsFlow.collectAsState()
    val scope = rememberCoroutineScope()
    fun act(block: suspend () -> Unit) {
        scope.launch {
            block()
            onClose()
        }
    }
    SpottyFlySheet(song.title, onClose) {
        DeviceRow(stringResource(Res.string.spottyfly_play), null) { onPlay(); onClose() }
        DeviceRow(stringResource(Res.string.spottyfly_play_next), null) {
            act { song.queueEntry()?.let { queue.addAllAfterCurrent(listOf(it)) } }
        }
        DeviceRow(stringResource(Res.string.spottyfly_add_queue), null) { act { song.queueEntry()?.let { queue.addToQueue(it) } } }
        song.track?.let { track ->
            DeviceRow(stringResource(Res.string.spottyfly_menu_radio), null) { radio.start(track); onClose() }
            val isLiked = track.id in liked
            DeviceRow(stringResource(if (isLiked) Res.string.spottyfly_menu_unlike else Res.string.spottyfly_menu_like), null) {
                favourites.toggleSavedTrack(track.id, isLiked)
                onClose()
            }
            DeviceRow(stringResource(Res.string.spottyfly_menu_add_playlist), null) { onAdd(track); onClose() }
            DeviceRow(stringResource(Res.string.spottyfly_menu_download), null) {
                act {
                    downloads.enqueue(track)
                    keeps.kept(play)
                }
            }
            track.artists.firstOrNull { it.id.isNotBlank() }?.let { artist ->
                DeviceRow(stringResource(Res.string.spottyfly_menu_go_artist), artist.name) {
                    onClose()
                    navigation.navigateTo(Routes.Artist(artist.id))
                }
            }
            track.album?.let { album ->
                DeviceRow(stringResource(Res.string.player_go_to_album), album.title) {
                    onClose()
                    navigation.navigateTo(Routes.Album(album.id))
                }
            }
        }
        song.track?.externalUri?.takeIf { it.isNotBlank() }?.let { link ->
            DeviceRow(stringResource(Res.string.spottyfly_menu_share), null) { act { share.share(link, song.title) } }
        }
        DeviceRow(stringResource(Res.string.spottyfly_history_remove), null) { act { store.remove(play.at) } }
    }
}

/** What can be done with the history as a whole. */
@Composable
internal fun SpottyFlyHistoryMenu(onClose: () -> Unit) {
    val store: SpottyFlyHistory = koinInject()
    val scope = rememberCoroutineScope()
    var sure by remember { mutableStateOf(false) }
    SpottyFlySheet(stringResource(Res.string.spottyfly_history), onClose) {
        DeviceRow(
            stringResource(if (sure) Res.string.spottyfly_history_clear_sure else Res.string.spottyfly_history_clear), null,
        ) {
            if (sure) scope.launch {
                store.clear()
                onClose()
            } else sure = true
        }
        Words(
            stringResource(Res.string.spottyfly_history_about), 12, Modifier.padding(top = 8.dp),
            color = MillenniumTheme.colors.muted, lines = 4,
        )
    }
}
