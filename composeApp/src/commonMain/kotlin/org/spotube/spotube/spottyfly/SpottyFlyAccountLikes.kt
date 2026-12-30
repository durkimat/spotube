/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.layout.Box
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import androidx.compose.runtime.*
import org.jetbrains.compose.resources.pluralStringResource
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.ui.text.font.FontWeight
import org.spotube.spotube.modules.shell.LocalAppShellBottomInset
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.spotube.core.audioplayer.AudioPlayerQueue
import org.spotube.spotube.core.audioplayer.QueueEntry
import org.spotube.spotube.modules.saved_tracks.SavedTracksRepository
import org.spotube.spotube.spottyfly.library.SpottyFlyCollection
import spotube.composeapp.generated.resources.*

/**
 * What is liked on an account, which may be shared. It can be played and copied from, and is never
 * changed. [sourceId] is one service's, or blank for all of them.
 */
@Composable
internal fun SpottyFlyAccountLikes(sourceId: String) {
    val repository: SavedTracksRepository = koinInject()
    val favourites: SpottyFlyFavourites = koinInject()
    val collection: SpottyFlyCollection = koinInject()
    val downloader: SpottyFlyDownloader = koinInject()
    val queue: AudioPlayerQueue = koinInject()
    val own by favourites.tracks.collectAsState()
    val library by collection.library.collectAsState()
    val marked by downloader.lists.collectAsState()
    val scope = rememberCoroutineScope()
    val colors = MillenniumTheme.colors
    val songs by produceState(emptyList(), sourceId, library) {
        value = try {
            if (sourceId.isBlank()) repository.accountLikes()
            else library?.sources?.firstOrNull { it.sourceId == sourceId }?.liked.orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
    }
    val mine = own.mapTo(HashSet()) { it.id }
    val list = SpottyFlyListId(SpottyFlyListKind.LikedSongs, ACCOUNT_LIKES_ID)
    val downloading = marked.any { it.list == list }
    val title = accountName(sourceId)

    var more by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<MetadataTrack?>(null) }
    var toRemove by remember { mutableStateOf<Int?>(null) }
    val allProgress by downloader.progress.collectAsState()
    val progress = allProgress[list]
    val entries = songs.map { QueueEntry.StreamingTrack(it, "") }
    fun play(from: Int, shuffle: Boolean = false) {
        if (songs.isEmpty()) return
        scope.launch { queue.load(if (shuffle) entries.shuffled() else entries, startPosition = from) }
    }
    if (more) SpottyFlySheet(title, { more = false }) {
        DeviceRow(stringResource(Res.string.spottyfly_play_next), null) {
            scope.launch { queue.addAllAfterCurrent(entries) }
            more = false
        }
        DeviceRow(stringResource(Res.string.spottyfly_add_queue), null) {
            scope.launch { entries.forEach { queue.addToQueue(it) } }
            more = false
        }
        DeviceRow(stringResource(Res.string.spottyfly_add_to_playlist), null) {
            more = false
            adding = true
        }
        if (downloading) DeviceRow(stringResource(Res.string.spottyfly_download_remove), null) {
            more = false
            downloader.launchTurnOff(list)
        }
    }
    if (adding) SpottyFlyAddSongs(songs) { adding = false }
    menuFor?.let { track -> SpottyFlyOwnSongMenu(track, onClose = { menuFor = null }) }

    SpottyFlyPagePull(rememberSpottyFlyReread {}, Modifier.fillMaxSize(), underBar = true) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalAppShellBottomInset.current + 16.dp)) {
        item {
            SpottyFlyPageBar(title, solid = true, playing = false, onPlay = null)
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SpottyFlySourceBadge(sourceId, size = 20.dp)
                Words(
                    stringResource(Res.string.spottyfly_cloud) + " • " +
                        pluralStringResource(Res.plurals.spottyfly_song_count, songs.size, songs.size),
                    13, color = colors.muted,
                )
            }
            Words(
                stringResource(Res.string.spottyfly_account_likes_about), 13, Modifier.padding(horizontal = 16.dp),
                color = colors.muted, lines = 4,
            )
            Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                SpottyFlyListRow(
                    finding = false, onFind = null, onMore = { more = true }, playing = false,
                    onShuffle = { play(0, shuffle = true) }, onPlay = { play(0) },
                ) {
                    // All the accounts' likes can be kept on the phone; one service's can't be alone.
                    if (sourceId.isBlank()) ListDownloadButton(
                        progress = progress.takeIf { downloading },
                        tracks = songs,
                        enabled = downloading || songs.isNotEmpty(),
                        downloading = downloading,
                        onRetry = { scope.launch { downloader.retryFailed() } },
                    ) {
                        if (downloading) downloader.launchTurnOff(list)
                        else scope.launch { downloader.turnOn(list, songs, title) }
                    }
                }
            }
        }
        itemsIndexed(songs, key = { _, track -> track.id }) { index, track ->
            Row(
                Modifier.fillMaxWidth().combinedClickable(onClick = { play(index) }, onLongClick = { menuFor = track })
                    .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Cover(track.album?.thumbnails?.firstOrNull()?.url, Modifier.size(64.dp), RoundedCornerShape(4.dp))
                Column(Modifier.weight(1f)) {
                    Words(track.title, 15, weight = FontWeight.Medium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SpottyFlySongBadge(track)
                        Words(track.artists.joinToString { it.name }, 12, color = colors.muted)
                    }
                }
                val liked = track.id in mine
                SpottyFlyLikeButton(liked, enabled = true, stringResource(Res.string.spottyfly_add_favourite)) {
                    scope.launch { if (liked) favourites.remove(listOf(track.id)) else favourites.add(listOf(track)) }
                }
                RoundButton(
                    SpottyFlyIcons.More, stringResource(Res.string.spottyfly_menu), size = 36.dp, iconSize = 20.dp,
                    tint = colors.muted,
                ) { menuFor = track }
            }
        }
    }
    }
}

/** "Spotify likes", or "Account likes" for all of them together. */
@Composable
internal fun accountName(sourceId: String): String {
    val plugins: org.spotube.spotube.modules.plugin.PluginManager = koinInject()
    val state by plugins.state.collectAsState()
    val name = (state as? org.spotube.spotube.modules.plugin.PluginManagerStates.Data)
        ?.plugins?.firstOrNull { it.id == sourceId }?.name
    return if (name == null) stringResource(Res.string.spottyfly_account_likes)
    else stringResource(Res.string.spottyfly_source_likes, name)
}
