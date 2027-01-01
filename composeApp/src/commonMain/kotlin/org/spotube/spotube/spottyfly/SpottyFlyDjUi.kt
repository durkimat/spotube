/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.ChevronDown
import compose.icons.feathericons.SkipForward
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.spotube.core.audioplayer.AudioPlayerInterface
import org.spotube.spotube.core.audioplayer.AudioPlayerQueue
import org.spotube.spotube.core.audioplayer.PlayerState
import org.spotube.spotube.core.audioplayer.QueueEntry
import org.spotube.spotube.core.ui.theming.AppIcon
import spotube.composeapp.generated.resources.*

internal val DjCharacter.label: StringResource
    get() = when (this) {
        DjCharacter.Deadpan -> Res.string.spottyfly_dj_deadpan
        DjCharacter.Intern -> Res.string.spottyfly_dj_intern
        DjCharacter.Fly -> Res.string.spottyfly_dj_fly
        DjCharacter.Host -> Res.string.spottyfly_dj_host
    }

internal val DjCharacter.about: StringResource
    get() = when (this) {
        DjCharacter.Deadpan -> Res.string.spottyfly_dj_deadpan_about
        DjCharacter.Intern -> Res.string.spottyfly_dj_intern_about
        DjCharacter.Fly -> Res.string.spottyfly_dj_fly_about
        DjCharacter.Host -> Res.string.spottyfly_dj_host_about
    }

private val DjMood.ask: StringResource
    get() = theme.label

private val SOFT = Color(0xFF9C9CA6)
private val CHIP = Color(0xFF24242C)
private val BODY = Color(0xFF05050A)

/**
 * The DJ's studio, over the whole app while open. It is dark whatever the app's theme is: it is a room at night, and
 * only the accent follows.
 */
@Composable
internal fun SpottyFlyDjStudio(dj: SpottyFlyDj = koinInject()) {
    val state by dj.state.collectAsState()
    if (!state.open) return
    val queue: AudioPlayerQueue = koinInject()
    val player: AudioPlayerInterface = koinInject()
    val entry by queue.currentQueueEntryFlow.collectAsState()
    val playerState by player.playerStateFlow.collectAsState()
    val playing = playerState == PlayerState.PLAYING
    val accent = MillenniumTheme.colors.accent
    SpottyFlyBack(true) { dj.close() }
    Column(
        Modifier.fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF1B0F26), Color.Black)))
            // Nothing behind is to be touched through it.
            .clickable(remember { MutableInteractionSource() }, indication = null) {}
            .statusBarsPadding().navigationBarsPadding().imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
            RoundButton(FeatherIcons.ChevronDown, stringResource(Res.string.spottyfly_dj_close)) { dj.close() }
            Words(
                stringResource(Res.string.spottyfly_dj_onair), 15, Modifier.align(Alignment.Center), FontWeight.Bold,
                if (state.talking) accent else Color.White,
            )
        }
        Stage(state.character, playing, state.talking, accent, Modifier.fillMaxWidth().weight(1f))
        Words(stringResource(state.character.label), 20, weight = FontWeight.Bold, color = Color.White)
        if (state.on) {
            state.theme?.let {
                Words(stringResource(it.label), 13, Modifier.padding(top = 2.dp), FontWeight.Bold, accent)
            }
            Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(if (state.of > 6) 4.dp else 8.dp)) {
                repeat(state.of) {
                    Box(Modifier.width(if (state.of > 6) 14.dp else 28.dp).height(4.dp).clip(CircleShape).background(if (it < state.at) accent else CHIP))
                }
            }
        }
        val track = (entry as? QueueEntry.StreamingTrack)?.track
        if (state.on && track != null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Words(track.title, 16, weight = FontWeight.Bold, color = Color.White)
                    Words(track.artists.joinToString { it.name }, 13, color = SOFT)
                }
                RoundButton(
                    if (playing) SpottyFlyIcons.Pause else SpottyFlyIcons.Play, stringResource(Res.string.spottyfly_dj_playpause),
                ) { dj.playPause() }
                Spacer(Modifier.width(8.dp))
                RoundButton(FeatherIcons.SkipForward, stringResource(Res.string.spottyfly_dj_next)) { dj.skip() }
            }
        } else {
            Words(
                stringResource(
                    when {
                        state.tooFew -> Res.string.spottyfly_dj_too_few
                        state.stuck -> Res.string.spottyfly_dj_stuck
                        else -> Res.string.spottyfly_dj_starting
                    }
                ),
                14, Modifier.padding(20.dp), color = SOFT, lines = 4,
            )
        }
        AskBox(state, accent) { dj.request(it) }
        if (state.on) {
            if (state.silent) {
                Words(stringResource(Res.string.spottyfly_dj_silent), 12, Modifier.padding(horizontal = 20.dp), color = SOFT, lines = 3)
            }
            Words(
                stringResource(if (state.busy) Res.string.spottyfly_dj_starting else Res.string.spottyfly_dj_shout),
                12, Modifier.padding(bottom = 6.dp), color = SOFT,
            )
            FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DjMood.entries.forEach { mood ->
                    Chip(stringResource(mood.ask), state.mood == mood, accent) { dj.ask(mood) }
                }
                Chip(stringResource(Res.string.spottyfly_dj_not_this), false, accent) { dj.notThisOne() }
                Chip(stringResource(Res.string.spottyfly_dj_surprise), false, accent) { dj.somethingElse() }
            }
            Words(
                stringResource(Res.string.spottyfly_dj_stop), 13,
                Modifier.padding(top = 10.dp).clip(CircleShape).clickable(role = Role.Button) { dj.stop() }
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                color = SOFT,
            )
        } else if (state.tooFew || state.stuck) {
            Chip(stringResource(Res.string.spottyfly_dj_surprise), false, accent) { dj.start() }
            Spacer(Modifier.height(20.dp))
        }
    }
}

/** Where the listener says what they fancy, once an AI service is set up to make sense of it. */
@Composable
private fun AskBox(state: DjState, accent: Color, ai: SpottyFlyAi = koinInject(), send: (String) -> Unit) {
    val account by ai.account.collectAsState()
    if (!account.ready) {
        Words(
            stringResource(Res.string.spottyfly_ai_not_set_up), 12,
            Modifier.padding(horizontal = 20.dp, vertical = 6.dp), color = SOFT, lines = 3,
        )
        return
    }
    val words = rememberTextFieldState()
    val keyboard = LocalSoftwareKeyboardController.current
    fun go() {
        val asked = words.text.toString().trim()
        if (asked.isEmpty() || state.asking) return
        keyboard?.hide()
        words.clearText()
        send(asked)
    }
    val hint = stringResource(Res.string.spottyfly_ai_ask)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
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
    val note = when {
        state.asking -> Res.string.spottyfly_ai_thinking
        state.askEmpty -> Res.string.spottyfly_ai_none_found
        state.askProblem != null -> state.askProblem.words
        state.on && state.theme == DjTheme.Asked -> Res.string.spottyfly_ai_picks
        else -> null
    }
    if (note != null) Words(stringResource(note), 12, Modifier.padding(horizontal = 20.dp), color = SOFT, lines = 3)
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

@Composable
private fun RoundButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(44.dp).clip(CircleShape).background(CHIP).clickable(role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        AppIcon(icon, label, Modifier.size(20.dp), tint = Color.White)
    }
}

/** Whoever is on, at the decks. The records turn and the lights move with the music; wings or hands with the talk. */
@Composable
private fun Stage(character: DjCharacter, playing: Boolean, talking: Boolean, accent: Color, modifier: Modifier) {
    val moving = rememberInfiniteTransition()
    val beat: State<Float> = moving.animateFloat(0f, 1f, infiniteRepeatable(tween(2_000, easing = LinearEasing), RepeatMode.Restart))
    val flap: State<Float> = moving.animateFloat(0f, 1f, infiniteRepeatable(tween(140, easing = LinearEasing), RepeatMode.Reverse))
    Canvas(modifier) {
        // Drawn on a sheet 360 by 300, fitted to the room there is.
        val fit = min(size.width / 360f, size.height / 300f)
        translate((size.width - 360f * fit) / 2, size.height - 300f * fit) {
            scale(fit, Offset.Zero) {
                val t = if (playing) beat.value else 0f
                lights(t, talking, accent)
                // A nod on every other quarter: four to the two seconds.
                val nod = if (playing) abs(sin(t * 4 * PI)).toFloat() * 5f else 0f
                translate(0f, nod) {
                    if (character == DjCharacter.Fly) fly(if (talking) flap.value else 0f, accent) else guest(accent)
                }
                decks(t, accent)
            }
        }
    }
}

private fun DrawScope.lights(t: Float, talking: Boolean, accent: Color) {
    drawCircle(accent.copy(alpha = if (talking) 0.20f else 0.10f), 130f, Offset(180f, 150f))
    drawCircle(accent.copy(alpha = if (talking) 0.22f else 0.12f), 96f, Offset(180f, 150f))
    for (i in 0 until 23) {
        val height = 14f + 70f * abs(sin((t * 4 * PI + i * 1.7).toFloat())) * (0.35f + 0.65f * abs(cos(i * 2.3f)))
        drawRoundRect(accent.copy(alpha = 0.4f), Offset(13f + i * 15f, 240f - height), Size(9f, height), CornerRadius(4f))
    }
}

private fun DrawScope.shape(path: Path, accent: Color) {
    drawPath(path, BODY)
    drawPath(path, accent, style = Stroke(2.5f, join = StrokeJoin.Round))
}

private fun DrawScope.blob(left: Float, top: Float, width: Float, height: Float, accent: Color) {
    drawOval(BODY, Offset(left, top), Size(width, height))
    drawOval(accent, Offset(left, top), Size(width, height), style = Stroke(2.5f))
}

private fun DrawScope.headphones(colour: Color) {
    drawArc(colour, 180f, 180f, false, Offset(146f, 92f), Size(68f, 72f), style = Stroke(7f, cap = StrokeCap.Round))
    drawRoundRect(colour, Offset(138f, 122f), Size(13f, 28f), CornerRadius(6f))
    drawRoundRect(colour, Offset(209f, 122f), Size(13f, 28f), CornerRadius(6f))
}

private fun DrawScope.fly(flap: Float, accent: Color) {
    for (side in listOf(-1f, 1f)) {
        val centre = Offset(180f + side * 64f, 160f)
        rotate(-side * (28f - flap * 22f), centre) {
            drawOval(accent.copy(alpha = 0.22f), centre - Offset(62f, 27f), Size(124f, 54f))
            drawOval(accent, centre - Offset(62f, 27f), Size(124f, 54f), style = Stroke(2f))
        }
    }
    blob(138f, 160f, 84f, 116f, accent)
    blob(146f, 108f, 68f, 68f, accent)
    drawOval(accent, Offset(149f, 121f), Size(28f, 34f))
    drawOval(accent, Offset(183f, 121f), Size(28f, 34f))
    drawCircle(Color.White, 3.5f, Offset(158f, 129f))
    drawCircle(Color.White, 3.5f, Offset(192f, 129f))
    headphones(Color(0xFFDDDDDD))
    val legs = Path().apply {
        moveTo(148f, 200f); lineTo(104f, 224f); lineTo(88f, 262f)
        moveTo(212f, 200f); lineTo(256f, 224f); lineTo(272f, 262f)
        moveTo(146f, 224f); lineTo(124f, 244f); lineTo(134f, 268f)
        moveTo(214f, 224f); lineTo(236f, 244f); lineTo(226f, 268f)
    }
    drawPath(legs, accent, style = Stroke(5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** A guest DJ: a figure in the dark. */
private fun DrawScope.guest(accent: Color) {
    shape(Path().apply {
        moveTo(108f, 272f); quadraticTo(112f, 188f, 150f, 178f); lineTo(210f, 178f); quadraticTo(248f, 188f, 252f, 272f); close()
    }, accent)
    blob(144f, 100f, 72f, 72f, accent)
    headphones(accent)
    val arms = Path().apply {
        moveTo(130f, 204f); quadraticTo(96f, 226f, 90f, 268f)
        moveTo(230f, 204f); quadraticTo(264f, 226f, 270f, 268f)
    }
    drawPath(arms, accent, style = Stroke(6f, cap = StrokeCap.Round))
}

private fun DrawScope.decks(t: Float, accent: Color) {
    drawPath(Path().apply { moveTo(14f, 246f); lineTo(346f, 246f); lineTo(360f, 292f); lineTo(0f, 292f); close() }, Color(0xFF17171F))
    drawRect(Color(0xFF101016), Offset(0f, 292f), Size(360f, 8f))
    drawRect(accent, Offset(0f, 292f), Size(360f, 2f))
    for (x in listOf(82f, 278f)) {
        drawOval(Color(0xFF0B0B10), Offset(x - 58f, 251f), Size(116f, 34f))
        drawOval(accent, Offset(x - 58f, 251f), Size(116f, 34f), style = Stroke(2f))
        drawOval(accent, Offset(x - 12f, 264f), Size(24f, 8f))
        // The mark that shows the record turning.
        val angle = t * 2 * PI
        drawCircle(Color.White, 2.5f, Offset(x + 38f * cos(angle).toFloat(), 268f + 11f * sin(angle).toFloat()))
        drawLine(Color(0xFFAAAAAA), Offset(x + 44f, 252f), Offset(x + 14f, 265f), 3f, StrokeCap.Round)
    }
    for (i in 0 until 4) {
        drawRoundRect(Color(0xFF333333), Offset(150f + i * 16f, 254f), Size(5f, 28f), CornerRadius(2f))
        drawRoundRect(Color(0xFFDDDDDD), Offset(146f + i * 16f, 260f + (i * 7) % 15), Size(13f, 6f), CornerRadius(2f))
    }
}
