/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 *
 * The DJ family: original drawings of ten insects, each with its own shape and wardrobe. Everything is
 * measured from (0, 0), which is about where a head is; shapes are written as SVG paths.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import org.spotube.millennium.theme.MillenniumTheme

private val EDGE = Color(0x88000000)
private val WHITE = Color.White
private val PHONES = Color(0xFFE8E8EE)

private fun c(hex: Long) = Color(0xFF000000 or hex)

/** Paths are read once; drawing is all on one thread. */
private val paths = HashMap<String, Path>()
private fun path(d: String) = paths.getOrPut(d) { PathParser().parsePathString(d).toPath() }

private fun DrawScope.el(x: Float, y: Float, rx: Float, ry: Float, fill: Color, edge: Color? = EDGE, thick: Float = 2f) {
    val at = Offset(x - rx, y - ry)
    val size = Size(rx * 2, ry * 2)
    drawOval(fill, at, size)
    if (edge != null) drawOval(edge, at, size, style = Stroke(thick))
}

private fun DrawScope.ci(x: Float, y: Float, r: Float, fill: Color, edge: Color? = null, thick: Float = 2f) =
    el(x, y, r, r, fill, edge, thick)

private fun DrawScope.pa(d: String, fill: Color, edge: Color? = null, thick: Float = 2f) {
    drawPath(path(d), fill)
    if (edge != null) drawPath(path(d), edge, style = Stroke(thick, join = StrokeJoin.Round))
}

private fun DrawScope.ln(d: String, colour: Color, thick: Float) =
    drawPath(path(d), colour, style = Stroke(thick, cap = StrokeCap.Round, join = StrokeJoin.Round))

private fun DrawScope.eye(
    x: Float, y: Float, rx: Float, ry: Float, iris: Color, dx: Float = 0f, dy: Float = 0f,
    part: Float = 0.55f, white: Color = WHITE,
) {
    el(x, y, rx, ry, white)
    ci(x + dx, y + dy, rx * part, iris)
    ci(x + dx - rx * 0.2f, y + dy - rx * 0.22f, rx * 0.17f, WHITE)
}

private fun DrawScope.phones(x: Float, y: Float, w: Float, colour: Color = PHONES) {
    val band = Path().apply {
        moveTo(x - w, y)
        cubicTo(x - w - 2, y - w * 1.35f, x + w + 2, y - w * 1.35f, x + w, y)
    }
    drawPath(band, colour, style = Stroke(6f, cap = StrokeCap.Round))
    for (left in listOf(x - w - 7, x + w - 5)) {
        val corner = androidx.compose.ui.geometry.CornerRadius(6f)
        drawRoundRect(colour, Offset(left, y - 9), Size(12f, 25f), corner)
        drawRoundRect(EDGE, Offset(left, y - 9), Size(12f, 25f), corner, style = Stroke(2f))
    }
}

/** A wing on each side, which beat together: [flap] degrees about where they join. */
private inline fun DrawScope.wings(flap: Float, x: Float, y: Float, wing: DrawScope.(side: Float) -> Unit) {
    for (side in listOf(-1f, 1f)) rotate(side * flap, Offset(side * x, y)) { wing(side) }
}

private fun DrawScope.gauze(x: Float, y: Float, rx: Float, ry: Float, turn: Float, colour: Color) {
    rotate(turn, Offset(x, y)) {
        el(x, y, rx, ry, colour.copy(alpha = 0.3f), colour)
    }
}

/** An arm from the shoulder to wherever the hand is. */
private fun DrawScope.arm(shoulder: Offset, hand: Offset, colour: Color, thick: Float) {
    val bend = Path().apply {
        moveTo(shoulder.x, shoulder.y)
        quadraticTo(shoulder.x * 2f, (shoulder.y + hand.y) / 2 + 12f, hand.x, hand.y)
    }
    // A faint rim, so that a dark arm still shows in a dark room.
    drawPath(bend, WHITE.copy(alpha = 0.28f), style = Stroke(thick + 3f, cap = StrokeCap.Round))
    drawPath(bend, colour, style = Stroke(thick, cap = StrokeCap.Round))
}

/** Both arms. */
private fun DrawScope.arms(pose: DjPose, x: Float, y: Float, colour: Color, thick: Float) {
    arm(Offset(-x, y), pose.left, colour, thick)
    arm(Offset(x, y), pose.right, colour, thick)
}

/** Where a character's head is, and how its hands are when it is just standing there. */
internal val DjCharacter.head: Float
    get() = when (this) {
        DjCharacter.Fly -> 0f
        DjCharacter.Honey -> 6f
        DjCharacter.Host -> -8f
        DjCharacter.Zip -> -6f
        DjCharacter.Glo -> 4f
        DjCharacter.Dot -> 12f
        DjCharacter.Flutter -> 6f
        DjCharacter.Deadpan -> 4f
        DjCharacter.Hamish -> 28f
        DjCharacter.Intern -> -6f
    }

internal val DjCharacter.standing: DjPose
    get() {
        val (left, right) = when (this) {
            DjCharacter.Fly -> Offset(-58f, 104f) to Offset(62f, 34f)
            DjCharacter.Honey -> Offset(-43f, 101f) to Offset(43f, 101f)
            DjCharacter.Host -> Offset(-52f, 20f) to Offset(20f, 76f)
            DjCharacter.Zip -> Offset(-30f, 92f) to Offset(50f, 58f)
            DjCharacter.Glo -> Offset(-48f, 18f) to Offset(48f, 18f)
            DjCharacter.Dot -> Offset(-50f, 98f) to Offset(36f, 84f)
            DjCharacter.Flutter -> Offset(-44f, 34f) to Offset(30f, 90f)
            DjCharacter.Deadpan -> Offset(-10f, 100f) to Offset(8f, 94f)
            DjCharacter.Hamish -> Offset(-52f, 40f) to Offset(56f, 58f)
            DjCharacter.Intern -> Offset(-34f, 100f) to Offset(46f, 22f)
        }
        return DjPose(left = left, right = right)
    }

/** [who], held as [pose] says. The hands in the pose are in the same measure as everything else here. */
internal fun DrawScope.djCast(who: DjCharacter, pose: DjPose, accent: Color) {
    rotate(pose.tilt, Offset.Zero) {
        when (who) {
            DjCharacter.Fly -> fly(pose, accent)
            DjCharacter.Honey -> honey(pose)
            DjCharacter.Host -> ronnie(pose)
            DjCharacter.Zip -> zip(pose)
            DjCharacter.Glo -> glo(pose)
            DjCharacter.Dot -> dot(pose)
            DjCharacter.Flutter -> flutter(pose)
            DjCharacter.Deadpan -> mothilda(pose)
            DjCharacter.Hamish -> hamish(pose)
            DjCharacter.Intern -> pip(pose)
        }
    }
}

/** Head and shoulders, filling the room given. */
@Composable
internal fun SpottyFlyDjFace(who: DjCharacter, modifier: Modifier) {
    val accent = MillenniumTheme.colors.accent
    Canvas(modifier) {
        val fit = min(size.width, size.height) / 132f
        clipPath(Path().apply { addOval(Rect(Offset.Zero, size)) }) {
            drawRect(Color(0xFF2E1E22))
            translate(size.width / 2, size.height / 2) {
                scale(fit, Offset.Zero) {
                    translate(0f, 12f - who.head) { djCast(who, who.standing, accent) }
                }
            }
        }
    }
}

/** The resident wears the theme's accent; the others have colours of their own. */
private fun DrawScope.fly(pose: DjPose, orange: Color) {
    val pale = lerp(orange, WHITE, 0.35f)
    val body = c(0x111018)
    wings(pose.wing, 20f, 46f) { s -> gauze(s * 54, 46f, 50f, 20f, -s * 24, pale) }
    ln("M-14 108l-14 34h-14M14 108l14 34h14", orange, 6f)
    el(0f, 72f, 34f, 44f, body)
    arms(pose, 24f, 60f, orange, 7f)
    pa("M-14 34l14 8 14-8v18l-14-8-14 8z", orange)
    ci(0f, 0f, 34f, body, pale)
    eye(-14f, -5f, 13f, 17f, orange)
    eye(14f, -5f, 13f, 17f, orange)
    // The eyes of a fly are all one colour.
    for (x in listOf(-14f, 14f)) {
        el(x, -5f, 13f, 17f, orange)
        ci(x, -5f, 7.2f, c(0x1A1420))
        ci(x - 2.6f, -7.9f, 2.4f, WHITE)
    }
    ln("M-12 19q13 11 25-2", WHITE, 3f)
    phones(0f, 0f, 36f)
}

private fun DrawScope.honey(pose: DjPose) {
    val brown = c(0x3A2A05)
    val coat = c(0x7FB7A4)
    wings(pose.wing, 30f, 40f) { s -> gauze(s * 66, 40f, 30f, 17f, -s * 20, c(0xEAF6FF)) }
    ln("M-20 128v16h-12M20 128v16h12", brown, 9f)
    clipPath(path("M-62 84a62 54 0 1 0 124 0a62 54 0 1 0 -124 0z")) {
        el(0f, 84f, 62f, 54f, c(0xFFCB3D), null)
        pa("M-70 74h140v17h-140zM-70 108h140v18h-140z", brown)
    }
    drawOval(EDGE, Offset(-62f, 30f), Size(124f, 108f), style = Stroke(2f))
    pa("M-54 58Q-30 44 -18 52L-8 136Q-42 132 -58 104zM54 58Q30 44 18 52L8 136Q42 132 58 104z", coat, EDGE)
    ci(-14f, 88f, 4f, WHITE)
    ci(-11f, 108f, 4f, WHITE)
    arms(pose, 46f, 64f, coat, 13f)
    ci(pose.left.x, pose.left.y, 8f, brown)
    ci(pose.right.x, pose.right.y, 8f, brown)
    el(0f, 6f, 44f, 38f, c(0xFFD766))
    eye(-17f, 3f, 11f, 13f, c(0x4A2C0A), part = 0.7f)
    eye(17f, 3f, 11f, 13f, c(0x4A2C0A), part = 0.7f)
    ln("M-29 -6l-8-5M-26 -10l-5-8M29 -6l8-5M26 -10l5-8", brown, 2.5f)
    el(-31f, 19f, 9f, 6f, c(0xFF8F8F).copy(alpha = 0.7f), null)
    el(31f, 19f, 9f, 6f, c(0xFF8F8F).copy(alpha = 0.7f), null)
    ln("M-9 22q9 9 18 0", brown, 3f)
    phones(0f, 6f, 46f)
    // The bobble hat.
    pa("M-36 -22C-34 -60 34 -60 36 -22Q0 -36 -36 -22z", c(0xD9534F), EDGE)
    ln("M-37 -22Q0 -38 37 -22", c(0xF7B2A8), 9f)
    ci(0f, -56f, 13f, WHITE, EDGE)
}

private fun DrawScope.ronnie(pose: DjPose) {
    val black = c(0x1A1405)
    val jacket = c(0x6D28D9)
    wings(pose.wing, 18f, 30f) { s -> gauze(s * 52, 26f, 48f, 11f, -s * 38, c(0xDBEAFE)) }
    ln("M-8 118l-10 40h-14M8 118l10 40h14", black, 5f)
    el(0f, 52f, 21f, 28f, jacket)
    pa("M-14 30L0 62 14 30z", WHITE)
    ln("M-16 30L-2 66M16 30L2 66", c(0xC4A1FF), 5f)
    pa("M-11 34l11 6 11-6v13l-11-6-11 6z", c(0xE0263C))
    for ((x, y) in listOf(9f to 64f, -12f to 70f, 13f to 48f)) ci(x, y, 2.3f, c(0xFFE27A))
    rotate(-14f, Offset(6f, 112f)) {
        clipPath(Path().apply { addOval(Rect(-12f, 76f, 24f, 148f)) }) {
            rotate(14f, Offset(6f, 112f)) {
                el(6f, 112f, 28f, 44f, c(0xFFCF1A), null)
                pa("M-30 98l70-8v10l-70 8zM-30 120l70-8v10l-70 8z", black)
            }
        }
        drawOval(EDGE, Offset(-12f, 76f), Size(36f, 72f), style = Stroke(2f))
    }
    pa("M10 145l12 20 2-24z", black)
    arms(pose, 17f, 40f, jacket, 7f)
    // The microphone.
    ci(pose.left.x, pose.left.y - 4, 7f, black)
    pa("M-32 -14C-34 -40 34 -40 32 -14Q30 20 0 36Q-30 20 -32 -14z", c(0xFFD43B), EDGE)
    pa("M-30 -8h60l-3 16q-12 8-24-6q-3-4-6 0q-12 14-24 6z", c(0x14101C))
    ln("M-22 -3l10 0M8 -3l10 0", WHITE.copy(alpha = 0.5f), 2.5f)
    pa("M-16 16Q2 32 20 12Q2 20 -16 16z", WHITE, EDGE)
    phones(0f, -8f, 34f, c(0xC9A227))
    pa("M-22 -30C-20 -64 22 -76 40 -54C22 -62 14 -52 24 -40Q2 -36 -22 -30z", black)
}

private fun DrawScope.zip(pose: DjPose) {
    val teal = c(0x137A7F)
    val white = c(0xF4F1E6)
    val wing = c(0xBDF4FF)
    wings(pose.wing, 20f, 28f) { s ->
        gauze(s * 70, 18f, 56f, 10f, -s * 8, wing)
        gauze(s * 66, 44f, 52f, 9f, s * 12, wing)
    }
    val tail = listOf(
        listOf(0f, 90f, 13f, 15f), listOf(3f, 112f, 10f, 13f), listOf(10f, 131f, 9f, 11f),
        listOf(21f, 146f, 8f, 10f), listOf(35f, 154f, 7f, 9f), listOf(48f, 153f, 8f, 7f),
    )
    tail.forEachIndexed { i, (x, y, a, b) -> el(x, y, a, b, if (i % 2 == 1) c(0x1FB5AC) else teal) }
    el(0f, 54f, 20f, 30f, teal)
    arms(pose, 14f, 50f, teal, 6f)
    // The flying scarf.
    pa("M-22 30Q0 46 22 30L16 44Q0 52 -16 44z", white, EDGE)
    pa("M10 40q22 14 50 2q-6 14 -26 16q-16 0-26-10z", white, EDGE)
    el(0f, 2f, 26f, 27f, c(0x17969A))
    eye(-30f, -6f, 23f, 25f, c(0x0B3B3D), 8f, 2f, 0.4f, c(0xAAFFE9))
    eye(30f, -6f, 23f, 25f, c(0x0B3B3D), -8f, 2f, 0.4f, c(0xAAFFE9))
    ln("M-10 20q10 9 20 0", WHITE, 3f)
    phones(0f, -6f, 55f)
    ln("M-48 -32Q0 -52 48 -32", c(0x7A4A21), 8f)
    ci(-14f, -40f, 11f, c(0x9BD7FF), c(0xC9A227), 4f)
    ci(14f, -40f, 11f, c(0x9BD7FF), c(0xC9A227), 4f)
}

private fun DrawScope.glo(pose: DjPose) {
    val dark = c(0x2A1F14)
    val blue = c(0x3FD4FF)
    val pink = c(0xFF3FA4)
    val green = c(0x39FF88)
    val light = c(0xFFE66D)
    ci(0f, 126f, 48f, light.copy(alpha = 0.18f))
    ci(0f, 124f, 32f, light.copy(alpha = 0.3f))
    wings(pose.wing, 18f, 50f) { s -> gauze(s * 42, 50f, 36f, 13f, -s * 42, c(0xFFF1B8)) }
    el(0f, 118f, 26f, 26f, c(0xFFF27A))
    el(0f, 72f, 21f, 28f, dark)
    pa("M-20 58Q0 48 20 58L18 92Q0 100 -18 92z", pink, EDGE)
    ln("M-7 66l10 10-8 2 9 12", c(0xFFF27A), 3f)
    arms(pose, 18f, 62f, dark, 6f)
    // Glow sticks.
    ln("M${pose.left.x - 4} ${pose.left.y + 18}l14-5", green, 6f)
    ln("M${pose.right.x - 10} ${pose.right.y + 13}l14 5", blue, 6f)
    ci(pose.left.x, pose.left.y, 7f, dark)
    ci(pose.right.x, pose.right.y, 7f, dark)
    ci(0f, 4f, 33f, c(0x3B2C1C), EDGE)
    eye(-15f, 2f, 15f, 16f, c(0x1A1420), part = 0.65f, white = light)
    eye(15f, 2f, 15f, 16f, c(0x1A1420), part = 0.65f, white = light)
    el(0f, 27f, 7f, 8f, c(0x120C08), WHITE)
    phones(0f, 4f, 35f, green)
    // The bucket hat.
    pa("M-30 -16L-23 -44Q0 -54 23 -44L30 -16z", blue, EDGE)
    el(0f, -16f, 45f, 8f, blue)
    ln("M-24 -32h48", pink, 6f)
}

private fun DrawScope.dot(pose: DjPose) {
    val black = c(0x1A0B0A)
    val navy = c(0x1F3A93)
    ln("M-36 128v14h-12M36 128v14h12", black, 8f)
    pa("M-68 112C-70 30 70 30 68 112Q34 138 0 134Q-34 138 -68 112z", c(0xD8322C), EDGE)
    ln("M0 52v80", black, 3f)
    val spots = listOf(
        Triple(-42f, 86f, 10f), Triple(-20f, 116f, 8f), Triple(40f, 80f, 9f), Triple(26f, 112f, 11f),
        Triple(-52f, 110f, 6f), Triple(54f, 108f, 6f),
    )
    for ((x, y, r) in spots) ci(x, y, r, black)
    pa("M-26 44Q0 66 26 44L20 60Q0 72 -20 60z", WHITE, EDGE)
    ln("M-24 50h48M-19 60h38", navy, 4f)
    arms(pose, 40f, 60f, black, 6f)
    el(0f, 12f, 34f, 31f, c(0x231311))
    eye(-14f, 8f, 11f, 13f, c(0x123A23), dy = 3f, part = 0.65f)
    eye(14f, 8f, 11f, 13f, c(0x123A23), dy = 3f, part = 0.65f)
    // Half closed lids, and glasses worn low.
    pa("M-26 5a12 13 0 0 1 24 0zM2 5a12 13 0 0 1 24 0z", c(0x231311))
    ln("M-26 5h24M2 5h24M-26 5l-8-4M26 5l8-4", c(0xFF9D94), 2f)
    pa("M-11 28q5-6 11-1q6-5 11 1q-11 14-22 0z", c(0xE8384F))
    phones(0f, 12f, 36f)
    rotate(-12f, Offset(-8f, -24f)) { el(-8f, -24f, 42f, 15f, c(0x14101C)) }
    ln("M-12 -38l-4-10", c(0x14101C), 5f)
}

private fun DrawScope.flutter(pose: DjPose) {
    val plum = c(0x3A1F4D)
    val mint = c(0x7EE0D0)
    val yellow = c(0xFFE27A)
    val rose = c(0xFF9ED2)
    wings(pose.wing, 16f, 60f) { s ->
        rotate(s * 18, Offset(s * 62, 38f)) { el(s * 62, 38f, 44f, 46f, c(0xFF6FB5), WHITE, 2.5f) }
        el(s * 48, 104f, 30f, 32f, c(0xFFB03A), WHITE, 2.5f)
        ci(s * 72, 28f, 13f, mint)
        ci(s * 58, 62f, 7f, WHITE)
        ci(s * 52, 108f, 9f, c(0x8F5BD6))
    }
    ln("M-6 112l-8 34h-10M6 112l8 34h10", plum, 5f)
    el(0f, 80f, 17f, 40f, plum)
    // The fringed waistcoat and beads.
    pa("M-18 46L18 46L30 104l-8-6-4 10-8-10-8 10-6-10-8 10-2-10-8 6z", c(0xC98A3E), EDGE)
    ln("M-12 44q12 26 24 0", mint, 3f)
    ci(0f, 62f, 6f, yellow)
    arms(pose, 16f, 52f, plum, 6f)
    ln("M${pose.left.x} ${pose.left.y - 2}l-6-14M${pose.left.x} ${pose.left.y - 2}l6-14", plum, 4f)
    el(0f, 6f, 29f, 32f, c(0x5B3475))
    ln("M-10 -26q-8-34-34-38M10 -26q8-34 34-38", rose, 3f)
    ci(-44f, -64f, 5f, rose)
    ci(44f, -64f, 5f, rose)
    ln("M-20 2q7-9 14 0M6 2q7-9 14 0", WHITE, 3f)
    ci(-13f, 3f, 13f, rose.copy(alpha = 0.35f), yellow, 3f)
    ci(13f, 3f, 13f, rose.copy(alpha = 0.35f), yellow, 3f)
    ln("M-10 21q10 9 20 0", WHITE, 3f)
    phones(0f, 6f, 31f)
    // A crown of daisies.
    val flowers = listOf(Triple(-24f, -22f, WHITE), Triple(-9f, -29f, yellow), Triple(8f, -29f, mint), Triple(24f, -22f, WHITE))
    for ((x, y, colour) in flowers) {
        for (petal in 0 until 5) {
            val angle = petal * 2 * PI.toFloat() / 5
            ci(x + 7 * cos(angle), y + 7 * sin(angle), 5f, colour)
        }
        ci(x, y, 4f, c(0xFF8A3D))
    }
}

private fun DrawScope.mothilda(pose: DjPose) {
    val lace = c(0xD9D0EE)
    val wing = c(0x8A7BA8)
    val face = c(0x4A4063)
    val line = c(0x241D33)
    wings(pose.wing, 22f, 60f) { s ->
        scale(s, 1f, Offset.Zero) {
            pa("M26 44C92 30 108 96 74 132Q50 112 20 100z", wing.copy(alpha = 0.8f), c(0xC9BCE6))
        }
        ci(s * 72, 90f, 9f, c(0x2B2438))
    }
    ln("M-10 124v22h-10M10 124v22h10", line, 6f)
    pa("M-30 48Q0 36 30 48L38 128Q0 138 -38 128z", c(0x17131F), EDGE)
    arms(pose, 28f, 58f, c(0x2E2740), 11f)
    pa("M-36 40q6 20 14 6q4 22 14 8q8 22 16 0q10 16 14-6q10 12 10-10Q0 18 -32 36z", lace)
    el(0f, 4f, 33f, 34f, face)
    eye(-14f, 4f, 12f, 12f, line, dy = 4f, part = 0.5f, white = c(0xD8D0FF))
    eye(14f, 4f, 12f, 12f, line, dy = 4f, part = 0.5f, white = c(0xD8D0FF))
    // Lids that have seen it all.
    pa("M-27 3a13 13 0 0 1 26 0zM1 3a13 13 0 0 1 26 0z", face)
    ln("M-27 3h26M1 3h26", line, 3f)
    ln("M-9 24h18", c(0xD8D0FF), 3f)
    for (s in listOf(-1f, 1f)) {
        ln("M${s * 14} -28q${s * 10} -28 ${s * 38} -34", lace, 4f)
        for (i in 0 until 4) {
            val x = s * (18 + i * 9)
            val y = -40f - i * 6
            ln("M$x ${y}l${s * -2} -11M$x ${y}l${s * 10} 5", lace, 2f)
        }
    }
    phones(0f, 4f, 35f, c(0x8F82C4))
    pa("M-34 -8C-36 -48 40 -50 35 -4Q22 -30 6 -28L14 -12Q-8 -30 -34 -8z", c(0x0D0A14))
}

private fun DrawScope.hamish(pose: DjPose) {
    val slate = c(0x24404A)
    val green = c(0x1F6F4A)
    val red = c(0xC0392B)
    val ginger = c(0xE8702A)
    wings(pose.wing, 16f, 58f) { s -> gauze(s * 40, 58f, 30f, 11f, -s * 30, c(0xC7F0FF)) }
    ln("M-10 116l-6 30h-10M10 116l6 30h10", slate, 4f)
    el(0f, 82f, 23f, 22f, slate)
    // The kilt and sporran.
    clipPath(path("M-25 90h50l11 32h-72z")) {
        pa("M-40 88h80v36h-80z", green)
        ln("M-22 88v36M0 88v36M22 88v36M-40 100h80M-40 114h80", red, 3f)
        ln("M-11 88v36M11 88v36", c(0xF4D35E), 1.5f)
    }
    pa("M-6 97a6 5 0 0 1 12 0v4a6 5 0 0 1 -12 0z", c(0xE8DCC0), EDGE)
    arms(pose, 20f, 76f, slate, 5f)
    ci(0f, 28f, 36f, c(0x2F5561), EDGE)
    eye(-14f, 20f, 12f, 13f, c(0x1B6CA8), part = 0.6f)
    eye(14f, 20f, 12f, 13f, c(0x1B6CA8), part = 0.6f)
    ln("M-27 4l22 6M27 4l-22 6", ginger, 6f)
    pa("M-36 34Q-18 30 0 40Q18 30 36 34Q34 70 20 62Q16 84 0 72Q-16 84 -20 62Q-34 70 -36 34z", ginger, EDGE)
    el(0f, 51f, 11f, 9f, c(0x3A1410))
    ln("M-6 47h12", WHITE, 3f)
    phones(0f, 28f, 38f)
    // The tam.
    el(0f, -8f, 46f, 15f, green)
    ln("M-40 -8h80M-18 -20v24M18 -20v24", red, 3f)
    ci(0f, -23f, 9f, red, EDGE)
}

private fun DrawScope.pip(pose: DjPose) {
    val skin = c(0x8FD14F)
    val leg = c(0x4E9A36)
    val hoodie = c(0xFF8A3D)
    val shade = c(0xE8702A)
    ln("M-22 104L-70 62L-62 150l-16 4M22 104L70 62L62 150l16 4", leg, 9f)
    ln("M-10 128v24h-12M10 128v24h12", c(0x2F6B2A), 6f)
    pa("M-36 52Q0 34 36 52L34 132Q0 142 -34 132z", hoodie, EDGE)
    pa("M-22 100h44l8 20h-60z", shade)
    ln("M-10 50v26M10 50v26", WHITE, 3f)
    pa("M-24 46Q0 66 24 46Q0 36 -24 46z", shade)
    arms(pose, 32f, 62f, hoodie, 13f)
    ci(pose.left.x, pose.left.y, 8f, skin, EDGE)
    ci(pose.right.x, pose.right.y - 5, 9f, skin, EDGE)
    el(0f, -2f, 30f, 48f, skin)
    eye(-13f, -12f, 13f, 17f, c(0x1A1420), dx = 2f, part = 0.6f)
    eye(13f, -12f, 13f, 17f, c(0x1A1420), dx = -2f, part = 0.6f)
    pa("M-19 13Q0 48 19 13z", c(0x5A1E1E), EDGE)
    pa("M-15 15h30v6h-30z", WHITE)
    // Braces.
    ln("M-14 18h28M-8 15v6M0 15v6M8 15v6", c(0x9AA7B5), 1.5f)
    ci(-23f, 9f, 2f, leg)
    ci(-18f, 14f, 2f, leg)
    ci(23f, 9f, 2f, leg)
    ln("M-14 -46q-22-30-46-20M14 -46q22-30 46-20", c(0xB7E08A), 3f)
    phones(0f, -6f, 33f)
    // The cap, on backwards.
    pa("M-28 -32C-28 -64 28 -64 28 -32z", c(0x2563EB), EDGE)
    pa("M-28 -38Q-62 -40 -58 -28Q-44 -28 -27 -31z", c(0x1D4ED8), EDGE)
    ci(0f, -57f, 5f, WHITE)
}
