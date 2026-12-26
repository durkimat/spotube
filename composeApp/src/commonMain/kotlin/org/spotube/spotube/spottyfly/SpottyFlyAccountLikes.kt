/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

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

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalAppShellBottomInset.current + 16.dp)) {
        item {
            SpottyFlyPageBar(title, solid = true, playing = false, onPlay = null)
            Words(
                stringResource(Res.string.spottyfly_account_likes_about), 13, Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                color = colors.muted, lines = 4,
            )
            if (sourceId.isBlank()) DeviceRow(
                stringResource(if (downloading) Res.string.spottyfly_account_likes_stop else Res.string.spottyfly_download_all),
                null, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            ) {
                if (downloading) downloader.launchTurnOff(list)
                else scope.launch { downloader.turnOn(list, songs, title) }
            }
        }
        itemsIndexed(songs, key = { _, track -> track.id }) { index, track ->
            Row(
                Modifier.fillMaxWidth().clickable {
                    scope.launch {
                        queue.load(songs.map { QueueEntry.StreamingTrack(it, "") }, startPosition = index)
                    }
                }.padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Cover(track.album?.thumbnails?.firstOrNull()?.url, Modifier.size(48.dp), RoundedCornerShape(4.dp))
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
