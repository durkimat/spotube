/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import org.spotube.plugin_interfaces.plugin_apis.metadata.album.MetadataAlbum
import org.spotube.plugin_interfaces.plugin_apis.metadata.artist.MetadataArtist
import org.spotube.plugin_interfaces.plugin_apis.metadata.playlist.MetadataPlaylist
import org.spotube.plugin_interfaces.plugin_apis.metadata.search.MetadataSupportedSearchType
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.ui.component.TrackOptions
import org.spotube.spotube.core.ui.component.TrackOptionsAction
import org.spotube.spotube.core.ui.component.TrackOptionsState
import org.spotube.spotube.modules.search.SearchPagedState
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

/** Search results as one plain list: a picture, a name, what it is, and what you can do with it. */
@Composable
internal fun SpottyFlySearchResults(
    type: MetadataSupportedSearchType,
    tracks: SearchPagedState<MetadataTrack>,
    albums: SearchPagedState<MetadataAlbum.Basic>,
    artists: SearchPagedState<MetadataArtist.Basic>,
    playlists: SearchPagedState<MetadataPlaylist>,
    actions: SpottyFlySongActions,
    onMore: (MetadataSupportedSearchType) -> Unit,
    bottomInset: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val shown = when (type) {
        MetadataSupportedSearchType.TRACK -> listOf(tracks)
        MetadataSupportedSearchType.ALBUM -> listOf(albums)
        MetadataSupportedSearchType.ARTIST -> listOf(artists)
        MetadataSupportedSearchType.PLAYLIST -> listOf(playlists)
        else -> listOf(tracks, albums, artists, playlists)
    }
    val empty = shown.all { it.items.isEmpty() }
    val loading = shown.any { it.isLoading }
    if (empty) {
        val error = shown.firstNotNullOfOrNull { it.error }
        Box(modifier.padding(32.dp), contentAlignment = Alignment.TopCenter) {
            Words(
                when {
                    loading -> stringResource(Res.string.spottyfly_searching)
                    error != null -> error
                    else -> stringResource(Res.string.search_no_results)
                },
                14, color = MillenniumTheme.colors.muted, lines = 4,
            )
        }
        return
    }

    val list = rememberLazyListState()
    LazyColumn(modifier, state = list, contentPadding = bottomInset) {
        when (type) {
            MetadataSupportedSearchType.TRACK -> songs(tracks.items, actions)
            MetadataSupportedSearchType.ALBUM -> albumRows(albums.items, actions)
            MetadataSupportedSearchType.ARTIST -> artistRows(artists.items, actions)
            MetadataSupportedSearchType.PLAYLIST -> playlistRows(playlists.items, actions)
            else -> {
                // The best match for an artist first, then a mix: songs, records, playlists.
                artistRows(artists.items.take(1), actions)
                songs(tracks.items.take(5), actions)
                albumRows(albums.items.take(3), actions)
                playlistRows(playlists.items.take(3), actions)
                songs(tracks.items.drop(5).take(15), actions)
                artistRows(artists.items.drop(1).take(3), actions)
            }
        }
        val paged = shown.singleOrNull()
        if (paged != null && paged.hasNextPage && paged.error == null) item(key = "more") {
            LaunchedEffect(paged.items.size) { onMore(type) }
            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                Words(stringResource(Res.string.spottyfly_searching), 12, color = MillenniumTheme.colors.muted)
            }
        }
    }
}

private fun LazyListScope.songs(songs: List<MetadataTrack>, actions: SpottyFlySongActions) =
    items(songs.distinctBy { it.id }, key = { "song:${it.id}" }) { SongRow(it, actions) }

private fun LazyListScope.albumRows(albums: List<MetadataAlbum.Basic>, actions: SpottyFlySongActions) =
    items(albums.distinctBy { it.id }, key = { "album:${it.id}" }) { album ->
        val image = album.thumbnails.firstOrNull()?.url
        ShelfRow(
            SpottyFlyItem(SpottyFlyItemKind.Album, album.id, album.title, image.orEmpty()),
            kind(Res.string.spottyfly_kind_album, album.artists.joinToString { it.name }),
            RoundedCornerShape(4.dp), actions,
        )
    }

private fun LazyListScope.artistRows(artists: List<MetadataArtist.Basic>, actions: SpottyFlySongActions) =
    items(artists.distinctBy { it.id }, key = { "artist:${it.id}" }) { artist ->
        val image = artist.thumbnails.firstOrNull()?.url
        ShelfRow(
            SpottyFlyItem(SpottyFlyItemKind.Artist, artist.id, artist.name, image.orEmpty()),
            stringResource(Res.string.spottyfly_kind_artist), CircleShape, actions,
        )
    }

private fun LazyListScope.playlistRows(playlists: List<MetadataPlaylist>, actions: SpottyFlySongActions) =
    items(playlists.distinctBy { it.id }, key = { "playlist:${it.id}" }) { playlist ->
        val image = playlist.thumbnails.firstOrNull()?.url
        ShelfRow(
            SpottyFlyItem(SpottyFlyItemKind.Playlist, playlist.id, playlist.title, image.orEmpty()),
            kind(Res.string.spottyfly_kind_playlist, playlist.owner?.displayName ?: playlist.owner?.username.orEmpty()),
            RoundedCornerShape(4.dp), actions,
        )
    }

@Composable
private fun kind(label: org.jetbrains.compose.resources.StringResource, by: String): String =
    listOf(stringResource(label), by).filter { it.isNotBlank() }.joinToString(" • ")

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SongRow(track: MetadataTrack, actions: SpottyFlySongActions) {
    val state = actions.state(track)
    val colors = MillenniumTheme.colors
    Row(
        Modifier.fillMaxWidth().combinedClickable { actions.play(track) }.padding(start = 16.dp, end = 4.dp)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover((track.album?.thumbnails?.takeIf { it.isNotEmpty() } ?: track.thumbnails)?.firstOrNull()?.url, Modifier.size(48.dp))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Words(track.title, 15, color = if (state.isCurrentlyPlaying) colors.accent else colors.text)
            Row(verticalAlignment = Alignment.CenterVertically) {
                SpottyFlySongBadge(track)
                Words(kind(Res.string.spottyfly_kind_song, track.artists.joinToString { it.name }), 13, color = colors.muted)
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
private fun ShelfRow(item: SpottyFlyItem, about: String, shape: Shape, actions: SpottyFlySongActions) {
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
                Words(about, 13, color = MillenniumTheme.colors.muted)
            }
        }
        RoundButton(
            SpottyFlyIcons.More, stringResource(Res.string.track_options_title),
            iconSize = 20.dp, tint = MillenniumTheme.colors.muted, onClick = { hold() },
        )
    }
}
