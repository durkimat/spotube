/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 *
 * The DJ dropping in on other screens: in from one edge, a short look about, and out again. It takes no
 * touches, and no two flights are alike.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.delay
import org.spotube.millennium.theme.MillenniumTheme

/** The ways of getting about. */
internal enum class DjFlightStyle { Swoop, Loop, Zigzag, Spiral, Dart }

/** Where the DJ is on a flight, and how far it leans into it, in degrees. */
internal data class DjFly(val at: Offset, val lean: Float)

private const val STEPS = 24

/**
 * One flight over a screen [width] by [height], starting and ending [margin] beyond its edges. It runs through
 * points picked by chance along a smooth curve, slowing for a look about at one of them.
 */
internal class DjFlight(
    width: Float, height: Float, margin: Float, random: Random, val style: DjFlightStyle,
) {
    private val xs: FloatArray
    private val ys: FloatArray
    /** When, in seconds, each point of the curve is reached. */
    private val times: FloatArray
    private val shake = margin * (0.05f + random.nextFloat() * 0.07f)
    private val beat = 5f + random.nextFloat() * 4f
    private val phase = random.nextFloat() * 6f

    val seconds: Float get() = times.last()

    init {
        fun outside(side: Int): Offset = when (side) {
            0 -> Offset(-margin, height * (0.1f + random.nextFloat() * 0.75f))
            1 -> Offset(width + margin, height * (0.1f + random.nextFloat() * 0.75f))
            2 -> Offset(width * random.nextFloat(), -margin)
            else -> Offset(width * random.nextFloat(), height + margin)
        }
        fun inside() = Offset(width * (0.12f + random.nextFloat() * 0.76f), height * (0.12f + random.nextFloat() * 0.7f))

        val from = random.nextInt(4)
        val to = (from + 1 + random.nextInt(3)) % 4
        val stops = List(if (style == DjFlightStyle.Dart) 2 else 3) { inside() }
        val rests = random.nextInt(stops.size)
        val points = mutableListOf(outside(from))
        var restsAt = 0
        var before = points.first()
        stops.forEachIndexed { i, stop ->
            if (style == DjFlightStyle.Zigzag) {
                val across = Offset(-(stop.y - before.y), stop.x - before.x) * 0.22f
                points += before + (stop - before) * 0.33f + across
                points += before + (stop - before) * 0.66f - across
            }
            points += stop
            if (i == rests) {
                restsAt = points.lastIndex
                if (style == DjFlightStyle.Loop || style == DjFlightStyle.Spiral) {
                    val turns = if (style == DjFlightStyle.Loop) 8 else 14
                    val way = if (random.nextBoolean()) 1f else -1f
                    val radius = margin * (0.7f + random.nextFloat() * 0.7f)
                    for (k in 1..turns) {
                        val angle = way * k * (2 * PI / 8).toFloat()
                        val size = if (style == DjFlightStyle.Loop) radius else radius * (1.3f - k / turns.toFloat())
                        points += stop + Offset(sin(angle) * size, (cos(angle) - 1f) * size)
                    }
                }
            }
            before = stop
        }
        points += outside(to)

        val count = (points.size - 1) * STEPS + 1
        xs = FloatArray(count)
        ys = FloatArray(count)
        for (n in 0 until count) {
            val i = (n / STEPS).coerceAtMost(points.size - 2)
            val t = (n - i * STEPS) / STEPS.toFloat()
            val a = points[(i - 1).coerceAtLeast(0)]
            val b = points[i]
            val c = points[i + 1]
            val d = points[(i + 2).coerceAtMost(points.lastIndex)]
            // Catmull-Rom: through every point, without corners.
            fun at(a: Float, b: Float, c: Float, d: Float) = 0.5f * (
                2 * b + (c - a) * t + (2 * a - 5 * b + 4 * c - d) * t * t + (3 * b - a - 3 * c + d) * t * t * t
                )
            xs[n] = at(a.x, b.x, c.x, d.x)
            ys[n] = at(a.y, b.y, c.y, d.y)
        }

        val lengths = FloatArray(count)
        for (n in 1 until count) lengths[n] = lengths[n - 1] + hypot(xs[n] - xs[n - 1], ys[n] - ys[n - 1])
        val rest = lengths[restsAt * STEPS]
        val pace = width * (if (style == DjFlightStyle.Dart) 1.05f else 0.6f + random.nextFloat() * 0.25f)
        times = FloatArray(count)
        for (n in 1 until count) {
            val near = (lengths[n] - rest) / (margin * 0.8f)
            val slowed = 1f - 0.85f * exp(-near * near)
            times[n] = times[n - 1] + (lengths[n] - lengths[n - 1]) / (pace * slowed)
        }
    }

    private fun spot(time: Float): Offset {
        var low = 0
        var high = times.lastIndex
        while (high - low > 1) {
            val middle = (low + high) / 2
            if (times[middle] <= time) low = middle else high = middle
        }
        val span = times[high] - times[low]
        val t = if (span <= 0f) 0f else ((time - times[low]) / span).coerceIn(0f, 1f)
        val wobble = Offset(sin(time * beat + phase), cos(time * beat * 1.4f + phase)) * shake
        return Offset(xs[low] + (xs[high] - xs[low]) * t, ys[low] + (ys[high] - ys[low]) * t) + wobble
    }

    fun at(time: Float): DjFly {
        val here = spot(time.coerceIn(0f, seconds))
        val soon = spot((time + 0.12f).coerceIn(0f, seconds))
        val lean = ((soon.x - here.x) / (abs(soon.x - here.x) + abs(soon.y - here.y) + shake) * 28f)
        return DjFly(here, lean)
    }
}

/** A style other than the [last] one. */
internal fun djFlightStyle(last: DjFlightStyle?, random: Random): DjFlightStyle =
    DjFlightStyle.entries.filter { it != last }.random(random)

/** The wait before the first visit after leaving the studio, and between one and the next. */
internal fun djVisitWait(first: Boolean, random: Random): Long =
    if (first) 20_000L + random.nextInt(20_000) else 120_000L + random.nextInt(180_000)

/**
 * The visits themselves, laid over the whole app while the DJ is on and its studio is shut. Nothing here
 * listens for touches, so what is underneath works as usual.
 */
@Composable
internal fun SpottyFlyDjVisits(who: DjCharacter) {
    val accent = MillenniumTheme.colors.accent
    val typing by rememberUpdatedState(WindowInsets.ime.getBottom(LocalDensity.current) > 0)
    val size = remember { FloatArray(2) }
    val dp = LocalDensity.current.density
    var fly by remember { mutableStateOf<DjFly?>(null) }
    var flap by remember { mutableStateOf(0f) }
    LaunchedEffect(Unit) {
        val random = Random.Default
        var style: DjFlightStyle? = null
        var first = true
        while (true) {
            delay(djVisitWait(first, random))
            // Never over somebody typing.
            if (typing || size[0] <= 0f) continue
            first = false
            style = djFlightStyle(style, random)
            val flight = DjFlight(size[0], size[1], 70.dp.value * dp, random, style)
            var start = 0L
            var time = 0f
            while (time < flight.seconds && !typing) withFrameNanos { now ->
                if (start == 0L) start = now
                time = (now - start) / 1e9f
                fly = flight.at(time)
                flap = abs(sin(time * 38f))
            }
            fly = null
        }
    }
    Canvas(Modifier.fillMaxSize()) {
        size[0] = this.size.width
        size[1] = this.size.height
        val here = fly ?: return@Canvas
        translate(here.at.x, here.at.y) {
            // A head is about 66 across in the drawings; a visitor's is about 26 dp.
            scale(0.4f * density, Offset.Zero) {
                val pose = who.standing.copy(tilt = here.lean, wing = -6f + flap * 24f)
                translate(0f, -who.head) { djCast(who, pose, accent) }
            }
        }
    }
}
