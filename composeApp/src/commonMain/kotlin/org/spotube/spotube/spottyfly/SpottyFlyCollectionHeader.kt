/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import org.koin.compose.koinInject
import org.spotube.spotube.modules.downloads.DownloadedTracks
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import compose.icons.FeatherIcons
import compose.icons.feathericons.ArrowDownCircle
import compose.icons.feathericons.Edit2
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.resources.iconsax.*
import spotube.composeapp.generated.resources.*

/**
 * The top of a playlist, album or Liked Songs page. "Download all" first loads every page of the
 * list, so a long playlist isn't left half downloaded.
 */
@Composable
internal fun SpottyFlyCollectionHeader(
    title: String,
    description: String,
    imageURL: String,
    imageResource: DrawableResource?,
    ownerName: String,
    ownerImageURL: String?,
    onOwnerClick: () -> Unit,
    onPlay: () -> Unit,
    onShufflePlay: () -> Unit,
    onAddToQueue: () -> Unit,
    isPlaying: Boolean,
    isFollowing: Boolean,
    isFollowLoading: Boolean,
    onFollowClick: () -> Unit,
    showFollowButton: Boolean,
    onEdit: (() -> Unit)?,
    isJamGuest: Boolean,
    tracks: List<MetadataTrack>,
    hasMore: Boolean,
    isLoadingNextPage: Boolean,
    onLoadNextPage: () -> Unit,
    onDownload: (List<MetadataTrack>) -> Unit,
) {
    val files: DownloadedTracks = koinInject()
    val context = LocalPlatformContext.current
    var downloadRequested by remember { mutableStateOf(false) }
    var downloadStarted by remember { mutableStateOf(false) }
    LaunchedEffect(downloadRequested, hasMore, isLoadingNextPage, tracks.size) {
        if (!downloadRequested || isLoadingNextPage) return@LaunchedEffect
        if (hasMore) {
            onLoadNextPage()
        } else {
            // Songs already on the phone would only be saved again under a second name.
            onDownload(tracks.distinctBy { it.id }.filter { files.find(it.id, it) == null })
            // Fetch the covers now, so they are on the phone too when there is no connection.
            tracks.flatMap { it.album?.thumbnails.orEmpty() + it.thumbnails.orEmpty() }
                .map { it.url }
                .distinct()
                .forEach { SingletonImageLoader.get(context).enqueue(ImageRequest.Builder(context).data(it).build()) }
            downloadRequested = false
            downloadStarted = true
        }
    }
    val muted = MillenniumTheme.colors.muted
    val accent = MillenniumTheme.colors.accent

    Box(Modifier.fillMaxWidth()) {
        ColourWash(imageURL, Modifier.matchParentSize())
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val art = Modifier.size(220.dp).align(Alignment.CenterHorizontally)
            if (imageURL.isBlank() && imageResource != null) {
                Image(painterResource(imageResource), null, art, contentScale = ContentScale.Crop)
            } else {
                Cover(imageURL, art)
            }
            Words(title, 24, weight = FontWeight.ExtraBold, lines = 2)
            if (description.isNotBlank()) Words(description, 13, color = muted, lines = 2)
            Row(
                Modifier.clickable(onClick = onOwnerClick),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Cover(ownerImageURL, Modifier.size(24.dp), CircleShape)
                Words(ownerName, 13, weight = FontWeight.Bold)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (showFollowButton) RoundButton(
                    if (isFollowing) Iconsax.IconsaxCheckCircle else Iconsax.IconsaxAddSquare,
                    stringResource(if (isFollowing) Res.string.spottyfly_saved else Res.string.spottyfly_save),
                    tint = if (isFollowing) accent else muted,
                    enabled = !isFollowLoading,
                    onClick = onFollowClick,
                )
                RoundButton(
                    FeatherIcons.ArrowDownCircle,
                    stringResource(Res.string.spottyfly_download_all),
                    tint = if (downloadStarted) accent else muted,
                    enabled = tracks.isNotEmpty() && !downloadRequested,
                ) { downloadRequested = true }
                if (!isJamGuest) RoundButton(
                    Iconsax.IconsaxMusicFilter, stringResource(Res.string.spottyfly_add_queue), tint = muted, onClick = onAddToQueue,
                )
                if (onEdit != null) RoundButton(
                    FeatherIcons.Edit2, stringResource(Res.string.spottyfly_edit), tint = muted, iconSize = 20.dp, onClick = onEdit,
                )
                Spacer(Modifier.weight(1f))
                if (!isJamGuest) {
                    RoundButton(
                        Iconsax.IconsaxShuffle, stringResource(Res.string.spottyfly_shuffle), tint = muted, onClick = onShufflePlay,
                    )
                    Spacer(Modifier.width(8.dp))
                    RoundButton(
                        if (isPlaying) Iconsax.IconsaxPause else Iconsax.IconsaxPlay,
                        stringResource(if (isPlaying) Res.string.player_pause_content_description else Res.string.player_play_content_description),
                        size = 56.dp,
                        background = accent,
                        tint = MillenniumTheme.colors.background,
                        onClick = onPlay,
                    )
                }
            }
            if (downloadRequested) Words(stringResource(Res.string.spottyfly_downloading_all), 12, color = accent)
        }
    }
}
