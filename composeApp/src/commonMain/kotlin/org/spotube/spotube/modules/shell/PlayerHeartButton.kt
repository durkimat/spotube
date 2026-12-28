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

package org.spotube.spotube.modules.shell


import org.koin.compose.koinInject
import org.spotube.spotube.core.audioplayer.crossfade.NowPlayingDisplay
import org.spotube.spotube.core.ui.theming.AppIcon
import org.spotube.millennium.composables.MillenniumIconButton
import org.spotube.millennium.composables.MillenniumIconButtonStyle
import androidx.compose.foundation.shape.CircleShape

import org.spotube.spotube.core.ui.theming.AppTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.spotube.spotube.core.audioplayer.QueueEntry
import org.spotube.spotube.modules.saved_tracks.SavedState
import org.spotube.spotube.modules.saved_tracks.SavedTracksRepository
import org.spotube.spotube.modules.saved_tracks.rememberIsSavedTracks
import org.spotube.spotube.resources.iconsax.Iconsax
import org.spotube.spotube.resources.iconsax.IconsaxHeart
import org.spotube.spotube.resources.iconsax.IconsaxHeart2
import org.jetbrains.compose.resources.stringResource
import spotube.composeapp.generated.resources.Res
import spotube.composeapp.generated.resources.player_like_content_description
import spotube.composeapp.generated.resources.player_unlike_content_description

@Composable
fun PlayerHeartButton(
    repository: SavedTracksRepository = koinInject(),
    nowPlaying: NowPlayingDisplay = koinInject()) {
    // The track the player shows, which a crossfade's first half keeps on the outgoing one.
    val currentQueueEntry by nowPlaying.entry.collectAsStateWithLifecycle()
    val currentTrackId = (currentQueueEntry as? QueueEntry.StreamingTrack)?.track?.id
    val isSavedTrackState =
        rememberIsSavedTracks(trackIds = currentTrackId?.let { listOf(it) } ?: emptyList())
    val savedTrackIds by repository.savedTracksIdsFlow.collectAsStateWithLifecycle()
    val pendingSavedTrackIds by repository.pendingSavedTrackIds.collectAsStateWithLifecycle()

    val isInSavedIds = if (currentTrackId != null) currentTrackId in savedTrackIds else false
    val isLiked = if (isSavedTrackState is SavedState.Success) {
        isSavedTrackState.data.firstOrNull() == true || isInSavedIds
    } else {
        isInSavedIds
    }

    // SpottyFly: these players name the station, so on the radio the heart is for the station.
    if (org.spotube.spotube.spottyfly.LocalSpottyFly.current != null &&
        org.spotube.spotube.spottyfly.isLiveRadio(currentQueueEntry)
    ) {
        org.spotube.spotube.spottyfly.SpottyFlyStationHeart(currentQueueEntry as QueueEntry.LocalTrack)
        return
    }

    // SpottyFly: its own small heart, filled once the song is saved.
    if (org.spotube.spotube.spottyfly.LocalSpottyFly.current != null) {
        org.spotube.spotube.spottyfly.SpottyFlyLikeButton(
            liked = isLiked,
            enabled = currentTrackId != null && currentTrackId !in pendingSavedTrackIds,
            description = stringResource(if (isLiked) Res.string.player_unlike_content_description else Res.string.player_like_content_description),
        ) { currentTrackId?.let { repository.toggleSavedTrack(it, isLiked) } }
        return
    }

    MillenniumIconButton(
        onClick = { currentTrackId?.let { repository.toggleSavedTrack(it, isLiked) } },
        enabled = currentTrackId != null,
        loading = currentTrackId != null && currentTrackId in pendingSavedTrackIds,
        style = MillenniumIconButtonStyle.Secondary) {
        AppIcon(
            imageVector = if (isLiked) Iconsax.IconsaxHeart2 else Iconsax.IconsaxHeart,
            contentDescription = stringResource(if (isLiked) Res.string.player_unlike_content_description else Res.string.player_like_content_description),
            tint = if (isLiked) AppTheme.colors.primary else AppTheme.colors.onSurfaceVariant)
    }
}
