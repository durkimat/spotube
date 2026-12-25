/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import dev.chrisbanes.haze.HazeState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import org.koin.compose.koinInject
import org.spotube.spotube.core.navigation.NavigationCommands
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.spotube.core.ui.theming.AppIcon
import spotube.composeapp.generated.resources.*

/** A thin white line with a small round handle. Tap or drag anywhere along it. */
@Composable
internal fun SpottyFlySeekBar(
    value: Float,
    bufferedProgress: Float,
    isBuffering: Boolean,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    enabled: Boolean,
    label: String,
    modifier: Modifier = Modifier,
) {
    val colors = MillenniumTheme.colors
    val played = value.coerceIn(0f, 1f)
    val buffered = bufferedProgress.coerceIn(0f, 1f)
    val change by rememberUpdatedState(onValueChange)
    val finished by rememberUpdatedState(onValueChangeFinished)
    Canvas(
        modifier.height(32.dp).semantics {
            contentDescription = label
            progressBarRangeInfo = ProgressBarRangeInfo(played, 0f..1f)
            if (enabled) setProgress { change(it.coerceIn(0f, 1f)); finished(); true }
        }.pointerInput(enabled) {
            if (!enabled) return@pointerInput
            val edge = 6.dp.toPx()
            fun at(x: Float) = ((x - edge) / (size.width - 2 * edge)).coerceIn(0f, 1f)
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                change(at(down.position.x))
                drag(down.id) { it.consume(); change(at(it.position.x)) }
                finished()
            }
        }
    ) {
        val edge = 6.dp.toPx()
        val thick = 4.dp.toPx()
        val width = size.width - 2 * edge
        val top = (size.height - thick) / 2
        val round = CornerRadius(thick / 2)
        drawRoundRect(colors.text.copy(alpha = 0.22f), Offset(edge, top), Size(width, thick), round)
        if (buffered > played) drawRoundRect(
            colors.text.copy(alpha = if (isBuffering) 0.45f else 0.32f), Offset(edge, top), Size(width * buffered, thick), round,
        )
        drawRoundRect(colors.text, Offset(edge, top), Size(width * played, thick), round)
        drawCircle(colors.text, edge, Offset(edge + width * played, size.height / 2))
    }
}

/** Save the song to Liked Songs: a plus, or a filled tick once saved. */
@Composable
internal fun SpottyFlyLikeButton(liked: Boolean, enabled: Boolean, description: String, onClick: () -> Unit) {
    val colors = MillenniumTheme.colors
    Box(contentAlignment = Alignment.Center) {
        RoundButton(
            if (liked) SpottyFlyIcons.Disc else SpottyFlyIcons.Add, description,
            iconSize = 26.dp, tint = if (liked) colors.accent else colors.text, enabled = enabled, onClick = onClick,
        )
        // Cut out of the disc, so it goes on top.
        if (liked) AppIcon(SpottyFlyIcons.Check, null, Modifier.size(26.dp), tint = colors.background)
    }
}

/** The small player's play and pause: the bare shape, with no button around it. */
@Composable
internal fun SpottyFlyPlayButton(playing: Boolean, enabled: Boolean, onClick: () -> Unit) {
    RoundButton(
        if (playing) SpottyFlyIcons.Pause else SpottyFlyIcons.Play,
        stringResource(if (playing) Res.string.player_pause_content_description else Res.string.player_play_content_description),
        iconSize = 26.dp, enabled = enabled, onClick = onClick,
    )
}

/** The back arrow over a playlist or album page; once scrolled, a solid bar with its name and play. */
@Composable
internal fun SpottyFlyPageBar(title: String, solid: Boolean, playing: Boolean, onPlay: (() -> Unit)?, behind: HazeState? = null) {
    val colors = MillenniumTheme.colors
    val navigation: NavigationCommands = koinInject()
    Row(
        Modifier.fillMaxWidth().then(
            if (solid && behind != null && glassOn(GlassArea.TopBar)) Modifier.calmGlass(RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp), colors.raised, behind)
            else Modifier.background(if (solid) colors.raised else Color.Transparent)
        )
            .statusBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RoundButton(
            SpottyFlyIcons.Back, stringResource(Res.string.common_back),
            background = if (solid) Color.Transparent else colors.background.copy(alpha = 0.5f),
            size = 40.dp, onClick = { navigation.pop() },
        )
        Words(title, 16, Modifier.weight(1f).padding(horizontal = 12.dp), FontWeight.Bold)
        if (onPlay != null) RoundButton(
            if (playing) SpottyFlyIcons.Pause else SpottyFlyIcons.Play,
            stringResource(if (playing) Res.string.player_pause_content_description else Res.string.player_play_content_description),
            size = 40.dp, iconSize = 20.dp, background = colors.accent, tint = colors.background, onClick = onPlay,
        )
    }
}
