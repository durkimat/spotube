/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.runtime.MutableLongState
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.draw.drawWithContent
import org.koin.compose.getKoin
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.spotube.core.audioplayer.QueueEntry
import org.spotube.spotube.modules.shell.PlayerUiState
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
private val NIGHT = Color(0xFF0B090D)

/**
 * The DJ outside the player. While it is on and the full player is shut, The Fly may drop in on what is behind.
 */
@Composable
internal fun SpottyFlyDjAround(dj: SpottyFlyDj = koinInject()) {
    val state by dj.state.collectAsState()
    val ui = LocalSpottyFly.current ?: return
    // Shutting the player lets go of a DJ that never got going.
    var wasOpen by remember { mutableStateOf(false) }
    LaunchedEffect(ui.playerOpen) {
        if (wasOpen && !ui.playerOpen) dj.close()
        wasOpen = ui.playerOpen
    }
    if (state.on && state.visits && !ui.playerOpen) SpottyFlyDjVisits(state.character)
}

/** The DJ as the player shows it; null when it has no part in what is playing. */
internal class DjInPlayer(val dj: SpottyFlyDj, val state: DjState)

@Composable
internal fun djInPlayer(): DjInPlayer? {
    val dj = getKoin().getOrNull<SpottyFlyDj>() ?: return null
    val state by dj.state.collectAsState()
    return if (state.on || state.open) DjInPlayer(dj, state) else null
}

/** What the player's heading says while the DJ is on. */
@Composable
internal fun SpottyFlyDjHeading(here: DjInPlayer, modifier: Modifier = Modifier) {
    val state = here.state
    val colors = MillenniumTheme.colors
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Words(
            stringResource(Res.string.spottyfly_dj_title, stringResource(state.character.label)), 13,
            weight = FontWeight.Bold,
        )
        // "On air" only once there is a set: while it warms up, or can't start, the note below says so.
        if (!state.on) return@Column
        Words(stringResource(state.theme?.label ?: Res.string.spottyfly_dj_onair), 11, color = colors.accent)
        Row(
            Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(if (state.of > 6) 3.dp else 6.dp),
        ) {
            repeat(state.of) {
                Box(
                    Modifier.width(if (state.of > 6) 8.dp else 14.dp).height(3.dp).clip(CircleShape)
                        .background(if (it < state.at) colors.accent else colors.raised)
                )
            }
        }
    }
}

/**
 * The studio, where the cover would be: the cover itself, the analyser, and the DJ at the decks. It is a room at night
 * whatever the theme is. A tap on it is a tap on the DJ.
 */
@Composable
internal fun SpottyFlyDjBooth(here: DjInPlayer, shown: PlayerUiState, modifier: Modifier = Modifier) {
    val state = here.state
    val accent = MillenniumTheme.colors.accent
    var tapped by remember { mutableStateOf(false) }
    // Shared with the cover, which is softened just where the bars stand.
    val motion = remember { Motion() }
    val frame = remember { mutableLongStateOf(0L) }
    Box(modifier.clip(RoundedCornerShape(8.dp)).background(NIGHT)) {
        val art: Any? = shown.coverModel
        if (art != null && art != "") {
            Cover(art, Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to NIGHT)))
            Box(
                Modifier.fillMaxSize().drawWithContent {
                    frame.longValue // Redraw each frame.
                    clipPath(barsPath(size, motion)) { this@drawWithContent.drawContent() }
                }
            ) { Cover(art, Modifier.fillMaxSize().blur(14.dp), small = true) }
        }
        Booth(state, shown, accent, motion, frame) { tapped = true }
        Words(
            stringResource(Res.string.spottyfly_dj_tap), 12,
            Modifier.align(Alignment.TopCenter).padding(top = 8.dp).clip(CircleShape)
                .background(NIGHT.copy(alpha = 0.6f)).padding(horizontal = 12.dp, vertical = 5.dp),
            color = SOFT,
        )
    }
    if (tapped) DjSheet(here.dj, state, accent) { tapped = false }
}

/** Under the studio, only when there is something to say: what the DJ is doing, or why it can't. */
@Composable
internal fun SpottyFlyDjNote(here: DjInPlayer) {
    if (here.state.greeting && !here.state.on) DjChoices(here)
    val state = here.state
    val colors = MillenniumTheme.colors
    val note = when {
        state.asking -> Res.string.spottyfly_ai_thinking
        state.askEmpty -> Res.string.spottyfly_ai_none_found
        state.askProblem != null -> state.askProblem.words
        state.busy -> Res.string.spottyfly_dj_starting
        state.tooFew -> Res.string.spottyfly_dj_too_few
        state.stuck -> Res.string.spottyfly_dj_stuck
        state.on && state.silent -> Res.string.spottyfly_dj_silent
        else -> return
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Words(stringResource(note), 13, color = if (state.asking) colors.accent else colors.muted, lines = 4)
        if (state.tooFew || state.stuck) SpottyFlyAction(
            stringResource(Res.string.spottyfly_dj_surprise), SpottyFlyIcons.Shuffle, Modifier.padding(top = 8.dp),
        ) { here.dj.start() }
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
    val onScreen = LocalSpottyFly.current?.playerOpen == true
    LaunchedEffect(onScreen) {
        if (!onScreen) return@LaunchedEffect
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

/** All the bars as one shape. */
private fun barsPath(room: Size, motion: Motion) = Path().apply {
    for (i in motion.level.indices) {
        val bar = barRect(room, motion, i)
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

/** Under the studio while the DJ waits to hear what is wanted: say it, or tap one. */
@Composable
private fun DjChoices(here: DjInPlayer, ai: SpottyFlyAi = koinInject()) {
    val accent = MillenniumTheme.colors.accent
    val account by ai.account.collectAsState()
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Words(stringResource(Res.string.spottyfly_dj_mood), 15, weight = FontWeight.Bold)
        AskBox(accent, here.state.asking) { here.dj.request(it) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // With the AI set up a choice is asked of it; without, it comes from the songs' measured tempos.
            @Composable
            fun choice(label: StringResource, words: StringResource, mood: DjMood) {
                val asked = stringResource(words)
                Chip(stringResource(label), false, accent) {
                    if (account.ready) here.dj.request(asked) else here.dj.start(mood)
                }
            }
            choice(Res.string.spottyfly_dj_chilled, Res.string.spottyfly_dj_ask_chilled, DjMood.Chilled)
            choice(Res.string.spottyfly_dj_lively, Res.string.spottyfly_dj_ask_lively, DjMood.Livelier)
            // Only the AI can tell what suits bedtime.
            if (account.ready) {
                val asked = stringResource(Res.string.spottyfly_dj_ask_bedtime)
                Chip(stringResource(Res.string.spottyfly_dj_bedtime), false, accent) { here.dj.request(asked) }
            }
            Chip(stringResource(Res.string.spottyfly_dj_surprise), false, accent) { here.dj.start() }
        }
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
            Words(stringResource(Res.string.spottyfly_dj_help), 13, Modifier.padding(start = 14.dp), color = MillenniumTheme.colors.muted)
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
            Words(stringResource(Res.string.spottyfly_dj_steer), 12, Modifier.padding(top = 10.dp, bottom = 8.dp), color = MillenniumTheme.colors.muted)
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
            Modifier.padding(vertical = 8.dp), color = MillenniumTheme.colors.muted, lines = 3,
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
            Modifier.weight(1f).clip(RoundedCornerShape(22.dp)).background(MillenniumTheme.colors.raised).padding(horizontal = 16.dp, vertical = 12.dp),
            textStyle = TextStyle(color = MillenniumTheme.colors.text, fontSize = 15.sp),
            cursorBrush = SolidColor(accent),
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            onKeyboardAction = { go() },
            decorator = { field ->
                Box {
                    if (words.text.isEmpty()) Words(hint, 15, color = MillenniumTheme.colors.muted)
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
        Modifier.clip(CircleShape).background(if (chosen) accent else MillenniumTheme.colors.raised).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 15.dp, vertical = 10.dp),
        if (chosen) FontWeight.Bold else FontWeight.Normal, if (chosen) Color.Black else MillenniumTheme.colors.text,
    )
}
