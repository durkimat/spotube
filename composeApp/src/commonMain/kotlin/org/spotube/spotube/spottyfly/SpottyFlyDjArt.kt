/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 *
 * The DJ's decks and its record-changing moves. Everything about the DJ is measured from the middle
 * of its head, in units the size of the sheet it was drawn on.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter

private val WHITE = Color(0xFFE8E8EE)

/** How the DJ is holding itself: where its hands are, how it leans and bobs, and any record in hand. */
internal data class DjPose(
    val left: Offset = Offset(-66f, 100f),
    val right: Offset = Offset(66f, 94f),
    val tilt: Float = 0f,
    val dip: Float = 0f,
    val wing: Float = 0f,
    val record: DjRecord = DjRecord(Offset(112f, 150f), 0f),
)

/** A record that isn't on a deck: [flat] is 1 held up to be seen, and less as it is laid down. */
internal data class DjRecord(val centre: Offset, val radius: Float, val flat: Float = 1f)

/** Where the right-hand deck's record lies, which is where a new one is put. */
private val ON_DECK = DjRecord(Offset(87.5f, 132f), 46f, 0.34f)

/** At the decks, then: digs one out, holds it up, gives it a wave, puts it on, has a dance, and back. */
private val MOVES = listOf(
    DjPose(),
    DjPose(right = Offset(58f, 130f), tilt = 10f, dip = 16f, record = DjRecord(Offset(112f, 104f), 30f)),
    DjPose(right = Offset(70f, -22f), tilt = -4f, record = DjRecord(Offset(82f, -40f), 38f)),
    DjPose(
        left = Offset(-80f, -16f), tilt = 9f, dip = -8f, wing = 16f,
        record = DjRecord(Offset(-94f, -34f), 38f),
    ),
    DjPose(left = Offset(-60f, 90f), right = Offset(88f, 108f), tilt = 6f, record = ON_DECK),
    DjPose(left = Offset(-76f, 8f), right = Offset(76f, 8f), tilt = -11f, dip = -12f, wing = -14f, record = ON_DECK),
    DjPose(record = ON_DECK),
)

/** How long the whole change of record takes. */
internal const val DJ_MOVE_SECONDS = 5f

/** The pose [at] seconds into a change of record; null when none is going on. */
internal fun djMove(at: Float): DjPose? {
    if (at < 0f || at >= DJ_MOVE_SECONDS) return null
    val place = at / DJ_MOVE_SECONDS * (MOVES.size - 1)
    val from = place.toInt().coerceAtMost(MOVES.size - 2)
    // Quick off the mark, then a moment to be seen.
    val t = ((place - from) * 1.5f).coerceAtMost(1f).let { it * it * (3 - 2 * it) }
    val a = MOVES[from]
    val b = MOVES[from + 1]
    fun mix(x: Float, y: Float) = x + (y - x) * t
    fun mix(x: Offset, y: Offset) = Offset(mix(x.x, y.x), mix(x.y, y.y))
    return DjPose(
        left = mix(a.left, b.left), right = mix(a.right, b.right),
        tilt = mix(a.tilt, b.tilt), dip = mix(a.dip, b.dip), wing = mix(a.wing, b.wing),
        record = DjRecord(
            mix(a.record.centre, b.record.centre), mix(a.record.radius, b.record.radius),
            mix(a.record.flat, b.record.flat),
        ),
    )
}

/**
 * A record with [art] as its label, turned [turned] degrees. [flat] squashes it to lie on a deck.
 */
internal fun DrawScope.djDisc(record: DjRecord, art: Painter?, turned: Float, accent: Color) {
    val r = record.radius
    if (r < 1f) return
    translate(record.centre.x, record.centre.y) {
        scale(1f, record.flat, Offset.Zero) {
            drawCircle(Color(0xFF0B0B0F), r, Offset.Zero)
            drawCircle(Color(0xFF55555F), r, Offset.Zero, style = Stroke(1.5f))
            for (groove in listOf(0.82f, 0.68f)) {
                drawCircle(Color(0xFF24242C), r * groove, Offset.Zero, style = Stroke(1f))
            }
            rotate(turned, Offset.Zero) {
                val label = r * 0.52f
                drawCircle(accent, label, Offset.Zero)
                if (art != null) clipPath(Path().apply { addOval(Rect(Offset.Zero, label)) }) {
                    translate(-label, -label) { with(art) { draw(Size(label * 2, label * 2)) } }
                }
                // Shows that it is turning even where there is no picture.
                drawCircle(Color.White, r * 0.05f, Offset(0f, -r * 0.75f))
            }
            drawCircle(Color.White, r * 0.05f, Offset.Zero)
        }
    }
}

/**
 * The table, 340 wide with its back edge at 0: what is coming on the left, and what is playing on the
 * right, once it has been put there.
 */
internal fun DrawScope.djDecks(next: Painter?, now: Painter?, turned: Float, accent: Color) {
    val table = Path().apply { moveTo(14f, 0f); lineTo(326f, 0f); lineTo(344f, 46f); lineTo(-4f, 46f); close() }
    drawPath(table, Color(0xFF17171E))
    drawPath(table, Color.White.copy(alpha = 0.13f), style = Stroke(1f))
    drawRect(accent, Offset(-4f, 46f), Size(348f, 2f))
    djDisc(DjRecord(Offset(72f, 22f), 52f, 0.34f), next, 0f, accent)
    djDisc(DjRecord(Offset(268f, 22f), 52f, 0.34f), now, turned, accent)
    for (i in 0 until 4) {
        val x = 148f + i * 15f
        drawLine(Color(0xFF3A3A44), Offset(x, 8f), Offset(x, 36f), 5f, StrokeCap.Round)
        drawRoundRect(WHITE, Offset(x - 7f, listOf(20f, 13f, 28f, 17f)[i]), Size(14f, 5f), CornerRadius(2f))
    }
}
