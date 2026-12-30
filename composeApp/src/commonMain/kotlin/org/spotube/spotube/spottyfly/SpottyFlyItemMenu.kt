/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.spotube.spottyfly.library.SpottyFlyCollection
import org.spotube.spotube.modules.plugin.PluginManager
import org.spotube.spotube.modules.library.local.LocalPlaylistRepository
import org.spotube.spotube.modules.library.LibraryRepository
import org.jetbrains.compose.resources.StringResource
import org.spotube.spotube.core.audioplayer.AudioPlayerInterface
import org.spotube.spotube.core.audioplayer.AudioPlayerQueue
import org.spotube.spotube.core.audioplayer.QueueCollectionEntry
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.millennium.composables.MillenniumTextField
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.playback.CollectionPlaybackHelper
import org.spotube.spotube.core.remote.RemoteCollectionType
import spotube.composeapp.generated.resources.*

/** Actions outlive the menu that started them. */
private val actions = CoroutineScope(SupervisorJob() + Dispatchers.Main)

private fun run(block: suspend () -> Unit) {
    actions.launch {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.withTag("SpottyFly").w(e) { "That didn't work" }
        }
    }
}

private val SpottyFlyItem.listId: SpottyFlyListId?
    get() = when (kind) {
        SpottyFlyItemKind.Playlist -> SpottyFlyListId(SpottyFlyListKind.Playlist, id)
        SpottyFlyItemKind.Album -> SpottyFlyListId(SpottyFlyListKind.Album, id)
        SpottyFlyItemKind.Liked -> SpottyFlyListId(SpottyFlyListKind.LikedSongs, id)
        else -> null
    }

/** What a long press on a playlist, album, artist or folder offers. */
@Composable
internal fun SpottyFlyItemMenu(ui: SpottyFlyUi) {
    val item = ui.menuItem
    val folder = ui.menuFolder
    val open = item != null || folder != null
    val close = { ui.menuItem = null; ui.menuFolder = null }
    SpottyFlyBack(open, close)
    ui.editing?.let { EditPlaylist(it, done = { ui.editing = null }) }
    if (open) Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f))
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = close)
    )
    // Kept while it slides away.
    var shown by remember { mutableStateOf<SpottyFlyItem?>(null) }
    var shownFolder by remember { mutableStateOf<String?>(null) }
    if (open) { shown = item; shownFolder = folder }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(open, enter = slideInVertically { it }, exit = slideOutVertically { it }) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                    .then(
                        if (glassOn(GlassArea.Menus)) Modifier.calmGlass(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp), MillenniumTheme.colors.raised, LocalCalm.current!!.app, panel = true)
                        else Modifier.background(MillenniumTheme.colors.raised)
                    )
                    .clickable(remember { MutableInteractionSource() }, indication = null) {}
                    .navigationBarsPadding().imePadding().heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
            ) {
                val current = shown
                val name = shownFolder
                if (current != null) ItemActions(current, close, onEdit = { ui.editing = current; close() })
                else if (name != null) FolderActions(name, close)
            }
        }
    }
}

@Composable
private fun FolderActions(name: String, close: () -> Unit, shelves: SpottyFlyShelves = koinInject()) {
    Words(name, 18, Modifier.padding(horizontal = 20.dp, vertical = 12.dp), FontWeight.Bold)
    Action(stringResource(Res.string.spottyfly_folder_delete)) {
        shelves.deleteFolder(name)
        close()
    }
}

@Composable
private fun ItemActions(
    item: SpottyFlyItem,
    close: () -> Unit,
    onEdit: () -> Unit,
    shelves: SpottyFlyShelves = koinInject(),
    playback: CollectionPlaybackHelper = koinInject(),
    downloader: SpottyFlyDownloader = koinInject(),
    queue: AudioPlayerQueue = koinInject(),
    player: AudioPlayerInterface = koinInject(),
) {
    val state by shelves.state.collectAsState()
    val lists by downloader.lists.collectAsState()
    var filing by remember(item.key) { mutableStateOf(false) }

    // The accounts' likes aren't Liked Songs, so its play and download actions don't apply.
    if (item.id == ACCOUNT_LIKES_ID) {
        Words(item.title, 18, Modifier.padding(horizontal = 20.dp, vertical = 12.dp), FontWeight.Bold)
        Action(stringResource(Res.string.spottyfly_account_likes_stop)) {
            downloader.launchTurnOff(SpottyFlyListId(SpottyFlyListKind.LikedSongs, ACCOUNT_LIKES_ID))
            close()
        }
        return
    }

    Words(item.title, 18, Modifier.padding(horizontal = 20.dp, vertical = 12.dp), FontWeight.Bold)
    if (filing) {
        FolderChoice(item, shelves, close)
        return
    }

    fun act(block: suspend () -> Unit) {
        shelves.describe(item)
        run(block)
        close()
    }
    val play: (suspend (Boolean) -> Unit)? = when (item.kind) {
        SpottyFlyItemKind.Playlist -> { shuffle -> playback.playPlaylist(item.id, shuffle) }
        SpottyFlyItemKind.Album -> { shuffle -> playback.playAlbum(item.id, shuffle) }
        SpottyFlyItemKind.Liked -> { shuffle -> playback.playSavedTracks(shuffle) }
        else -> null
    }
    if (play != null) {
        val entry = when (item.kind) {
            SpottyFlyItemKind.Playlist -> QueueCollectionEntry.Playlist(item.id)
            SpottyFlyItemKind.Album -> QueueCollectionEntry.Album(item.id)
            else -> QueueCollectionEntry.SavedTracks
        }
        fun start(shuffle: Boolean) = act {
            shelves.played(entry)
            // Spotube leaves a list that is already loaded alone, even when paused.
            if (!shuffle && queue.currentCollectionEntryFlow.value == entry) player.play() else play(shuffle)
        }
        Action(stringResource(Res.string.spottyfly_play)) { start(false) }
        Action(stringResource(Res.string.spottyfly_shuffle)) { start(true) }
        Action(stringResource(Res.string.spottyfly_add_queue)) {
            act {
                when (item.kind) {
                    SpottyFlyItemKind.Playlist -> playback.addPlaylistToQueue(item.id)
                    SpottyFlyItemKind.Album -> playback.addAlbumToQueue(item.id)
                    else -> playback.addSavedTracksToQueue()
                }
            }
        }
        if (item.kind != SpottyFlyItemKind.Liked) Action(stringResource(Res.string.spottyfly_play_next)) {
            act {
                if (item.kind == SpottyFlyItemKind.Playlist) playback.playPlaylistNext(item.id)
                else playback.playAlbumNext(item.id)
            }
        }
    }
    // A copy is the listener's own from then on, and never follows the original.
    val own = item.kind == SpottyFlyItemKind.Playlist && isOwnPlaylist(item.id)
    if ((item.kind == SpottyFlyItemKind.Playlist && !own) || item.kind == SpottyFlyItemKind.Album) {
        val copier = rememberCopier()
        Action(stringResource(Res.string.spottyfly_save_copy)) {
            act { copier(item.kind == SpottyFlyItemKind.Album, item.id, item.title) }
        }
    }
    val list = item.listId
    if (list != null) {
        var sure by remember(item.key) { mutableStateOf(false) }
        if (lists.any { it.list == list }) Action(
            stringResource(if (sure) Res.string.spottyfly_remove_confirm else Res.string.spottyfly_download_remove)
        ) {
            // Asked twice, as this deletes files.
            if (sure) {
                downloader.launchTurnOff(list)
                close()
            } else sure = true
        } else Action(stringResource(Res.string.spottyfly_download_all)) {
            act {
                val type = when (item.kind) {
                    SpottyFlyItemKind.Playlist -> RemoteCollectionType.Playlist
                    SpottyFlyItemKind.Album -> RemoteCollectionType.Album
                    else -> RemoteCollectionType.SavedTracks
                }
                val tracks: List<MetadataTrack> = playback.resolveCollectionTracks(type, item.id)
                if (tracks.isNotEmpty()) downloader.turnOn(list, tracks, item.title, item.image)
            }
        }
    }
    Action(stringResource(if (item.key in state.pins) Res.string.spottyfly_unpin else Res.string.spottyfly_pin)) {
        shelves.togglePin(item.key)
        close()
    }
    if (item.kind == SpottyFlyItemKind.Playlist || item.kind == SpottyFlyItemKind.LocalPlaylist) {
        Action(stringResource(Res.string.spottyfly_folder_move)) { filing = true }
    }
    ManageActions(item, close, onEdit)
}

/** What changes the library itself: renaming, deleting, taking out. Deleting and taking out are asked twice. */
@Composable
private fun ManageActions(
    item: SpottyFlyItem,
    close: () -> Unit,
    onEdit: () -> Unit,
    library: LibraryRepository = koinInject(),
    downloader: SpottyFlyDownloader = koinInject(),
    local: LocalPlaylistRepository = koinInject(),
    collection: SpottyFlyCollection = koinInject(),
    plugins: PluginManager = koinInject(),
) {
    val held by collection.library.collectAsState()
    val selected by plugins.selectedMetadataPlugin.collectAsState()
    val editable by produceState<Set<String>?>(null, item.key) { value = library.editablePlaylists().mapTo(HashSet()) { it.id } }
    var sure by remember(item.key) { mutableStateOf(false) }
    @Composable
    fun Twice(label: StringResource, confirm: StringResource, act: suspend () -> Unit) {
        Action(stringResource(if (sure) confirm else label)) {
            if (sure) {
                spottyFlyChange(act)
                close()
            } else sure = true
        }
    }
    // Only what the selected service holds can be changed on it.
    // Several services may have it, so the selected one's own list is what counts.
    val there = held?.sources?.firstOrNull { it.sourceId == selected?.pluginId }?.let { source ->
        source.playlists.any { it.playlist.id == item.id } || source.albums.any { it.album.id == item.id } ||
            source.artists.any { it.id == item.id }
    } == true
    when (item.kind) {
        SpottyFlyItemKind.Playlist -> when {
            isOwnPlaylist(item.id) -> Action(stringResource(Res.string.spottyfly_rename), onEdit)
            editable == null -> Unit
            item.id in editable.orEmpty() -> Action(stringResource(Res.string.spottyfly_rename), onEdit)
            there -> Twice(Res.string.spottyfly_library_remove, Res.string.spottyfly_library_remove_confirm) {
                library.removeSavedPlaylists(listOf(item.id))
            }
        }
        SpottyFlyItemKind.Album -> if (there) {
            Twice(Res.string.spottyfly_library_remove, Res.string.spottyfly_library_remove_confirm) {
                library.removeSavedAlbums(listOf(item.id))
            }
        }
        SpottyFlyItemKind.Artist -> if (there) {
            Twice(Res.string.spottyfly_unfollow, Res.string.spottyfly_library_remove_confirm) {
                library.removeSavedArtists(listOf(item.id))
            }
        }
        SpottyFlyItemKind.LocalPlaylist -> Twice(Res.string.spottyfly_own_delete, Res.string.spottyfly_own_delete_confirm) {
            local.delete(item.id)
        }
        else -> Unit
    }
}

@Composable
private fun EditPlaylist(
    item: SpottyFlyItem,
    done: () -> Unit,
    store: SpottyFlyPlaylists = koinInject(),
    downloader: SpottyFlyDownloader = koinInject(),
    collection: SpottyFlyCollection = koinInject(),
) {
    if (isOwnPlaylist(item.id)) {
        val all by store.playlists.collectAsState()
        val playlist = all.firstOrNull { it.id == item.id } ?: return
        SpottyFlyEditSheet(store, playlist, onDismiss = done) {
            done()
            spottyFlyChange {
                downloader.launchTurnOff(SpottyFlyListId(SpottyFlyListKind.Playlist, item.id))
                store.delete(item.id)
            }
        }
    } else {
        val held by collection.library.collectAsState()
        val description = held?.sources.orEmpty().flatMap { it.playlists }
            .firstOrNull { it.playlist.id == item.id }?.playlist?.description.orEmpty()
        SpottyFlyAccountPlaylistSheet(item.id, item.title, description, onDismiss = done)
    }
}

@Composable
private fun FolderChoice(item: SpottyFlyItem, shelves: SpottyFlyShelves, close: () -> Unit) {
    val state by shelves.state.collectAsState()
    val name = rememberTextFieldState()
    fun put(folder: String?) {
        shelves.file(item.key, folder)
        close()
    }
    val inside = state.folders.firstOrNull { item.key in it.keys }
    if (inside != null) Action(stringResource(Res.string.spottyfly_folder_remove, inside.name)) { put(null) }
    state.folders.filter { it != inside }.forEach { folder -> Action(folder.name) { put(folder.name) } }
    Row(
        Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        MillenniumTextField(
            state = name,
            placeholder = stringResource(Res.string.spottyfly_folder_new),
            modifier = Modifier.weight(1f),
        )
        FilterChip(stringResource(Res.string.spottyfly_folder_create), false) {
            val typed = name.text.toString().trim()
            if (typed.isNotEmpty()) put(typed)
        }
    }
}

@Composable
private fun Action(title: String, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = rowSpace(14.dp))) {
        Words(title, 16, weight = FontWeight.Medium)
    }
}
