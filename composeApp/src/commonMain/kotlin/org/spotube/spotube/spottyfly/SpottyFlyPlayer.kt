/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import org.koin.mp.KoinPlatformTools
import org.spotube.spotube.core.audioplayer.QueueEntry
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.size.Size
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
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
    onOtherVersion: () -> Unit,
    onQueue: () -> Unit,
    onShuffle: () -> Unit,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onLoop: () -> Unit,
    onArtist: (String) -> Unit,
    lyrics: @Composable () -> Unit,
    onOpen: (Routes) -> Unit,
    onEqualizer: () -> Unit = {},
) {
    val colors = MillenniumTheme.colors
    val glass = glassOn(GlassArea.Player)
    val behind = rememberHazeState()
    // A book or podcast has its own controls.
    val broadcast: SpottyFlyBroadcast? = remember { KoinPlatformTools.defaultContext().getOrNull()?.getOrNull<SpottyFlyBroadcast>() }
    val spoken = broadcast?.let {
        val saved by it.saved.collectAsState()
        val url = (state.currentQueueEntry as? QueueEntry.LocalTrack)?.url
        remember(url, saved.origins) { url?.let(broadcast::originOf) }
    }
    // So does a live station, which can say what song it is playing.
    val radio = (state.currentQueueEntry as? QueueEntry.LocalTrack)?.takeIf { spoken == null && isLiveRadio(it) }
    val station: SpottyFlyOnAir? = remember { KoinPlatformTools.defaultContext().getOrNull()?.getOrNull<SpottyFlyOnAir>() }
    val onAir = station?.let {
        val now by it.now.collectAsState()
        now?.takeIf { heard -> heard.url == radio?.url }
    }
    val art: Any? = onAir?.match?.art() ?: state.coverModel
    // The DJ takes the cover's place for music; a book or a station has its own page.
    val djay = djInPlayer()?.takeIf { spoken == null && radio == null }
    CompositionLocalProvider(LocalPlayerGlass provides behind.takeIf { glass }) {
    Box(Modifier.fillMaxSize()) {
        if (glass) PlayerBackdrop(art, Modifier.fillMaxSize().hazeSource(behind))
        else ColourWash(art, Modifier.fillMaxSize(), strength = 0.45f)
        val header: @Composable () -> Unit = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RoundButton(
                    SpottyFlyIcons.Down, stringResource(Res.string.player_collapse_content_description),
                    modifier = Modifier.playerGlass(RoundedCornerShape(22.dp)),
                    onClick = onCollapse,
                )
                if (djay != null) SpottyFlyDjHeading(djay, Modifier.weight(1f))
                else Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Words(
                        stringResource(
                            when {
                                spoken?.book == true -> Res.string.spottyfly_spoken_book
                                spoken?.book == false -> Res.string.spottyfly_spoken_podcast
                                radio != null -> Res.string.spottyfly_broadcast_radio
                                else -> Res.string.player_now_playing
                            }
                        ),
                        11, color = colors.muted,
                    )
                    Words(radio?.name ?: state.album, 13, weight = FontWeight.Bold)
                }
                if (spoken == null && radio == null) RoundButton(
                    SpottyFlyIcons.Jam, stringResource(Res.string.jam_screen_title),
                    modifier = Modifier.playerGlass(RoundedCornerShape(22.dp)),
                ) { onOpen(Routes.Jam) }
                else if (radio != null) Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { SpottyFlyStationHeart(radio) }
                else Spacer(Modifier.size(44.dp))
            }
        }
        // A station's page has nothing below its controls, so the picture shrinks until they all fit.
        if (radio != null) FitPage(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
            header = header,
            art = { SpottyFlyRadioArt(radio.name, onAir?.match, Modifier.fillMaxSize().artFlightEnd()) },
            controls = {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    SpottyFlyRadioControls(onAir, state, isJamGuest, onPlayPause, onOpen, onEqualizer)
                }
            },
        )
        else         Column(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
                .verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            header()
            // A swipe would skip a whole file of a book by accident.
            Box(Modifier.fillMaxWidth().aspectRatio(1f).artFlightEnd().spottyFlySwipeTracks(!isJamGuest && spoken == null && radio == null, onNext, onPrevious)) {
                if (djay != null) SpottyFlyDjBooth(djay, state, Modifier.fillMaxSize())
                else Cover(state.coverModel, Modifier.fillMaxSize(), RoundedCornerShape(8.dp))
            }
            if (djay != null) SpottyFlyDjNote(djay)
            if (spoken != null) SpottyFlySpokenControls(spoken, state, isJamGuest, onPlayPause, onEqualizer)
            else {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Words(state.title, 22, Modifier.weight(1f), weight = FontWeight.ExtraBold)
                    // Level with the title; its larger touch area doesn't push the artist down.
                    Box(Modifier.height(30.dp).wrapContentHeight(unbounded = true)) { PlayerHeartButton() }
                    Box(Modifier.height(30.dp).wrapContentHeight(unbounded = true)) {
                        RoundButton(
                            SpottyFlyIcons.More, stringResource(Res.string.player_options_content_description),
                            onClick = onMore,
                        )
                    }
                }
                val artist = state.artistList.firstOrNull { it.id != null }?.id
                val status = spottyFlyStatus(state)
                if (status != null) SpottyFlyStatusLine(status, state, 15)
                else Words(
                    state.artists, 15,
                    Modifier.clickable(enabled = artist != null) { artist?.let(onArtist) },
                    color = colors.muted,
                )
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
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Words(formatPlayerTime(state.position), 11, color = colors.muted)
                    SpottyFlyCopyChip(state, Modifier.weight(1f).padding(horizontal = 8.dp), onOtherVersion)
                    Words(formatPlayerTime(state.displayDuration), 11, color = colors.muted)
                }
            }
            Row(
                Modifier.fillMaxWidth()
                    .then(if (glass) Modifier.playerGlass(RoundedCornerShape(44.dp)).padding(horizontal = 8.dp, vertical = 6.dp) else Modifier),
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
                    Modifier.playerGlass(RoundedCornerShape(50), colors.raised).clip(RoundedCornerShape(50)).clickable(onClick = onQueue)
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
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    }
}

/** What the player's glass shows, when the player is glass. */
private val LocalPlayerGlass = staticCompositionLocalOf<HazeState?> { null }

/** Glass on the full player; without it, [solid] (or nothing). */
@Composable
internal fun Modifier.playerGlass(shape: RoundedCornerShape, solid: Color = Color.Transparent): Modifier {
    val behind = LocalPlayerGlass.current ?: return background(solid, shape)
    return calmGlass(shape, MillenniumTheme.colors.raised, behind)
}

/** The cover, large and soft, so that the glass has colour and shape to bend. */
@Composable
private fun PlayerBackdrop(model: Any?, modifier: Modifier) {
    val background = MillenniumTheme.colors.background
    val context = LocalPlatformContext.current
    Box(modifier.background(background)) {
        if (model != null && model != "") AsyncImage(
            model = ImageRequest.Builder(context).data(model).size(Size(48, 48)).build(),
            contentDescription = null,
            modifier = Modifier.fillMaxSize().blur(48.dp),
            contentScale = ContentScale.Crop,
            filterQuality = FilterQuality.Medium,
            alpha = 0.7f,
        )
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, background.copy(alpha = 0.75f)))))
    }
}

/** A header, a square picture and controls; the picture gives up height, and only then does the page scroll. */
@Composable
private fun FitPage(
    modifier: Modifier,
    header: @Composable () -> Unit,
    art: @Composable () -> Unit,
    controls: @Composable () -> Unit,
) {
    BoxWithConstraints(modifier) {
        val tall = constraints.maxHeight
        Layout(
            contents = listOf(header, art, controls),
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp),
        ) { (top, picture, bottom), limits ->
            val wide = limits.maxWidth
            val loose = limits.copy(minHeight = 0)
            val gap = 16.dp.roundToPx()
            val tops = top.map { it.measure(loose) }
            val bottoms = bottom.map { it.measure(loose) }
            val used = tops.sumOf { it.height } + bottoms.sumOf { it.height } + gap * 2
            val side = (tall - 16.dp.roundToPx() - used).coerceIn(minOf(160.dp.roundToPx(), wide), wide)
            val squares = picture.map { it.measure(Constraints.fixed(side, side)) }
            layout(wide, used + side) {
                var y = 0
                tops.forEach { it.place(0, y); y += it.height }
                y += gap
                squares.forEach { it.place((wide - side) / 2, y) }
                y += side + gap
                bottoms.forEach { it.place(0, y); y += it.height }
            }
        }
    }
}
