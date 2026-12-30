/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.audioplayer.AudioPlayerQueue
import org.spotube.spotube.core.audioplayer.QueueEntry
import org.spotube.spotube.modules.downloads.DownloadManager
import org.spotube.spotube.modules.downloads.DownloadStatus
import org.spotube.spotube.modules.downloads.DownloadedTracks
import org.spotube.spotube.core.navigation.NavigationCommands
import org.spotube.spotube.core.navigation.Routes
import org.spotube.spotube.core.share.ShareService
import org.spotube.spotube.core.ui.theming.AppIcon
import org.spotube.spotube.modules.saved_tracks.SavedTracksRepository
import org.spotube.spotube.modules.settings.SettingsRepository
import org.spotube.spotube.modules.shell.PlayerOptionsUiState
import spotube.composeapp.generated.resources.*

/**
 * The playing screen's menu. It leaves out what that screen already has: liking, the queue,
 * devices, the source, the artist and starting a radio.
 */
@Composable
internal fun SpottyFlyPlayerMenu(
    track: MetadataTrack?,
    download: DownloadStatus?,
    options: PlayerOptionsUiState,
    onClose: () -> Unit,
    onSleepTimer: () -> Unit,
    onEqualizer: () -> Unit,
    onDetails: () -> Unit,
    onAlbum: (String) -> Unit,
) {
    val settings: SettingsRepository = koinInject()
    val downloads: DownloadManager = koinInject()
    val share: ShareService = koinInject()
    val files: DownloadedTracks = koinInject()
    val kept by produceState(false, track?.id, download) {
        value = track != null && files.find(track.id, track) != null
    }
    val downloaded = kept || download == DownloadStatus.Completed
    val saved by settings.userSettings.collectAsState()
    val scope = rememberCoroutineScope()
    var choosing by remember { mutableStateOf<MetadataTrack?>(null) }
    fun then(action: () -> Unit) {
        onClose()
        action()
    }

    Column(
        Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (track != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MenuButton(SpottyFlyIcons.Add, stringResource(Res.string.spottyfly_menu_add_playlist), Modifier.weight(1f)) {
                    choosing = track
                }
                MenuButton(
                    if (downloaded) SpottyFlyIcons.Check else SpottyFlyIcons.Download,
                    stringResource(
                        when {
                            downloaded -> Res.string.spottyfly_menu_downloaded
                            download == DownloadStatus.Queued || download is DownloadStatus.Downloading -> Res.string.spottyfly_menu_downloading
                            else -> Res.string.spottyfly_menu_download
                        }
                    ),
                    Modifier.weight(1f),
                    enabled = !downloaded && (download == null || download is DownloadStatus.Failed || download == DownloadStatus.Cancelled),
                ) { scope.launch { downloads.enqueue(track) } }
                val link = track.externalUri?.takeIf { it.isNotBlank() }
                if (link != null) MenuButton(SpottyFlyIcons.Share, stringResource(Res.string.spottyfly_menu_share), Modifier.weight(1f)) {
                    then { scope.launch { share.share(link, track.title) } }
                }
            }
        }
        MenuGroup {
            track?.album?.let { album ->
                MenuRow(SpottyFlyIcons.Record, stringResource(Res.string.player_go_to_album), album.title) {
                    then { onAlbum(album.id) }
                }
            }
            val left = options.sleepTimerRemainingMs
            MenuRow(
                SpottyFlyIcons.Clock, stringResource(Res.string.player_sleep_timer),
                when {
                    options.sleepAtEndOfSong -> stringResource(Res.string.spottyfly_menu_sleep_song)
                    left != null -> stringResource(Res.string.spottyfly_menu_sleep_left, clockTime(left))
                    else -> null
                },
            ) { then(onSleepTimer) }
            MenuRow(
                SpottyFlyIcons.Sliders, stringResource(Res.string.player_equalizer),
                stringResource(if (saved.equalizer.enabled) Res.string.spottyfly_menu_eq_on else Res.string.spottyfly_menu_eq_off),
            ) { then(onEqualizer) }
            if (track != null) {
                MenuRow(SpottyFlyIcons.More, stringResource(Res.string.player_track_details), null) { then(onDetails) }
            }
        }
    }

    choosing?.let { chosen -> AddSong(chosen) { choosing = null; onClose() } }
}

/** Everything that can be done with a song that isn't on a list page: Library > Songs and the listener's playlists. */
@Composable
internal fun SpottyFlyOwnSongMenu(track: MetadataTrack, onRemove: (() -> Unit)? = null, onClose: () -> Unit) {
    val queue: AudioPlayerQueue = koinInject()
    val radio: SpottyFlyRadio = koinInject()
    val favourites: SavedTracksRepository = koinInject()
    val downloads: DownloadManager = koinInject()
    val navigation: NavigationCommands = koinInject()
    val files: DownloadedTracks = koinInject()
    val downloaded by produceState(false, track.id) { value = files.find(track.id, track) != null }
    val share: ShareService = koinInject()
    val liked by favourites.savedTracksIdsFlow.collectAsState()
    val scope = rememberCoroutineScope()
    var choosing by remember { mutableStateOf(false) }
    val entry = QueueEntry.StreamingTrack(track, "")
    fun act(block: suspend () -> Unit) {
        scope.launch { block() }
        onClose()
    }

    var copying by remember { mutableStateOf(false) }
    val holyCopy = rememberHolyCopyFor(track)
    if (copying) {
        SpottyFlyHolyCopySheet(track.title, listOf(track), askFirst = false, onClose = onClose)
        return
    }
    // The sheet stays composed behind the chooser, so that what it starts is not cancelled with it.
    if (choosing) {
        AddSong(track, done = onClose)
        return
    }
    SpottyFlySheet(track.title, onClose) {
        DeviceRow(stringResource(Res.string.spottyfly_play_next), null) { act { queue.addAllAfterCurrent(listOf(entry)) } }
        DeviceRow(stringResource(Res.string.spottyfly_add_queue), null) { act { queue.addToQueue(entry) } }
        DeviceRow(stringResource(Res.string.spottyfly_menu_radio), null) { radio.start(track); onClose() }
        val isLiked = track.id in liked
        DeviceRow(stringResource(if (isLiked) Res.string.spottyfly_menu_unlike else Res.string.spottyfly_menu_like), null) {
            favourites.toggleSavedTrack(track.id, isLiked)
            onClose()
        }
        DeviceRow(stringResource(Res.string.spottyfly_menu_add_playlist), null) { choosing = true }
        if (onRemove != null) DeviceRow(stringResource(Res.string.spottyfly_own_remove_song), null) {
            onRemove()
            onClose()
        }
        DeviceRow(
            stringResource(if (downloaded) Res.string.spottyfly_menu_downloaded else Res.string.spottyfly_menu_download), null,
        ) { if (!downloaded) act { downloads.enqueue(track) } }
        if (holyCopy) DeviceRow(stringResource(Res.string.spottyfly_holy_copy), null) { copying = true }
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
        track.externalUri?.takeIf { it.isNotBlank() }?.let { link ->
            DeviceRow(stringResource(Res.string.spottyfly_menu_share), null) { act { share.share(link, track.title) } }
        }
    }
}

/** Puts one song into a playlist, the listener's own or an account's. */
@Composable
internal fun AddSong(track: MetadataTrack, onAdded: suspend () -> Unit = {}, done: () -> Unit) {
    val sourceOf: SpottyFlySourceOf = koinInject()
    val adder = rememberAdder()
    var chosen by remember { mutableStateOf(false) }
    SpottyFlyAddToPlaylist(onDismiss = { if (!chosen) done() }) { id ->
        chosen = true
        spottyFlyChange {
            adder(id, listOf(OwnSong(track, sourceOf(track.id)))) {
                onAdded()
                done()
            }
        }
    }
}

private fun clockTime(millis: Long): String {
    val seconds = millis / 1000
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}

@Composable
private fun MenuButton(
    icon: ImageVector,
    label: String,
    modifier: Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val colors = MillenniumTheme.colors
    val tint = if (enabled) colors.text else colors.muted
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).background(colors.text.copy(alpha = 0.08f))
            .clickable(enabled = enabled, onClick = onClick).padding(vertical = 14.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        AppIcon(icon, null, Modifier.size(24.dp), tint = tint)
        Words(label, 12, color = tint, weight = FontWeight.Medium)
    }
}

@Composable
private fun MenuGroup(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(MillenniumTheme.colors.text.copy(alpha = 0.08f)),
    ) { content() }
}

@Composable
private fun MenuRow(icon: ImageVector, label: String, detail: String?, onClick: () -> Unit) {
    val colors = MillenniumTheme.colors
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(icon, null, Modifier.size(22.dp), tint = colors.text)
        Words(label, 15, Modifier.weight(1f), weight = FontWeight.Medium)
        if (detail != null) Words(detail, 13, Modifier.widthIn(max = 180.dp), color = colors.muted)
    }
}
