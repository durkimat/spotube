/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.audioplayer.AudioPlayerQueue
import org.spotube.spotube.core.audioplayer.QueueEntry
import org.spotube.spotube.core.navigation.Routes
import org.spotube.spotube.core.ui.theming.AppIcon
import org.spotube.spotube.modules.saved_tracks.SavedTracksRepository
import org.spotube.spotube.modules.search.SearchRepository
import org.spotube.spotube.modules.shell.PlayerOptionsViewModel
import org.spotube.spotube.modules.shell.PlayerUiState
import org.spotube.spotube.modules.shell.SleepTimerWheel
import org.spotube.spotube.modules.shell.formatPlayerTime
import org.spotube.spotube.modules.downloads.DownloadManager
import kotlin.time.Duration.Companion.milliseconds
import spotube.composeapp.generated.resources.*

internal fun MetadataTrack.art(): String? =
    album?.thumbnails?.firstOrNull()?.url ?: thumbnails?.firstOrNull()?.url

/** The station's song if it was recognised, else the station's own name, marked as live. */
@Composable
internal fun SpottyFlyRadioArt(station: String, match: MetadataTrack?, modifier: Modifier) {
    val colors = MillenniumTheme.colors
    Box(modifier.clip(RoundedCornerShape(8.dp))) {
        if (match?.art() != null) Cover(match.art(), Modifier.fillMaxSize(), RoundedCornerShape(8.dp))
        else Box(
            Modifier.fillMaxSize().background(colors.raised).padding(24.dp),
            contentAlignment = Alignment.Center,
        ) { Words(station, 32, weight = FontWeight.ExtraBold, lines = 4) }
        Row(
            Modifier.padding(12.dp).background(colors.background.copy(alpha = 0.75f), CircleShape)
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(Modifier.size(8.dp).background(colors.accent, CircleShape))
            Words(stringResource(Res.string.spottyfly_on_air_live), 11, color = colors.accent, weight = FontWeight.Bold)
        }
    }
}

/** Whether the station's song is liked, and what tapping its heart does. */
private class RadioLike(val liked: Boolean, val toggle: (onAdded: () -> Unit) -> Unit)

@Composable
private fun rememberRadioLike(station: String, onAir: OnAir?): RadioLike? {
    val playlists: SpottyFlyPlaylists = koinInject()
    val favourites: SavedTracksRepository = koinInject()
    val keeps: SpottyFlyRadioKeeps = koinInject()
    val lists by playlists.playlists.collectAsState()
    val saved by favourites.savedTracksIdsFlow.collectAsState()
    val scope = rememberCoroutineScope()
    val likedName = stringResource(Res.string.spottyfly_liked_radio)
    val match = onAir?.match ?: return null
    val onRadioList = lists.firstOrNull { it.id == RADIO_PLAYLIST_ID }?.songs.orEmpty().any { it.track.id == match.id }
    val liked = onRadioList || match.id in saved
    return RadioLike(liked) { onAdded ->
        scope.launch {
            if (liked) {
                if (onRadioList) keeps.unlike(match.id)
                if (match.id in saved) favourites.toggleSavedTrack(match.id, true)
            } else {
                keeps.like(keeps.heard(match, station, onAir.said), likedName)
                onAdded()
            }
        }
    }
}

/** The heart beside a station's name: keeps it among your stations, as the heart in the list does. */
@Composable
internal fun SpottyFlyStationHeart(entry: QueueEntry.LocalTrack) {
    val broadcast: SpottyFlyBroadcast = koinInject()
    val saved by broadcast.saved.collectAsState()
    val liked = saved.stations.any { it.url == entry.url }
    SpottyFlyLikeButton(
        liked = liked,
        enabled = true,
        description = stringResource(if (liked) Res.string.spottyfly_menu_unlike else Res.string.spottyfly_menu_like),
    ) { broadcast.toggle(stationOf(entry)) }
}

/** The small player's picture for a station: its own, else the song's, else the music note. */
@Composable
internal fun SpottyFlyRadioCover(entry: QueueEntry.LocalTrack, modifier: Modifier, shape: Shape) {
    val onAir: SpottyFlyOnAir = koinInject()
    val now by onAir.now.collectAsState()
    val station = entry.art.orEmpty()
    var broken by remember(station) { mutableStateOf(false) }
    val song = now?.takeIf { it.url == entry.url }?.match?.art()
    Cover(if (station.isNotEmpty() && !broken) station else song, modifier, shape) { broken = true }
}

/** The player's controls for a live station: what is on, what can be done with it, and other stations. */
@Composable
internal fun ColumnScope.SpottyFlyRadioControls(
    onAir: OnAir?,
    state: PlayerUiState,
    isJamGuest: Boolean,
    onPlayPause: () -> Unit,
    onOpen: (Routes) -> Unit,
    onEqualizer: () -> Unit,
) {
    val colors = MillenniumTheme.colors
    val broadcast: SpottyFlyBroadcast = koinInject()
    val queue: AudioPlayerQueue = koinInject()
    val keeps: SpottyFlyRadioKeeps = koinInject()
    val downloads: DownloadManager = koinInject()
    val request: SpottyFlyHistoryRequest = koinInject()
    val options: PlayerOptionsViewModel = koinViewModel()
    val optionsState by options.uiState.collectAsState()
    val saved by broadcast.saved.collectAsState()
    val scope = rememberCoroutineScope()
    val current = state.currentQueueEntry as? QueueEntry.LocalTrack ?: return
    val station = current.name
    val match = onAir?.match
    val said = onAir?.said.orEmpty()
    var adding by remember { mutableStateOf<MetadataTrack?>(null) }
    var choosing by remember { mutableStateOf(false) }
    var sleeping by remember { mutableStateOf(false) }
    var added by remember { mutableStateOf(false) }
    LaunchedEffect(added) {
        if (added) {
            delay(2_500)
            added = false
        }
    }
    val like = rememberRadioLike(station, onAir)
    val isLiked = like?.liked == true

    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Words(match?.title ?: station, 22, weight = FontWeight.ExtraBold, lines = 2)
            val by = match?.artists?.joinToString { it.name } ?: said.ifEmpty { state.artists }
            Words(by, 15, color = colors.muted, lines = 2)
            val note = when {
                match != null -> stringResource(Res.string.spottyfly_on_air_matched, said)
                onAir?.looking == true -> stringResource(Res.string.spottyfly_on_air_looking)
                said.isNotEmpty() -> stringResource(Res.string.spottyfly_on_air_none)
                else -> null
            }
            if (note != null) Words(note, 12, color = if (match != null) colors.accent else colors.muted, lines = 3)
        }
        RoundButton(SpottyFlyIcons.More, stringResource(Res.string.player_options_content_description)) {
            if (said.isNotEmpty()) choosing = true else onEqualizer()
        }
    }

    if (match != null) {
        // Wraps onto a second line rather than cutting a word off on a narrow screen or with large text.
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RoundButton(
                if (isLiked) SpottyFlyIcons.Liked else SpottyFlyIcons.Like,
                stringResource(if (isLiked) Res.string.spottyfly_menu_unlike else Res.string.spottyfly_menu_like),
                Modifier.playerGlass(RoundedCornerShape(22.dp), colors.raised),
                tint = if (isLiked) colors.accent else colors.text,
            ) { like?.toggle { added = true } }
            RadioPill(SpottyFlyIcons.Add, stringResource(Res.string.spottyfly_on_air_playlist)) { adding = match }
            RadioPill(SpottyFlyIcons.Download, stringResource(Res.string.spottyfly_menu_download)) {
                scope.launch {
                    val play = keeps.heard(match, station, said)
                    downloads.enqueue(match)
                    keeps.kept(play)
                }
            }
        }
    } else if (said.isNotEmpty() && onAir?.looking != true) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            RadioPill(SpottyFlyIcons.Find, stringResource(Res.string.spottyfly_on_air_search)) {
                request.search.value = said
                onOpen(Routes.Search)
            }
        }
    }

    /** The next of your own stations, [by] places along. */
    fun tune(by: Int) {
        val stations = saved.stations
        val at = stations.indexOfFirst { it.url == current.url }
        val next = if (at < 0) stations.firstOrNull() else stations[(at + by).mod(stations.size)]
        if (next != null) scope.launch { queue.load(listOf(radioEntry(next)), autoPlay = true) }
    }
    val others = !isJamGuest && saved.stations.any { it.url != current.url }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Row(
            Modifier.width(270.dp).playerGlass(RoundedCornerShape(44.dp), colors.raised).padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RoundButton(
                SpottyFlyIcons.Previous, stringResource(Res.string.spottyfly_on_air_previous),
                size = 56.dp, iconSize = 32.dp, enabled = others,
            ) { tune(-1) }
            val going = state.isPlaying || state.isBuffering
            RoundButton(
                if (going) SpottyFlyIcons.Stop else SpottyFlyIcons.Play,
                stringResource(if (going) Res.string.spottyfly_on_air_stop else Res.string.player_play_content_description),
                size = 68.dp, iconSize = 30.dp, background = colors.accent, tint = colors.background,
                onClick = onPlayPause,
            )
            RoundButton(
                SpottyFlyIcons.Next, stringResource(Res.string.spottyfly_on_air_next),
                size = 56.dp, iconSize = 32.dp, enabled = others,
            ) { tune(1) }
        }
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
        RadioPill(SpottyFlyIcons.Clock, stringResource(Res.string.spottyfly_on_air_earlier)) {
            request.station.value = station
            request.open.value = true
            onOpen(Routes.Library)
        }
        val left = optionsState.sleepTimerRemainingMs
        RadioPill(
            SpottyFlyIcons.Moon,
            left?.let { formatPlayerTime(it.milliseconds) } ?: stringResource(Res.string.spottyfly_on_air_sleep),
            marked = left != null,
        ) { sleeping = true }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        SpottyFlyDevicesButton()
        Spacer(Modifier.weight(1f))
        if (added) Box(Modifier.background(colors.text, CircleShape).padding(horizontal = 16.dp, vertical = 10.dp)) {
            Words(stringResource(Res.string.spottyfly_liked_radio_added), 13, color = colors.background, weight = FontWeight.Bold)
        }
    }

    adding?.let { track ->
        val play = remember(track.id) { mutableStateOf<Play?>(null) }
        LaunchedEffect(track.id) { play.value = keeps.heard(track, station, said) }
        AddSong(track, onAdded = { play.value?.let { keeps.kept(it) } }) { adding = null }
    }
    if (choosing) SpottyFlyWhichSong(
        said, match?.id,
        onPick = { right -> scope.launch { pick(keeps, onAir, match, said, right) } },
        onEqualizer = onEqualizer,
        onDismiss = { choosing = false },
    )
    if (sleeping) SpottyFlySheet(stringResource(Res.string.player_sleep_timer), { sleeping = false }) {
        SleepTimerWheel(optionsState.sleepTimerMinutes, options::updateSleepTimerMinutes)
        Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
            FilterChip(stringResource(Res.string.spottyfly_spoken_sleep_start), true) {
                options.startSleepTimer()
                sleeping = false
            }
        }
        if (optionsState.sleepTimerRemainingMs != null) {
            DeviceRow(stringResource(Res.string.spottyfly_spoken_sleep_cancel), null) {
                options.cancelSleepTimer()
                sleeping = false
            }
        }
    }
}

/** Puts right what the station's words were taken to mean. */
private suspend fun pick(
    keeps: SpottyFlyRadioKeeps, onAir: OnAir?, wrong: MetadataTrack?, said: String, right: MetadataTrack?,
) {
    // With nothing matched before, there are no lists to correct: only what is on screen.
    keeps.correct(wrong?.id.orEmpty(), onAir?.said ?: said, right)
}

@Composable
private fun RadioPill(icon: ImageVector, label: String, marked: Boolean = false, onClick: () -> Unit) {
    val colors = MillenniumTheme.colors
    val tint = if (marked) colors.accent else colors.text
    Row(
        Modifier.playerGlass(RoundedCornerShape(50), colors.raised).clip(RoundedCornerShape(50)).clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(icon, null, Modifier.size(20.dp), tint = tint)
        Words(label, 13, weight = FontWeight.Bold, color = tint)
    }
}

/** The songs that a station's words might have meant. */
@Composable
internal fun SpottyFlyWhichSong(
    said: String,
    currentId: String?,
    onPick: (MetadataTrack?) -> Unit,
    onDismiss: () -> Unit,
    onEqualizer: (() -> Unit)? = null,
) {
    val search: SearchRepository = koinInject()
    val colors = MillenniumTheme.colors
    val found by produceState<List<MetadataTrack>?>(null, said) {
        // Some catalogues only search titles, and the title may be written first or second.
        val ways = radioWanted(said)
        val queries = ways.map { "${it.title} ${it.artist}" }.take(1) + ways.map { it.title }
        val songs = LinkedHashMap<String, MetadataTrack>()
        for (query in queries.ifEmpty { listOf(said) }) {
            try {
                search.searchTracks(query).items.forEach { songs.getOrPut(it.data.id) { it.data } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Offering fewer is better than failing.
            }
            if (songs.size >= 5) break
        }
        value = songs.values.take(5)
    }
    SpottyFlySheet(stringResource(Res.string.spottyfly_which_song), onDismiss) {
        Words(stringResource(Res.string.spottyfly_which_song_said, said), 13, color = colors.muted, lines = 5)
        val shown = found
        if (shown == null) Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { SpottyFlySpinner() }
        else shown.forEach { track ->
            Row(
                Modifier.fillMaxWidth().clickable { onPick(track); onDismiss() }.padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Cover(track.art(), Modifier.size(48.dp))
                Column(Modifier.weight(1f)) {
                    Words(track.title, 15, weight = FontWeight.Medium)
                    Words(
                        listOfNotNull(track.artists.joinToString { it.name }, track.album?.title).joinToString(" · "),
                        12, color = colors.muted,
                    )
                }
                if (track.id == currentId) AppIcon(SpottyFlyIcons.Check, null, Modifier.size(20.dp), tint = colors.accent)
            }
        }
        DeviceRow(stringResource(Res.string.spottyfly_which_song_none), null) {
            onPick(null)
            onDismiss()
        }
        if (onEqualizer != null) DeviceRow(stringResource(Res.string.player_equalizer), null) {
            onDismiss()
            onEqualizer()
        }
    }
}
