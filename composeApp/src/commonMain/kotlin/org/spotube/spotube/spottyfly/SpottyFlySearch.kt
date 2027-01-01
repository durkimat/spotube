/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.ui.component.TrackOptions
import org.spotube.spotube.core.ui.component.TrackOptionsAction
import org.spotube.spotube.core.ui.component.TrackOptionsState
import spotube.composeapp.generated.resources.*

/** Everything a song's row in the results needs to do. */
internal class SpottyFlySongActions(
    val play: (MetadataTrack) -> Unit,
    val act: (MetadataTrack, TrackOptionsAction) -> Unit,
    val state: (MetadataTrack) -> TrackOptionsState,
    val open: (SpottyFlyItem) -> Unit,
    val inJam: Boolean,
    val jamGuest: Boolean,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SongRow(
    track: MetadataTrack, actions: SpottyFlySongActions,
    /** What the second line says; the artists unless told otherwise. */
    about: String? = null,
    /** Who sent it, where that isn't the service being browsed. */
    source: String = "",
    also: List<String> = emptyList(),
) {
    val state = actions.state(track)
    val colors = MillenniumTheme.colors
    Row(
        Modifier.fillMaxWidth().combinedClickable { actions.play(track) }.padding(start = 16.dp, end = 4.dp)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover((track.album?.thumbnails?.takeIf { it.isNotEmpty() } ?: track.thumbnails)?.firstOrNull()?.url, Modifier.size(64.dp))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Words(track.title, 15, color = if (state.isCurrentlyPlaying) colors.accent else colors.text)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (source.isBlank()) SpottyFlySongBadge(track)
                else SpottyFlySourceBadge(source, Modifier.padding(end = 4.dp), 13.dp)
                also.forEach { SpottyFlySourceBadge(it, Modifier.padding(end = 4.dp), 13.dp) }
                Words(about ?: kind(Res.string.spottyfly_kind_song, track.artists.joinToString { it.name }), 13, color = colors.muted)
            }
        }
        SpottyFlyLikeButton(
            liked = state.isFavorite,
            enabled = true,
            description = stringResource(
                if (state.isFavorite) Res.string.player_unlike_content_description else Res.string.player_like_content_description
            ),
        ) { actions.act(track, TrackOptionsAction.ToggleFavorite) }
        TrackOptions(
            track = track,
            state = state,
            onAction = { actions.act(track, it) },
            onAlbumClick = {
                track.album?.let { actions.open(SpottyFlyItem(SpottyFlyItemKind.Album, it.id, it.title)) }
            },
            isInJam = actions.inJam,
            isJamGuest = actions.jamGuest,
        )
    }
}

/** An artist, album or playlist. Its menu (download, pin, play) opens from the dots or a long press. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ShelfRow(
    item: SpottyFlyItem, about: String, shape: Shape, actions: SpottyFlySongActions, also: List<String> = emptyList(),
) {
    val ui = LocalSpottyFly.current
    val focus = LocalFocusManager.current
    // Puts the keyboard away, which would otherwise cover the menu.
    val hold = { focus.clearFocus(); ui?.menuItem = item }
    Row(
        Modifier.fillMaxWidth().combinedClickable(onClick = { actions.open(item) }, onLongClick = hold)
            .padding(start = 16.dp, end = 4.dp).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(item.image, Modifier.size(64.dp), shape)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Words(item.title, 15, weight = FontWeight.Medium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                SpottyFlyItemBadge(item, Modifier.padding(end = 4.dp), 14.dp)
                also.forEach { SpottyFlySourceBadge(it, Modifier.padding(end = 4.dp), 14.dp) }
                Words(about, 13, color = MillenniumTheme.colors.muted)
            }
        }
        RoundButton(
            SpottyFlyIcons.More, stringResource(Res.string.track_options_title),
            iconSize = 20.dp, tint = MillenniumTheme.colors.muted, onClick = { hold() },
        )
    }
}

@Composable
private fun kind(label: org.jetbrains.compose.resources.StringResource, by: String): String =
    listOf(stringResource(label), by).filter { it.isNotBlank() }.joinToString(" • ")
