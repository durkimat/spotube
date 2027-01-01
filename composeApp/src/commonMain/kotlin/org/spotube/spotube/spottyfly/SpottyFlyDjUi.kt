/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.runtime.MutableLongState
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.layout.aspectRatio
import org.koin.compose.getKoin
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import coil3.size.Size as PictureSize
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.spotube.core.audioplayer.AudioPlayerInterface
import org.spotube.spotube.core.audioplayer.AudioPlayerQueue
import org.spotube.spotube.core.audioplayer.QueueEntry
import org.spotube.spotube.core.ui.theming.SpotubeTheme
import org.spotube.spotube.core.ui.theming.engine.ThemeRuntime
import org.spotube.spotube.modules.lyrics.LyricsView
import org.spotube.spotube.modules.lyrics.LyricsViewModel
import org.spotube.spotube.modules.settings.SettingsRepository
import org.spotube.spotube.modules.settings.Theme
import org.spotube.spotube.modules.shell.PlayerHeartButton
import org.spotube.spotube.modules.shell.PlayerUiState
import org.spotube.spotube.modules.shell.formatPlayerTime
import org.spotube.spotube.modules.shell.player_queue.PlayerQueueContent
import org.spotube.spotube.modules.shell.rememberPlayerUiState
import spotube.composeapp.generated.resources.*

internal val DjCharacter.label: StringResource
    get() = when (this) {
        DjCharacter.Deadpan -> Res.string.spottyfly_dj_deadpan
        DjCharacter.Intern -> Res.string.spottyfly_dj_intern
        DjCharacter.Fly -> Res.string.spottyfly_dj_fly
        DjCharacter.Host -> Res.string.spottyfly_dj_host
        DjCharacter.Honey -> Res.string.spottyfly_dj_honey
        DjCharacter.Zip -> Res.string.spottyfly_dj_zip
        DjCharacter.Glo -> Res.string.spottyfly_dj_glo
        DjCharacter.Dot -> Res.string.spottyfly_dj_dot
        DjCharacter.Flutter -> Res.string.spottyfly_dj_flutter
        DjCharacter.Hamish -> Res.string.spottyfly_dj_hamish
    }

internal val DjCharacter.about: StringResource
    get() = when (this) {
        DjCharacter.Deadpan -> Res.string.spottyfly_dj_deadpan_about
        DjCharacter.Intern -> Res.string.spottyfly_dj_intern_about
        DjCharacter.Fly -> Res.string.spottyfly_dj_fly_about
        DjCharacter.Host -> Res.string.spottyfly_dj_host_about
        DjCharacter.Honey -> Res.string.spottyfly_dj_honey_about
        DjCharacter.Zip -> Res.string.spottyfly_dj_zip_about
        DjCharacter.Glo -> Res.string.spottyfly_dj_glo_about
        DjCharacter.Dot -> Res.string.spottyfly_dj_dot_about
        DjCharacter.Flutter -> Res.string.spottyfly_dj_flutter_about
        DjCharacter.Hamish -> Res.string.spottyfly_dj_hamish_about
    }

private val DjMood.ask: StringResource
    get() = theme.label

private val SOFT = Color(0xFFB4B4BE)
private val CHIP = Color(0x24FFFFFF)
private val RIM = Color(0x2BFFFFFF)

/** What fills the middle of the studio: the DJ, or one of the buttons under the controls. */
private enum class Showing { Booth, Lyrics, Queue }

/**
 * The DJ's studio, over the whole app while open. It is dark whatever the app's theme is: it is a room at night, and
 * only the accent follows. While it is shut and the DJ is on, The Fly may drop in on what is behind.
 */
@Composable
internal fun SpottyFlyDjStudio(dj: SpottyFlyDj = koinInject()) {
    val state by dj.state.collectAsState()
    if (!state.open) {
        if (state.on && state.visits && LocalSpottyFly.current != null) SpottyFlyDjVisits(state.character)
        return
    }
    val settings: SettingsRepository = koinInject()
    val runtime: ThemeRuntime = koinInject()
    val chosen by settings.userSettings.collectAsState()
    val theme by runtime.precompiled.collectAsState()
    val dark = remember(chosen) { chosen.copy(theme = Theme.DARK) }
    SpotubeTheme(settings = dark, precompiled = theme) { Studio(dj, state) }
}

@Composable
private fun Studio(dj: SpottyFlyDj, state: DjState) {
    val queue: AudioPlayerQueue = koinInject()
    val player: AudioPlayerInterface = koinInject()
    val shown = rememberPlayerUiState(player, queue)
    val accent = MillenniumTheme.colors.accent
    var showing by remember { mutableStateOf(Showing.Booth) }
    var tapped by remember { mutableStateOf(false) }
    // Shared with the backdrop, which softens the cover just where the bars stand.
    val motion = remember { Motion() }
    val frame = remember { mutableLongStateOf(0L) }
    var booth by remember { mutableStateOf(Rect.Zero) }
    SpottyFlyBack(true) { if (showing != Showing.Booth) showing = Showing.Booth else dj.close() }
    Box(
        Modifier.fillMaxSize().background(Color(0xFF0B090D))
            // Nothing behind is to be touched through it.
            .clickable(remember { MutableInteractionSource() }, indication = null) {},
    ) {
        if (showing == Showing.Booth) Backdrop(shown.coverModel, accent) {
            frame.longValue // Redraw each frame.
            barsPath(booth, motion)
        } else SoftBackdrop(shown.coverModel, accent)
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Header(state, accent) { dj.close() }
            Box(Modifier.fillMaxWidth().weight(1f).onGloballyPositioned { booth = it.boundsInRoot() }) {
                when (showing) {
                    Showing.Booth -> Booth(state, shown, accent, motion, frame) { tapped = true }
                    Showing.Lyrics -> Pane { Lyrics() }
                    Showing.Queue -> Pane { PlayerQueueContent(modifier = Modifier.fillMaxSize()) }
                }
            }
            Hint(state, accent)
            Panel(dj, state, shown)
            Tools(showing) { showing = if (showing == it) Showing.Booth else it }
        }
    }
    if (tapped) DjSheet(dj, state, accent) { tapped = false }
}

/** The cover of what is playing, soft and dim: behind the words and the queue. */
@Composable
private fun SoftBackdrop(art: Any?, accent: Color) {
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(accent.copy(alpha = 0.25f), Color.Transparent))))
        if (art != null && art != "") Cover(art, Modifier.fillMaxSize().blur(18.dp), small = true, alpha = 0.75f)
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = 0.4f), 0.35f to Color.Black.copy(alpha = 0.15f),
                    0.75f to Color(0xF00B090D), 1f to Color(0xFF0B090D),
                )
            )
        )
    }
}

/**
 * The cover of what is playing behind the DJ, whole and sharp so that it can be made out, fading away at its foot.
 * It is soft only inside [glass], which is where the analyser's bars are.
 */
@Composable
private fun Backdrop(art: Any?, accent: Color, glass: () -> Path) {
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(accent.copy(alpha = 0.25f), Color.Transparent))))
        if (art == null || art == "") return@Box
        val square = Modifier.statusBarsPadding().padding(top = 72.dp).fillMaxWidth().aspectRatio(1f)
        Cover(art, square)
        Box(square.background(Brush.verticalGradient(0.6f to Color.Transparent, 1f to Color(0xFF0B090D))))
        Box(Modifier.fillMaxSize().drawWithContent { clipPath(glass()) { this@drawWithContent.drawContent() } }) {
            Cover(art, square.blur(14.dp), small = true)
        }
    }
}

@Composable
private fun Cover(art: Any, modifier: Modifier, small: Boolean = false, alpha: Float = 1f) {
    val size = if (small) 96 else 800
    AsyncImage(
        model = ImageRequest.Builder(LocalPlatformContext.current).data(art).size(PictureSize(size, size)).build(),
        contentDescription = null,
        modifier = modifier,
        contentScale = ContentScale.Crop,
        alpha = alpha,
    )
}

@Composable
private fun Header(state: DjState, accent: Color, close: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
        RoundButton(
            SpottyFlyIcons.Down, stringResource(Res.string.spottyfly_dj_close),
            Modifier.align(Alignment.CenterStart), onClick = close,
        )
        Column(Modifier.align(Alignment.Center).padding(horizontal = 52.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Words(
                stringResource(Res.string.spottyfly_dj_title, stringResource(state.character.label)), 15,
                weight = FontWeight.Bold,
            )
            Words(
                stringResource(state.theme?.takeIf { state.on }?.label ?: Res.string.spottyfly_dj_onair), 12,
                color = accent,
            )
            if (state.on) Row(
                Modifier.padding(top = 5.dp), horizontalArrangement = Arrangement.spacedBy(if (state.of > 6) 3.dp else 6.dp),
            ) {
                repeat(state.of) {
                    Box(
                        Modifier.width(if (state.of > 6) 8.dp else 14.dp).height(3.dp).clip(CircleShape)
                            .background(if (it < state.at) accent else CHIP)
                    )
                }
            }
        }
    }
}

/** A picture for a record, fetched small. */
@Composable
private fun label(art: Any?): Painter? {
    if (art == null || art == "") return null
    val context = LocalPlatformContext.current
    val request = remember(art) { ImageRequest.Builder(context).data(art).size(PictureSize(256, 256)).build() }
    return rememberAsyncImagePainter(request)
}

private const val FALL = 1.8f
private const val PEAK_FALL = 0.35f

/** What moves, brought up to date each frame: the analyser's bars, the turning records and the DJ's own time. */
private class Motion {
    val level = FloatArray(SpottyFlySpectrum.BARS)
    val peak = FloatArray(SpottyFlySpectrum.BARS)
    var seconds = 0f
    var turned = 0f
    var nod = 0f
    /** How far into a change of record; past the end when there is none. */
    var move = DJ_MOVE_SECONDS

    fun step(by: Float, heard: FloatArray?, playing: Boolean) {
        seconds += by
        move += by
        if (playing) turned = (turned + by * 200f) % 360f
        for (i in level.indices) {
            level[i] = max(heard?.get(i) ?: 0f, level[i] - FALL * by)
            peak[i] = max(level[i], peak[i] - PEAK_FALL * by)
        }
        // The head goes with the bass where it can be heard, and keeps its own time where it can't.
        val bass = if (heard != null) (level[0] + level[1] + level[2] + level[3]) / 4f
        else if (playing) abs(sin(seconds * 2f * PI.toFloat())) * 0.6f else 0f
        nod += (bass * 12f - nod) * min(1f, by * 14f)
    }
}

/** Which song an entry is. */
private val QueueEntry.song: String get() = (this as? QueueEntry.StreamingTrack)?.track?.id ?: url

/** The DJ at the decks, with the analyser behind. A tap anywhere here is a tap on the DJ. */
@Composable
private fun Booth(
    state: DjState, shown: PlayerUiState, accent: Color, motion: Motion, frames: MutableLongState, onTap: () -> Unit,
) {
    val playing by rememberUpdatedState(shown.isPlaying)
    val talking by rememberUpdatedState(state.talking)
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) withFrameNanos { time ->
            val by = if (last == 0L) 0f else ((time - last) / 1e9f).coerceAtMost(0.1f)
            last = time
            motion.step(by, SpottyFlySpectrum.now(), playing)
            frames.longValue = time
        }
    }
    // The record is changed when the song is, but not as the studio is opened.
    var seen by remember { mutableStateOf(shown.currentQueueEntry?.song) }
    LaunchedEffect(shown.currentQueueEntry?.song) {
        val id = shown.currentQueueEntry?.song
        if (id != null && seen != null && id != seen) motion.move = 0f
        seen = id
    }
    val here = shown.queue.indexOfFirst { it.song == shown.currentQueueEntry?.song }
    val now = label(shown.coverModel)
    val next = label(if (here >= 0) shown.queue.getOrNull(here + 1)?.artworkModel else null)
    val tap = stringResource(Res.string.spottyfly_dj_tap)
    Canvas(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, indication = null, onClickLabel = tap, role = Role.Button, onClick = onTap)) {
        frames.longValue // Redraw each frame.
        // The DJ and its table are drawn on a sheet 340 by 320, at the foot of the room there is.
        val fit = min(size.width / 340f, size.height / 320f)
        val top = size.height - 320f * fit
        analyser(motion, accent, floorOf(size))
        translate((size.width - 340f * fit) / 2, top) {
            scale(fit, Offset.Zero) {
                val move = djMove(motion.move)
                val wag = sin(motion.seconds * if (talking) 22f else 2f) * if (talking) 9f else 3f
                val pose = move ?: DjPose(tilt = sin(motion.seconds * 1.3f) * 2.5f, wing = wag)
                // Legs and tails stay behind the table.
                clipRect(-170f, -400f, 510f, 268f) {
                    translate(170f, 148f + pose.dip + motion.nod) {
                        scale(1.12f, Offset.Zero) {
                            // Low heads are lifted to the same height, and the hands stay where they were.
                            val lift = state.character.head * 0.8f
                            val down = Offset(0f, lift)
                            translate(0f, -lift) {
                                djCast(state.character, pose.copy(left = pose.left + down, right = pose.right + down), accent)
                            }
                        }
                    }
                }
                // Dug out from behind the table, and put down on top of it.
                val landing = motion.move > DJ_MOVE_SECONDS * 0.5f
                fun inHand() {
                    if (move != null && motion.move < DJ_MOVE_SECONDS * 0.66f) {
                        // In the DJ's own measure, but not bobbing once it is on its way down.
                        translate(170f, 148f) {
                            scale(1.12f, Offset.Zero) { djDisc(move.record, now, motion.turned, accent) }
                        }
                    }
                }
                if (!landing) inHand()
                translate(0f, 266f) {
                    // Until the new record is put down, the deck waits for it.
                    djDecks(next, now.takeIf { move == null || motion.move > DJ_MOVE_SECONDS * 0.62f }, motion.turned, accent)
                }
                if (landing) inHand()
            }
        }
    }
}

/** Where the bars stand: on the table, which is drawn at the foot of the room there is. */
private fun floorOf(room: Size) = room.height - 58f * min(room.width / 340f, room.height / 320f)

/** Each bar's place in a room of this size. */
private fun barRect(room: Size, motion: Motion, i: Int, least: Float = room.width / motion.level.size * 0.34f): Rect {
    val slot = room.width / motion.level.size
    val width = slot * 0.68f
    val floor = floorOf(room)
    val left = i * slot + (slot - width) / 2
    return Rect(left, floor - max(least, motion.level[i] * floor * 0.88f), left + width, floor)
}

/** All the bars as one shape, placed where the booth is on the screen. */
private fun barsPath(booth: Rect, motion: Motion) = Path().apply {
    for (i in motion.level.indices) {
        val bar = barRect(booth.size, motion, i).translate(booth.topLeft)
        addRoundRect(RoundRect(bar, CornerRadius(bar.width / 4, bar.width / 4)))
    }
}

/** Glassy bars that follow the music, each with a cap that falls behind it. */
private fun DrawScope.analyser(motion: Motion, accent: Color, floor: Float) {
    for (i in motion.level.indices) {
        val bar = barRect(size, motion, i)
        val corner = CornerRadius(bar.width / 4, bar.width / 4)
        drawRoundRect(
            Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.28f), Color.White.copy(alpha = 0.08f)), bar.top, floor),
            bar.topLeft, bar.size, corner,
        )
        drawRoundRect(Color.White.copy(alpha = 0.3f), bar.topLeft, bar.size, corner, style = Stroke(1.dp.toPx()))
        val cap = floor - max(bar.width / 2, motion.peak[i] * floor * 0.88f) - 6.dp.toPx()
        drawRoundRect(accent, Offset(bar.left, cap), Size(bar.width, 3.dp.toPx()), corner)
    }
}

/** The lyrics or the queue, where the DJ was. */
@Composable
private fun Pane(content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Box(
        Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 6.dp).clip(shape)
            .background(MillenniumTheme.colors.background.copy(alpha = 0.85f))
    ) { content() }
}

@Composable
private fun Lyrics(viewModel: LyricsViewModel = koinViewModel()) {
    val state by viewModel.uiState.collectAsState()
    if (state.lines.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Words(stringResource(Res.string.lyrics_no_lyrics), 15, color = SOFT)
        }
        return
    }
    LyricsView(
        lines = state.lines,
        focusIndex = state.focusIndex,
        activeIndices = state.activeIndices,
        clock = viewModel.clock,
        settings = state.settings,
        songwriters = state.songwriters,
        attribution = state.attribution,
        onSeek = viewModel::seekToMs,
        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
    )
}

/** One short line over the controls: what the DJ is doing about a request, or that it can be tapped. */
@Composable
private fun Hint(state: DjState, accent: Color) {
    val note = when {
        state.asking -> Res.string.spottyfly_ai_thinking
        state.askEmpty -> Res.string.spottyfly_ai_none_found
        state.askProblem != null -> state.askProblem.words
        state.busy -> Res.string.spottyfly_dj_starting
        state.on && state.silent -> Res.string.spottyfly_dj_silent
        else -> Res.string.spottyfly_dj_tap
    }
    Words(
        stringResource(note), 12, Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
        color = if (state.asking) accent else SOFT, lines = 3,
    )
}

/** The song, and its controls. */
@Composable
private fun Panel(dj: SpottyFlyDj, state: DjState, shown: PlayerUiState) {
    val shape = RoundedCornerShape(24.dp)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp).clip(shape).background(Color(0x1AFFFFFF))
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (!state.on || shown.currentQueueEntry == null) {
            Words(
                stringResource(
                    when {
                        state.tooFew -> Res.string.spottyfly_dj_too_few
                        state.stuck -> Res.string.spottyfly_dj_stuck
                        else -> Res.string.spottyfly_dj_starting
                    }
                ),
                14, Modifier.padding(vertical = 10.dp), color = SOFT, lines = 4,
            )
            if (state.tooFew || state.stuck) {
                Chip(stringResource(Res.string.spottyfly_dj_surprise), true, MillenniumTheme.colors.accent) { dj.start() }
            }
            return@Column
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Words(shown.title, 19, weight = FontWeight.ExtraBold)
                Words(shown.artists, 13, color = SOFT)
            }
            PlayerHeartButton()
        }
        Seek(shown)
        Row(
            Modifier.fillMaxWidth(), Arrangement.spacedBy(28.dp, Alignment.CenterHorizontally),
            Alignment.CenterVertically,
        ) {
            RoundButton(
                SpottyFlyIcons.Previous, stringResource(Res.string.spottyfly_dj_previous),
                size = 56.dp, iconSize = 30.dp,
            ) { dj.previous() }
            val pause = shown.isPlaying || shown.isBuffering
            RoundButton(
                if (pause) SpottyFlyIcons.Pause else SpottyFlyIcons.Play, stringResource(Res.string.spottyfly_dj_playpause),
                size = 64.dp, iconSize = 30.dp, background = MillenniumTheme.colors.accent, tint = Color.Black,
            ) { dj.playPause() }
            RoundButton(
                SpottyFlyIcons.Next, stringResource(Res.string.spottyfly_dj_next), size = 56.dp, iconSize = 30.dp,
            ) { dj.skip() }
        }
    }
}

@Composable
private fun Seek(shown: PlayerUiState) {
    val player: AudioPlayerInterface = koinInject()
    val remote = rememberSpottyFlyRemote()
    val scope = rememberCoroutineScope()
    var dragged by remember { mutableFloatStateOf(-1f) }
    SpottyFlySeekBar(
        value = if (dragged >= 0f) dragged else shown.progress,
        bufferedProgress = shown.bufferedProgress,
        isBuffering = shown.isBuffering,
        onValueChange = { dragged = it },
        onValueChangeFinished = {
            val length = shown.seekDuration.inWholeMilliseconds
            val to = (length * dragged.coerceIn(0f, 1f)).toLong()
            dragged = -1f
            if (length > 0L) {
                if (remote != null) remote.seek(to) else scope.launch { player.seekTo(to.milliseconds) }
            }
        },
        enabled = shown.seekDuration.inWholeMilliseconds > 0L,
        label = stringResource(Res.string.player_seek_label),
        modifier = Modifier.fillMaxWidth(),
    )
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        Words(formatPlayerTime(shown.position), 11, color = SOFT)
        Words(formatPlayerTime(shown.displayDuration), 11, color = SOFT)
    }
}

/** Lyrics, queue and speakers, as on the other player. */
@Composable
private fun Tools(showing: Showing, choose: (Showing) -> Unit) {
    val accent = MillenniumTheme.colors.accent
    val plain = MillenniumTheme.colors.text
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
        RoundButton(
            SpottyFlyIcons.Lyrics, stringResource(Res.string.player_lyrics),
            tint = if (showing == Showing.Lyrics) accent else plain,
        ) { choose(Showing.Lyrics) }
        RoundButton(
            SpottyFlyIcons.Queue, stringResource(Res.string.queue_title),
            tint = if (showing == Showing.Queue) accent else plain,
        ) { choose(Showing.Queue) }
        SpottyFlyDevicesButton()
    }
}

/** What a tap on the DJ brings up: ask for something, steer the set, have another DJ or stop. */
@Composable
private fun DjSheet(dj: SpottyFlyDj, state: DjState, accent: Color, close: () -> Unit) {
    var changing by remember { mutableStateOf(false) }
    val voices = getKoin().getOrNull<SpottyFlyVoicePacks>()
    SpottyFlySheet(stringResource(state.character.label), close) {
        if (changing) {
            DjCharacter.entries.forEach { character ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SpottyFlyDjFace(
                        character,
                        Modifier.size(52.dp).clip(CircleShape).clickable {
                            dj.choose(character)
                            if (keepsOpen(character, voices)) changing = false else close()
                        },
                    )
                    DeviceRow(
                        stringResource(character.label), stringResource(character.about),
                        Modifier.weight(1f).padding(start = 14.dp),
                        selected = character == state.character,
                    ) {
                        dj.choose(character)
                        if (keepsOpen(character, voices)) changing = false else close()
                    }
                }
            }
            return@SpottyFlySheet
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            SpottyFlyDjFace(state.character, Modifier.size(52.dp))
            Words(stringResource(Res.string.spottyfly_dj_help), 13, Modifier.padding(start = 14.dp), color = SOFT)
        }
        if (voices != null && state.character.own != null) {
            val pack by voices.state.collectAsState()
            val name = stringResource(state.character.label)
            val fraction = pack.fraction
            SpottyFlyAction(
                when {
                    pack.ready -> stringResource(Res.string.spottyfly_dj_voice_hear, name)
                    fraction != null -> stringResource(Res.string.spottyfly_dj_own_voice_getting, (fraction * 100).toInt())
                    pack.failed -> stringResource(Res.string.spottyfly_dj_voice_again)
                    else -> stringResource(Res.string.spottyfly_dj_voice_get, name, voices.megabytes)
                },
                if (pack.ready) SpottyFlyIcons.Play else SpottyFlyIcons.Download,
                Modifier.padding(top = 10.dp),
            ) { if (pack.ready) dj.choose(state.character) else voices.download() }
        }
        AskBox(accent, state.asking) {
            dj.request(it)
            close()
        }
        if (state.on) {
            Words(stringResource(Res.string.spottyfly_dj_steer), 12, Modifier.padding(top = 10.dp, bottom = 8.dp), color = SOFT)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DjMood.entries.forEach { mood ->
                    Chip(stringResource(mood.ask), state.mood == mood, accent) {
                        dj.ask(mood)
                        close()
                    }
                }
            }
        }
        SpottyFlyActions(Modifier.padding(top = 14.dp)) {
            if (state.on) {
                SpottyFlyAction(stringResource(Res.string.spottyfly_dj_not_this), SpottyFlyIcons.Next) {
                    dj.notThisOne()
                    close()
                }
                SpottyFlyAction(stringResource(Res.string.spottyfly_dj_surprise), SpottyFlyIcons.Shuffle) {
                    dj.somethingElse()
                    close()
                }
            }
            SpottyFlyAction(stringResource(Res.string.spottyfly_dj_change), SpottyFlyIcons.Swap) { changing = true }
            if (state.on) SpottyFlyAction(stringResource(Res.string.spottyfly_dj_stop), SpottyFlyIcons.Stop) {
                close()
                dj.stop()
            }
        }
    }
}

/** A DJ with a voice still to fetch keeps the sheet up, so that it is offered there and then. */
private fun keepsOpen(character: DjCharacter, voices: SpottyFlyVoicePacks?) =
    character.own != null && voices?.state?.value?.ready == false

@Composable
internal fun ownVoiceDetail(pack: PackState, megabytes: Int): String {
    val fraction = pack.fraction
    return when {
        pack.ready -> stringResource(Res.string.spottyfly_dj_own_voice_ready)
        fraction != null -> stringResource(Res.string.spottyfly_dj_own_voice_getting, (fraction * 100).toInt())
        pack.failed -> stringResource(Res.string.spottyfly_dj_own_voice_failed)
        else -> stringResource(Res.string.spottyfly_dj_own_voice_get, megabytes)
    }
}

/** Where the listener says what they fancy, once an AI service is set up to make sense of it. */
@Composable
private fun AskBox(accent: Color, asking: Boolean, ai: SpottyFlyAi = koinInject(), send: (String) -> Unit) {
    val account by ai.account.collectAsState()
    if (!account.ready) {
        Words(
            stringResource(Res.string.spottyfly_ai_not_set_up), 12,
            Modifier.padding(vertical = 8.dp), color = SOFT, lines = 3,
        )
        return
    }
    val words = rememberTextFieldState()
    val keyboard = LocalSoftwareKeyboardController.current
    fun go() {
        val asked = words.text.toString().trim()
        if (asked.isEmpty() || asking) return
        keyboard?.hide()
        words.clearText()
        send(asked)
    }
    val hint = stringResource(Res.string.spottyfly_ai_ask)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        BasicTextField(
            words,
            Modifier.weight(1f).clip(RoundedCornerShape(22.dp)).background(CHIP).padding(horizontal = 16.dp, vertical = 12.dp),
            textStyle = TextStyle(color = Color.White, fontSize = 15.sp),
            cursorBrush = SolidColor(accent),
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            onKeyboardAction = { go() },
            decorator = { field ->
                Box {
                    if (words.text.isEmpty()) Words(hint, 15, color = SOFT)
                    field()
                }
            },
        )
        Chip(stringResource(Res.string.spottyfly_ai_send), true, accent) { go() }
    }
}

@Composable
private fun Chip(label: String, chosen: Boolean, accent: Color, onClick: () -> Unit) {
    Words(
        label, 14,
        Modifier.clip(CircleShape).background(if (chosen) accent else CHIP).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 15.dp, vertical = 10.dp),
        if (chosen) FontWeight.Bold else FontWeight.Normal, if (chosen) Color.Black else Color.White,
    )
}
