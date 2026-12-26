/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import io.github.vinceglb.filekit.dialogs.FileKitType
import io.github.vinceglb.filekit.dialogs.compose.rememberFilePickerLauncher
import io.github.vinceglb.filekit.readBytes
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.millennium.composables.MillenniumTextField
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.spotube.core.audioplayer.AudioPlayerQueue
import org.spotube.spotube.core.audioplayer.QueueCollectionEntry
import org.spotube.spotube.core.audioplayer.QueueEntry
import org.spotube.spotube.core.navigation.NavigationCommands
import org.spotube.spotube.core.navigation.Routes
import org.spotube.spotube.core.playback.CollectionPlaybackHelper
import org.spotube.spotube.core.remote.RemoteCollectionType
import org.spotube.spotube.modules.library.local.encodeLocalCoverThumbnail
import org.spotube.spotube.modules.shell.LocalAppShellBottomInset
import spotube.composeapp.generated.resources.*

/** A chosen picture, or else the first song's cover. */
internal fun ownCover(playlists: SpottyFlyPlaylists, playlist: OwnPlaylist): String? =
    playlists.picturePath(playlist)
        ?: playlist.songs.firstNotNullOfOrNull { it.track.album?.thumbnails?.firstOrNull()?.url }

/** One of the listener's own playlists. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SpottyFlyOwnPlaylistPage(id: String) {
    val store: SpottyFlyPlaylists = koinInject()
    val queue: AudioPlayerQueue = koinInject()
    val downloader: SpottyFlyDownloader = koinInject()
    val navigation: NavigationCommands = koinInject()
    val shelves: SpottyFlyShelves = koinInject()
    val all by store.playlists.collectAsState()
    val marked by downloader.lists.collectAsState()
    val scope = rememberCoroutineScope()
    val colors = MillenniumTheme.colors
    var editing by remember(id) { mutableStateOf(false) }
    var menuFor by remember(id) { mutableStateOf<OwnSong?>(null) }
    val playlist = all.firstOrNull { it.id == id }
    val songs = playlist?.songs.orEmpty()
    val tracks = songs.map { it.track }
    val list = SpottyFlyListId(SpottyFlyListKind.Playlist, id)
    val downloading = marked.any { it.list == list }
    val cover = playlist?.let { ownCover(store, it) }

    // A song added to a downloaded playlist is downloaded too.
    LaunchedEffect(downloading, tracks, playlist?.name) {
        if (!downloading || playlist == null) return@LaunchedEffect
        downloader.describe(list, playlist.name, cover.orEmpty())
        downloader.addSongs(list, tracks)
    }

    fun play(from: Int, shuffle: Boolean = false) {
        if (tracks.isEmpty()) return
        val order = if (shuffle) tracks.shuffled() else tracks
        val entry = QueueCollectionEntry.Playlist(id)
        shelves.played(entry)
        scope.launch {
            queue.load(
                order.map { QueueEntry.StreamingTrack(it, "") },
                autoPlay = true, startPosition = from, collectionEntry = entry,
            )
        }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalAppShellBottomInset.current + 16.dp)) {
        item {
            SpottyFlyPageBar(playlist?.name.orEmpty(), solid = true, playing = false, onPlay = null)
            if (playlist == null) return@item
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Cover(cover, Modifier.size(180.dp).align(Alignment.CenterHorizontally))
                Words(playlist.name, 24, weight = FontWeight.ExtraBold, lines = 2)
                if (playlist.description.isNotBlank()) Words(playlist.description, 13, color = colors.muted, lines = 3)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SpottyFlySourceBadge(OWN_SOURCE_ID, size = 18.dp)
                    Words(
                        stringResource(Res.string.spottyfly_yours) + " • " +
                            stringResource(Res.string.spottyfly_song_count, songs.size),
                        13, color = colors.muted,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(stringResource(Res.string.spottyfly_play), false) { play(0) }
                    FilterChip(stringResource(Res.string.spottyfly_shuffle), false) { play(0, shuffle = true) }
                    FilterChip(
                        stringResource(if (downloading) Res.string.spottyfly_download_remove else Res.string.spottyfly_download_all),
                        downloading,
                    ) {
                        if (downloading) downloader.launchTurnOff(list)
                        else if (tracks.isNotEmpty()) {
                            scope.launch { downloader.turnOn(list, tracks, playlist.name, cover.orEmpty()) }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(stringResource(Res.string.spottyfly_add_songs), false) { navigation.navigateTo(Routes.Search) }
                    FilterChip(stringResource(Res.string.spottyfly_edit), false) { editing = true }
                }
                if (songs.isEmpty()) Words(
                    stringResource(Res.string.spottyfly_own_empty), 14, color = colors.muted, lines = 4,
                )
            }
        }
        itemsIndexed(songs, key = { _, song -> song.track.id }) { index, song ->
            val track = song.track
            SpottyFlySwipeToQueue(true, { scope.launch { queue.addToQueue(QueueEntry.StreamingTrack(track, "")) } }) {
                Row(
                    Modifier.fillMaxWidth()
                        .combinedClickable(onClick = { play(index) }, onLongClick = { menuFor = song })
                        .padding(horizontal = 16.dp, vertical = rowSpace(6.dp)),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Cover(track.album?.thumbnails?.firstOrNull()?.url, Modifier.size(48.dp))
                    Column(Modifier.weight(1f)) {
                        Words(track.title, 15, weight = FontWeight.Medium)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SpottyFlySourceBadge(song.source, Modifier.padding(end = 4.dp), 13.dp)
                            SpottyFlyDownloadBadge(track)
                            Words(track.artists.joinToString { it.name }, 12, color = colors.muted)
                        }
                    }
                    RoundButton(SpottyFlyIcons.More, stringResource(Res.string.track_list_bulk_actions), tint = colors.muted) {
                        menuFor = song
                    }
                }
            }
        }
    }

    menuFor?.let { song ->
        val entry = QueueEntry.StreamingTrack(song.track, "")
        fun act(block: suspend () -> Unit) {
            scope.launch { block() }
            menuFor = null
        }
        SpottyFlySheet(song.track.title, { menuFor = null }) {
            DeviceRow(stringResource(Res.string.spottyfly_play_next), null) { act { queue.addAllAfterCurrent(listOf(entry)) } }
            DeviceRow(stringResource(Res.string.spottyfly_add_queue), null) { act { queue.addToQueue(entry) } }
            DeviceRow(stringResource(Res.string.spottyfly_own_remove_song), null) {
                act { store.remove(id, listOf(song.track.id)) }
            }
        }
    }

    if (editing && playlist != null) EditSheet(store, playlist, onDismiss = { editing = false }) {
        editing = false
        navigation.pop()
        scope.launch {
            downloader.launchTurnOff(list)
            store.delete(id)
        }
    }
}

@Composable
private fun EditSheet(store: SpottyFlyPlaylists, playlist: OwnPlaylist, onDismiss: () -> Unit, onDelete: () -> Unit) {
    val scope = rememberCoroutineScope()
    val name = rememberTextFieldState(playlist.name)
    val description = rememberTextFieldState(playlist.description)
    var sure by remember { mutableStateOf(false) }
    val picker = rememberFilePickerLauncher(type = FileKitType.Image) { file ->
        if (file != null) scope.launch {
            encodeLocalCoverThumbnail(file.readBytes())?.let { store.edit(playlist.id, picture = it) }
        }
    }
    SpottyFlySheet(stringResource(Res.string.spottyfly_edit), onDismiss, typing = true) {
        MillenniumTextField(state = name, placeholder = stringResource(Res.string.spottyfly_own_name), modifier = Modifier.fillMaxWidth())
        Box(Modifier.padding(top = 8.dp)) {
            MillenniumTextField(
                state = description,
                placeholder = stringResource(Res.string.spottyfly_own_description),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Row(Modifier.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(stringResource(Res.string.spottyfly_choose_picture), false) { picker.launch() }
            FilterChip(stringResource(Res.string.spottyfly_save_changes), true) {
                scope.launch {
                    store.edit(playlist.id, name.text.toString(), description.text.toString())
                    onDismiss()
                }
            }
        }
        DeviceRow(stringResource(if (sure) Res.string.spottyfly_own_delete_confirm else Res.string.spottyfly_own_delete), null) {
            if (sure) onDelete() else sure = true
        }
    }
}

/** Asks for a name and makes a playlist of the listener's own. */
@Composable
internal fun SpottyFlyNewPlaylist(onDismiss: () -> Unit, onMade: (OwnPlaylist) -> Unit) {
    val store: SpottyFlyPlaylists = koinInject()
    val scope = rememberCoroutineScope()
    val name = rememberTextFieldState()
    var making by remember { mutableStateOf(false) }
    SpottyFlySheet(stringResource(Res.string.spottyfly_own_new), onDismiss, typing = true) {
        Words(
            stringResource(Res.string.spottyfly_own_about), 13, Modifier.padding(bottom = 8.dp),
            color = MillenniumTheme.colors.muted, lines = 3,
        )
        MillenniumTextField(state = name, placeholder = stringResource(Res.string.spottyfly_own_name), modifier = Modifier.fillMaxWidth())
        Box(Modifier.padding(top = 12.dp)) {
            FilterChip(stringResource(Res.string.spottyfly_folder_create), true) {
                val typed = name.text.toString().trim()
                if (typed.isNotEmpty() && !making) {
                    making = true
                    scope.launch {
                        onMade(store.create(typed))
                    }
                }
            }
        }
    }
}

/** Makes a playlist of the listener's own from all the songs of a playlist or album. */
@Composable
internal fun rememberCopier(): suspend (album: Boolean, id: String, name: String) -> Unit {
    val store: SpottyFlyPlaylists = koinInject()
    val playback: CollectionPlaybackHelper = koinInject()
    val sourceOf: SpottyFlySourceOf = koinInject()
    return { album, id, name ->
        val type = if (album) RemoteCollectionType.Album else RemoteCollectionType.Playlist
        val songs = playback.resolveCollectionTracks(type, id).map { OwnSong(it, sourceOf(it.id)) }
        if (songs.isNotEmpty()) store.create(name, songs = songs)
    }
}

/** "Add to playlist": the listener's own, or a new one. */
@Composable
internal fun SpottyFlyAddToPlaylist(onDismiss: () -> Unit, onChosen: (String) -> Unit) {
    val store: SpottyFlyPlaylists = koinInject()
    val all by store.playlists.collectAsState()
    var naming by remember { mutableStateOf(false) }
    fun choose(id: String) {
        onChosen(id)
        onDismiss()
    }
    if (naming) {
        SpottyFlyNewPlaylist(onDismiss) { choose(it.id) }
        return
    }
    SpottyFlySheet(stringResource(Res.string.library_add_to_playlist_title), onDismiss) {
        DeviceRow(stringResource(Res.string.spottyfly_own_new), null) { naming = true }
        all.forEach { playlist ->
            DeviceRow(playlist.name, stringResource(Res.string.spottyfly_song_count, playlist.songs.size)) {
                choose(playlist.id)
            }
        }
    }
}
