/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import org.spotube.spotube.core.navigation.Routes
import org.spotube.spotube.core.ui.theming.AppIcon
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import org.jetbrains.compose.resources.stringResource
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.spotube.core.audioplayer.LoopState
import org.spotube.spotube.modules.shell.PlayerHeartButton
import org.spotube.spotube.modules.shell.PlayerUiState
import org.spotube.spotube.modules.shell.formatPlayerTime
import org.spotube.spotube.resources.iconsax.*
import spotube.composeapp.generated.resources.*

/** Makes the system Back button close whatever is on top, while SpottyFly is in use. */
@Composable
internal fun SpottyFlyBack(enabled: Boolean, onBack: () -> Unit) {
    val active = LocalSpottyFly.current != null
    val state = rememberNavigationEventState(currentInfo = NavigationEventInfo.None)
    NavigationBackHandler(state = state, isBackEnabled = active && enabled, onBackCompleted = onBack)
}

/** The full-screen player. The state, and every action, stay in upstream's AppExpandedPlayer. */
@Composable
internal fun SpottyFlyPlayerBody(
    state: PlayerUiState,
    seekProgress: Float,
    onSeek: (Float) -> Unit,
    onSeekFinished: () -> Unit,
    isJamGuest: Boolean,
    onCollapse: () -> Unit,
    onMore: () -> Unit,
    onQueue: () -> Unit,
    onShuffle: () -> Unit,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onLoop: () -> Unit,
    onArtist: (String) -> Unit,
    lyrics: @Composable () -> Unit,
    onOpen: (Routes) -> Unit,
) {
    val colors = MillenniumTheme.colors
    Box(Modifier.fillMaxSize()) {
        ColourWash(state.coverModel, Modifier.fillMaxSize(), strength = 0.45f)
        Column(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
                .verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RoundButton(
                    SpottyFlyIcons.Down, stringResource(Res.string.player_collapse_content_description),
                    onClick = onCollapse,
                )
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Words(stringResource(Res.string.player_now_playing), 11, color = colors.muted)
                    Words(state.album, 13, weight = FontWeight.Bold)
                }
                RoundButton(
                    SpottyFlyIcons.More, stringResource(Res.string.player_options_content_description),
                    onClick = onMore,
                )
            }
            Cover(
                state.coverModel,
                Modifier.fillMaxWidth().aspectRatio(1f).spottyFlySwipeTracks(!isJamGuest, onNext, onPrevious),
                RoundedCornerShape(8.dp),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Words(state.title, 22, weight = FontWeight.ExtraBold)
                    val artist = state.artistList.firstOrNull { it.id != null }?.id
                    Words(
                        state.artists, 15,
                        Modifier.clickable(enabled = artist != null) { artist?.let(onArtist) },
                        color = colors.muted,
                    )
                }
                PlayerHeartButton()
            }
            Column {
                SpottyFlySeekBar(
                    value = seekProgress,
                    bufferedProgress = state.bufferedProgress,
                    isBuffering = state.isBuffering,
                    onValueChange = onSeek,
                    onValueChangeFinished = onSeekFinished,
                    enabled = state.seekDuration.inWholeMilliseconds > 0L,
                    label = stringResource(Res.string.player_seek_label),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Words(formatPlayerTime(state.position), 11, color = colors.muted)
                    Words(formatPlayerTime(state.displayDuration), 11, color = colors.muted)
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RoundButton(
                    SpottyFlyIcons.Shuffle,
                    stringResource(if (state.isShuffling) Res.string.player_disable_shuffle_content_description else Res.string.player_enable_shuffle_content_description),
                    tint = if (state.isShuffling) colors.accent else colors.text,
                    enabled = !isJamGuest,
                    onClick = onShuffle,
                )
                RoundButton(
                    SpottyFlyIcons.Previous, stringResource(Res.string.player_previous_content_description),
                    size = 56.dp, iconSize = 32.dp, enabled = !isJamGuest, onClick = onPrevious,
                )
                val showPause = state.isPlaying || state.isBuffering
                RoundButton(
                    if (showPause) SpottyFlyIcons.Pause else SpottyFlyIcons.Play,
                    stringResource(if (showPause) Res.string.player_pause_content_description else Res.string.player_play_content_description),
                    size = 68.dp, iconSize = 32.dp, background = colors.text, tint = colors.background,
                    onClick = onPlayPause,
                )
                RoundButton(
                    SpottyFlyIcons.Next, stringResource(Res.string.player_next_content_description),
                    size = 56.dp, iconSize = 32.dp, enabled = !isJamGuest, onClick = onNext,
                )
                RoundButton(
                    when (state.loopState) {
                        LoopState.NONE -> SpottyFlyIcons.Repeat
                        LoopState.ONE -> SpottyFlyIcons.RepeatOne
                        LoopState.ALL -> SpottyFlyIcons.Repeat
                    },
                    stringResource(
                        when (state.loopState) {
                            LoopState.NONE -> Res.string.player_loop_mode_none
                            LoopState.ONE -> Res.string.player_loop_mode_one
                            LoopState.ALL -> Res.string.player_loop_mode_all
                        }
                    ),
                    tint = if (state.loopState == LoopState.NONE) colors.text else colors.accent,
                    enabled = !isJamGuest,
                    onClick = onLoop,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                SpottyFlyDevicesButton()
                Spacer(Modifier.weight(1f))
                Row(
                    Modifier.clip(RoundedCornerShape(50)).background(colors.raised).clickable(onClick = onQueue)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AppIcon(SpottyFlyIcons.Queue, null, Modifier.size(20.dp), tint = colors.text)
                    Words(stringResource(Res.string.queue_title), 13, weight = FontWeight.Bold)
                }
            }
            lyrics()
            SpottyFlyPlayerInfo(!isJamGuest, onQueue, onOpen)
            Spacer(Modifier.height(24.dp))
        }
    }
}
