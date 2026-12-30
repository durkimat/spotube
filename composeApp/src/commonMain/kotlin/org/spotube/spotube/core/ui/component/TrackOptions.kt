/*
 * Copyright (C) 2026 Kingkor Roy Tirtho and Spotube Contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package org.spotube.spotube.core.ui.component


import org.spotube.spotube.modules.blacklist.BLACKLIST_OFFERED
import org.spotube.spotube.spottyfly.SpottyFlyHolyCopySheet
import org.spotube.spotube.spottyfly.rememberHolyCopyFor
import org.koin.compose.koinInject
import org.spotube.spotube.core.navigation.Routes
import org.spotube.spotube.core.navigation.NavigationCommands
import org.spotube.spotube.spottyfly.DeviceRow
import org.spotube.spotube.spottyfly.SpottyFlySheet
import org.spotube.spotube.spottyfly.LocalSpottyFly
import androidx.compose.ui.graphics.SolidColor
import org.spotube.spotube.spottyfly.spottyFlySheetGlass
import androidx.compose.ui.graphics.Color
import org.spotube.spotube.core.ui.theming.engine.AppComponents
import org.spotube.spotube.core.ui.theming.engine.AppState
import org.spotube.spotube.core.ui.theming.engine.ContentSlots
import org.spotube.spotube.core.ui.theming.AppIcon
import org.spotube.millennium.composables.MillenniumIconButton
import org.spotube.millennium.composables.MillenniumIconButtonStyle
import org.spotube.millennium.composables.MillenniumModalBottomSheet
import com.composeunstyled.SheetDetent
import com.composeunstyled.rememberModalBottomSheetState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding

import org.spotube.spotube.core.ui.theming.AppTheme
import com.composeunstyled.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import org.spotube.spotube.modules.downloads.DownloadedTracks
import spotube.composeapp.generated.resources.spottyfly_menu_downloaded
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.ui.misc.shimmerApply
import org.spotube.spotube.resources.iconsax.Iconsax
import org.spotube.spotube.resources.iconsax.Iconsax3DotsMore
import org.spotube.spotube.resources.iconsax.IconsaxAddSquare
import org.spotube.spotube.resources.iconsax.IconsaxCd
import org.spotube.spotube.resources.iconsax.IconsaxDirectboxReceive
import org.spotube.spotube.resources.iconsax.IconsaxHeart
import org.spotube.spotube.resources.iconsax.IconsaxHeart2
import org.spotube.spotube.resources.iconsax.IconsaxMusicCircle
import org.spotube.spotube.resources.iconsax.IconsaxMusicPlaylist
import org.spotube.spotube.resources.iconsax.IconsaxMusicSquareRemove
import org.spotube.spotube.resources.iconsax.IconsaxMusicSquareRemoveFilled
import org.spotube.spotube.resources.iconsax.IconsaxNext
import org.spotube.spotube.resources.iconsax.IconsaxShare
import org.jetbrains.compose.resources.stringResource
import spotube.composeapp.generated.resources.*

sealed interface TrackOptionsAction {
    data object AddToJam : TrackOptionsAction
    data object StartRadio : TrackOptionsAction
    data object PlayNext : TrackOptionsAction
    data object AddToQueue : TrackOptionsAction
    data object RemoveFromQueue : TrackOptionsAction
    data object ToggleFavorite : TrackOptionsAction
    data object AddToPlaylist : TrackOptionsAction
    data object RemoveFromPlaylist : TrackOptionsAction
    data object Download : TrackOptionsAction
    data object ToggleBlacklist : TrackOptionsAction
    data object Share : TrackOptionsAction
}

data class TrackOptionsState(
    val isInQueue: Boolean = false,
    val isCurrentlyPlaying: Boolean = false,
    val isFavorite: Boolean = false,
    val isBlacklisted: Boolean = false,
    val canRemoveFromPlaylist: Boolean = false)

data class TrackOptionsContext(
    val currentTrackId: String? = null,
    val queueTrackIds: Set<String> = emptySet(),
    val savedTrackIds: Set<String> = emptySet(),
    val blacklistedTrackIds: Set<String> = emptySet(),
    val blacklistedArtistIds: Set<String> = emptySet(),
    val forceFavorite: Boolean = false) {
    fun stateFor(track: MetadataTrack): TrackOptionsState = TrackOptionsState(
        isInQueue = track.id in queueTrackIds,
        isCurrentlyPlaying = track.id == currentTrackId,
        isFavorite = forceFavorite || track.id in savedTrackIds,
        isBlacklisted = track.id in blacklistedTrackIds ||
            track.artists.any { it.id in blacklistedArtistIds })
}

@Composable
fun TrackOptions(
    track: MetadataTrack,
    state: TrackOptionsState,
    onAction: (TrackOptionsAction) -> Unit,
    onAlbumClick: () -> Unit,
    modifier: Modifier = Modifier,
    isInJam: Boolean = false,
    isJamGuest: Boolean = false) {
    if (LocalSpottyFly.current != null) {
        var open by remember { mutableStateOf(false) }
        MillenniumIconButton(onClick = { open = true }, style = MillenniumIconButtonStyle.Quiet) {
            AppIcon(
                imageVector = Iconsax.Iconsax3DotsMore,
                contentDescription = stringResource(Res.string.track_options_title),
                modifier = Modifier.shimmerApply())
        }
        if (open) SpottyFlyTrackSheet(track, state, onAction, onAlbumClick, { open = false }, isInJam, isJamGuest)
        return
    }
    AdaptiveDropdownBottomSheet(
        items = buildTrackMenuItems(
            track = track,
            state = state,
            onAction = onAction,
            onAlbumClick = onAlbumClick,
            isInJam = isInJam,
            isJamGuest = isJamGuest),
        trigger = { onClick ->
            MillenniumIconButton(
                onClick = onClick,
                style = MillenniumIconButtonStyle.Quiet) {
                AppIcon(
                    imageVector = Iconsax.Iconsax3DotsMore,
                    contentDescription = stringResource(Res.string.track_options_title),
                    modifier = Modifier.shimmerApply()
                )
            }
        },
        headerDisplayMode = HeaderDisplayMode.OnlyInBottomSheet,
        header = { TrackOptionsSheetHeader(track = track) },
        modifier = modifier)
}

@Composable
fun TrackOptionsBottomSheet(
    track: MetadataTrack,
    state: TrackOptionsState,
    onDismiss: () -> Unit,
    onAction: (TrackOptionsAction) -> Unit,
    onAlbumClick: () -> Unit,
    isInJam: Boolean = false,
    isJamGuest: Boolean = false) {
    if (LocalSpottyFly.current != null) {
        SpottyFlyTrackSheet(track, state, onAction, onAlbumClick, onDismiss, isInJam, isJamGuest)
        return
    }
    val sheetState = rememberModalBottomSheetState(
        initialDetent = SheetDetent.Hidden,
        detents = listOf(SheetDetent.Hidden, SheetDetent.FullyExpanded)
    )
    var hasExpanded by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        sheetState.targetDetent = SheetDetent.FullyExpanded
    }
    LaunchedEffect(sheetState.currentDetent) {
        if (sheetState.currentDetent != SheetDetent.Hidden) {
            hasExpanded = true
        } else if (hasExpanded) {
            onDismiss()
        }
    }
    val dismissAnimated = { sheetState.targetDetent = SheetDetent.Hidden }
    val look = AppComponents.slot(ContentSlots.TrackOptions)[AppState.Default]
    val glass = spottyFlySheetGlass()
    MillenniumModalBottomSheet(
        state = sheetState,
        modifier = Modifier.statusBarsPadding().then(glass ?: Modifier),
        background = if (glass != null) SolidColor(Color.Transparent) else null,
        borderColor = if (glass != null) Color.Transparent else null,
        contentPadding = look.sheetPadding,
        contentSpacing = look.sheetSpacing) {
        Column(modifier = Modifier.fillMaxWidth().navigationBarsPadding()) {
            TrackOptionsSheetHeader(track = track)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(look.listPadding),
                verticalArrangement = Arrangement.spacedBy(look.itemSpacing)) {
                buildTrackMenuItems(
                    track = track,
                    state = state,
                    onAction = { action ->
                        onAction(action)
                        dismissAnimated()
                    },
                    onAlbumClick = {
                        onAlbumClick()
                        dismissAnimated()
                    },
                    isInJam = isInJam,
                    isJamGuest = isJamGuest).forEach { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(
                                enabled = item.enabled,
                                onClick = item.onClick)
                            .padding(look.itemPadding),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(look.itemGap)) {
                        item.icon?.let { icon ->
                            AppIcon(
                                imageVector = icon,
                                contentDescription = null,
                                modifier = Modifier.size(look.iconSize),
                                tint = if (item.enabled) {
                                    look.labelStyle.color
                                } else {
                                    look.labelStyle.color.copy(alpha = look.disabledAlpha)
                                })
                        } ?: Spacer(modifier = Modifier.size(look.iconSize))
                        Text(
                            text = item.label,
                            style = look.labelStyle,
                            color = if (item.enabled) {
                                Color.Unspecified
                            } else {
                                look.labelStyle.color.copy(alpha = look.disabledAlpha)
                            })
                    }
                }
            }
        }
    }
}

/** SpottyFly's song menu, the same list as in the listener's own playlists. */
@Composable
private fun SpottyFlyTrackSheet(
    track: MetadataTrack,
    state: TrackOptionsState,
    onAction: (TrackOptionsAction) -> Unit,
    onAlbumClick: () -> Unit,
    onDismiss: () -> Unit,
    isInJam: Boolean,
    isJamGuest: Boolean) {
    val navigation: NavigationCommands = koinInject()
    val items = buildTrackMenuItems(
        track = track,
        state = state,
        onAction = { onAction(it); onDismiss() },
        onAlbumClick = { onDismiss(); onAlbumClick() },
        isInJam = isInJam,
        isJamGuest = isJamGuest)
    val files: DownloadedTracks = koinInject()
    val downloaded by produceState(false, track.id) { value = files.find(track.id, track) != null }
    val download = stringResource(Res.string.track_options_download)
    val done = stringResource(Res.string.spottyfly_menu_downloaded)
    var copying by remember { mutableStateOf(false) }
    val holyCopy = rememberHolyCopyFor(track)
    if (copying) {
        SpottyFlyHolyCopySheet(track.title, listOf(track), askFirst = false, onClose = onDismiss)
        return
    }
    // The same words and order as SpottyFly's other song menus.
    val words = mapOf(
        stringResource(Res.string.track_options_start_radio) to stringResource(Res.string.spottyfly_menu_radio),
        stringResource(Res.string.track_options_save_as_favorite) to stringResource(Res.string.spottyfly_menu_like),
        stringResource(Res.string.track_options_remove_from_favorites) to stringResource(Res.string.spottyfly_menu_unlike),
        stringResource(Res.string.track_options_remove_from_playlist) to stringResource(Res.string.spottyfly_own_remove_song),
        stringResource(Res.string.player_add_to_queue_content_description) to stringResource(Res.string.spottyfly_add_queue),
    )
    val share = stringResource(Res.string.track_options_share)
    val album = stringResource(Res.string.player_go_to_album)
    @Composable
    fun row(item: AdaptiveMenuItem, detail: String? = null) {
        val have = downloaded && item.label == download
        DeviceRow(if (have) done else words[item.label] ?: item.label, detail) {
            if (item.enabled && !have) item.onClick()
        }
    }
    SpottyFlySheet(track.title, onDismiss) {
        items.filter { it.label != share && it.label != album }.forEach { row(it) }
        if (holyCopy) DeviceRow(stringResource(Res.string.spottyfly_holy_copy), null) { copying = true }
        track.artists.firstOrNull { it.id.isNotBlank() }?.let { artist ->
            DeviceRow(stringResource(Res.string.spottyfly_menu_go_artist), artist.name) {
                onDismiss()
                navigation.navigateTo(Routes.Artist(artist.id))
            }
        }
        items.firstOrNull { it.label == album }?.let { row(it, track.album?.title) }
        items.firstOrNull { it.label == share }?.let { row(it) }
    }
}

@Composable
fun TrackOptionsSheetHeader(track: MetadataTrack) {
    val look = AppComponents.slot(ContentSlots.TrackOptions)[AppState.Default]
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(look.headerPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(look.headerSpacing)) {
        AsyncImage(
            model = (track.album?.thumbnails ?: track.thumbnails)?.firstOrNull()?.url,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(look.headerArtworkSize)
                .clip(look.headerArtworkShape))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = look.headerTitleStyle,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis)
            Text(
                text = track.artists.joinToString(", ") { it.name },
                style = look.headerArtistStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            track.album?.let { album ->
                Text(
                    text = album.title,
                    style = look.headerAlbumStyle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun buildTrackMenuItems(
    track: MetadataTrack,
    state: TrackOptionsState,
    onAction: (TrackOptionsAction) -> Unit,
    onAlbumClick: () -> Unit,
    isInJam: Boolean = false,
    isJamGuest: Boolean = false): List<AdaptiveMenuItem> = buildList {
    if (isInJam) {
        add(
            AdaptiveMenuItem(
                icon = Iconsax.IconsaxAddSquare,
                label = stringResource(Res.string.track_options_add_to_jam),
                onClick = { onAction(TrackOptionsAction.AddToJam) }))
    }

    // A guest's queue is the shared jam queue — mutating it locally is not
    // allowed, so queue actions are replaced by "Add to Jam".
    if (!isJamGuest) {
        if (!state.isInQueue && !state.isCurrentlyPlaying) {
            add(
                AdaptiveMenuItem(
                    icon = Iconsax.IconsaxNext,
                    label = stringResource(Res.string.track_options_play_next),
                    onClick = { onAction(TrackOptionsAction.PlayNext) }))
        } else if (state.isInQueue && !state.isCurrentlyPlaying) {
            add(
                AdaptiveMenuItem(
                    icon = Iconsax.IconsaxNext,
                    label = stringResource(Res.string.track_options_move_to_next),
                    onClick = { onAction(TrackOptionsAction.PlayNext) }))
        }

        if (!state.isInQueue) {
            add(
                AdaptiveMenuItem(
                    icon = Iconsax.IconsaxAddSquare,
                    label = stringResource(Res.string.player_add_to_queue_content_description),
                    onClick = { onAction(TrackOptionsAction.AddToQueue) }))
        } else {
            add(
                AdaptiveMenuItem(
                    icon = Iconsax.IconsaxMusicSquareRemove,
                    label = stringResource(Res.string.track_options_remove_from_queue),
                    onClick = { onAction(TrackOptionsAction.RemoveFromQueue) }))
        }
    }

    // A radio replaces what's coming up, which a jam guest can't do.
    if (!isJamGuest) {
        add(
            AdaptiveMenuItem(
                icon = Iconsax.IconsaxMusicCircle,
                label = stringResource(Res.string.track_options_start_radio),
                onClick = { onAction(TrackOptionsAction.StartRadio) }))
    }

    add(
        AdaptiveMenuItem(
            icon = if (state.isFavorite) Iconsax.IconsaxHeart2 else Iconsax.IconsaxHeart,
            label = if (state.isFavorite) stringResource(Res.string.track_options_remove_from_favorites) else stringResource(Res.string.track_options_save_as_favorite),
            onClick = { onAction(TrackOptionsAction.ToggleFavorite) }))

    add(
        AdaptiveMenuItem(
            icon = Iconsax.IconsaxMusicPlaylist,
            label = stringResource(Res.string.track_options_add_to_playlist),
            onClick = { onAction(TrackOptionsAction.AddToPlaylist) }))

    if (state.canRemoveFromPlaylist) {
        add(
            AdaptiveMenuItem(
                icon = Iconsax.IconsaxMusicSquareRemove,
                label = stringResource(Res.string.track_options_remove_from_playlist),
                onClick = { onAction(TrackOptionsAction.RemoveFromPlaylist) }))
    }

    add(
        AdaptiveMenuItem(
            icon = Iconsax.IconsaxDirectboxReceive,
            label = stringResource(Res.string.track_options_download),
            onClick = { onAction(TrackOptionsAction.Download) }))

    if (BLACKLIST_OFFERED) add(
        AdaptiveMenuItem(
            icon = Iconsax.IconsaxMusicSquareRemoveFilled,
            label = if (state.isBlacklisted) stringResource(Res.string.blacklist_remove) else stringResource(Res.string.blacklist_add),
            onClick = { onAction(TrackOptionsAction.ToggleBlacklist) }))

    if (!track.externalUri.isNullOrBlank()) {
        add(
            AdaptiveMenuItem(
                icon = Iconsax.IconsaxShare,
                label = stringResource(Res.string.track_options_share),
                onClick = { onAction(TrackOptionsAction.Share) }))
    }

    if (track.album != null) {
        add(
            AdaptiveMenuItem(
                icon = Iconsax.IconsaxCd,
                label = stringResource(Res.string.player_go_to_album),
                onClick = onAlbumClick))
    }
}
