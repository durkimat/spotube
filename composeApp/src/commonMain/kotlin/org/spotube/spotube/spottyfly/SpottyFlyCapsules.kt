/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.spotube.core.audioplayer.QueueEntry
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.offset
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.spotube.modules.shell.PlayerUiState

/** The one shape of the floating player, the tab bar and its two buttons. */
internal val Capsule = RoundedCornerShape(50)

/** The space at each side of the floating bars. */
internal val CapsuleMargin = 16.dp

internal val TabCapsuleHeight = 64.dp
private val PlayerCapsuleHeight = 56.dp

/** The gap under the tab bar, above the phone's own navigation bar. */
internal val TabCapsuleLift = 8.dp

/** The glass behind a sheet that slides up over the app, or null where sheets stay as they are. */
@Composable
internal fun spottyFlySheetGlass(shape: RoundedCornerShape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)): Modifier? {
    val calm = LocalCalm.current ?: return null
    if (LocalSpottyFly.current == null || !glassOn(GlassArea.Menus)) return null
    return Modifier.calmGlass(shape, MillenniumTheme.colors.raised, calm.app, panel = true)
}

/** The same glass for a box in the middle of the screen. */
@Composable
internal fun spottyFlyDialogGlass(): Modifier? = spottyFlySheetGlass(RoundedCornerShape(20.dp))

/** A glass box's title and button rows: nothing of their own, so the glass carries through. */
@Composable
internal fun spottyFlyDialogBar(): Brush? = spottyFlyDialogGlass()?.let { SolidColor(Color.Transparent) }

@Composable
internal fun Modifier.capsuleGlass(): Modifier {
    val calm = LocalCalm.current ?: return this
    val base = MillenniumTheme.colors.raised
    return if (glassOn(GlassArea.Bars)) calmGlass(Capsule, base, calm.pages) else background(base, Capsule)
}

/**
 * The mini player as a capsule. It takes the same room in the layout whether the bars are folded or not;
 * folding only slides it down into the tab bar's row and narrows it between the two buttons there.
 */
/** Opens the full player; provided by the shell. */
internal val LocalExpandPlayer = androidx.compose.runtime.staticCompositionLocalOf<(() -> Unit)?> { null }

@Composable
internal fun CalmFloatingPlayer(
    state: PlayerUiState,
    modifier: Modifier,
    onExpand: (() -> Unit)?,
    artModifier: Modifier,
    onPlayPause: () -> Unit,
    heartButton: @Composable () -> Unit,
) {
    val colors = MillenniumTheme.colors
    val merge = LocalBarMerge.current
    // The heart goes as soon as the capsule starts to narrow, to leave the title its room.
    val folded by remember(merge) { derivedStateOf { merge() > 0.1f } }
    val expand = onExpand ?: LocalExpandPlayer.current
    val status = spottyFlyStatus(state)
    // The height the shell expects; the capsule sits at the top of it, leaving a gap above the tabs.
    Box(modifier.fillMaxWidth().height(80.dp)) {
        Box(
            Modifier
                .layout { measurable, constraints ->
                    // Narrow first, then down: half way folded it would otherwise lie under the two buttons.
                    val side = lerp(CapsuleMargin, 80.dp, (merge() * 5f).coerceIn(0f, 1f)).roundToPx()
                    val placed = measurable.measure(constraints.offset(horizontal = -2 * side))
                    layout(constraints.maxWidth, placed.height) { placed.place(side, 0) }
                }
                .fillMaxWidth().height(PlayerCapsuleHeight)
                .capsuleGlass()
                .clip(Capsule)
                .then(
                    if (expand == null) Modifier
                    else Modifier.clickable(remember { MutableInteractionSource() }, indication = null, onClick = expand)
                ),
        ) {
            Row(Modifier.fillMaxSize().padding(start = 8.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                val picture = Modifier.size(40.dp).then(artModifier).artFlightStart(state.coverModel)
                val entry = state.currentQueueEntry
                if (entry is QueueEntry.LocalTrack && isLiveRadio(entry)) SpottyFlyRadioCover(entry, picture, Capsule)
                else Cover(state.coverModel, picture, Capsule)
                Column(Modifier.weight(1f).padding(horizontal = if (folded) 4.dp else 10.dp)) {
                    Words(state.title, 14, weight = FontWeight.Bold)
                    val speaker = speakerLine()
                    if (status != null) SpottyFlyStatusLine(status, state, 12)
                    else if (speaker != null) Words(speaker, 12, color = colors.accent, weight = FontWeight.Bold)
                    else if (state.queue.isNotEmpty()) Words(state.artists, 12, color = colors.muted)
                }
                if (!folded) heartButton()
                val recovery: org.spotube.spotube.core.audioplayer.recovery.PlaybackRecoveryService = org.koin.compose.koinInject()
                Box(contentAlignment = Alignment.Center) {
                    SpottyFlyPlayButton(
                        playing = status?.failed != true && (state.isPlaying || state.isBuffering),
                        enabled = state.queue.isNotEmpty(),
                        onClick = { if (status?.failed == true) recovery.retryNow() else onPlayPause() },
                    )
                    if (status?.busy == true) SpottyFlySpinner(Modifier.size(40.dp))
                }
            }
            // How far through the song, along the foot of the capsule.
            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 28.dp).height(2.dp)
                    .graphicsLayer {
                        alpha = 1f - merge().coerceIn(0f, 1f)
                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f)
                        scaleX = state.progress.coerceIn(0f, 1f)
                    }
                    .background(colors.accent, Capsule)
            )
        }
    }
}
