/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineScope
import androidx.compose.ui.unit.Velocity
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlin.math.roundToInt

/**
 * How far the bottom bars have folded into one row: 0 is apart, 1 is one row (a spring may pass either end
 * a little). Handed round as a function so that it is read while laying out and drawing: each frame of the
 * fold then moves things without building them again.
 */
internal val LocalBarMerge = staticCompositionLocalOf<() -> Float> { { 0f } }

/**
 * Folds the bars as the finger scrolls a list: how far they are folded is how far the list has moved, so
 * a slow drag folds them slowly and a finger held still leaves them part-way. A flick carries them on with
 * the list, and whatever is left when it comes to rest is finished off to the nearer end.
 */
internal class BarMergeScroll(private val length: Float, private val scope: CoroutineScope) : NestedScrollConnection {
    /** 0 is apart, 1 is one row. */
    var amount by mutableFloatStateOf(0f)
        private set
    private var settling: Job? = null

    fun unfold() = settle(0f)

    private fun settle(to: Float) {
        settling?.cancel()
        if (amount == to) return
        settling = scope.launch {
            animate(amount, to, animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)) { value, _ ->
                amount = value.coerceIn(0f, 1f)
            }
        }
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        // What the list moved; and at its very top, what was left of a drag back towards the tabs.
        val moved = consumed.y + available.y.coerceAtLeast(0f)
        if (moved != 0f) {
            settling?.cancel()
            amount = (amount - moved / length).coerceIn(0f, 1f)
        }
        return Offset.Zero
    }

    /** Called when the finger lifts and any coasting is over. */
    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
        settle(if (amount > 0.5f) 1f else 0f)
        return Velocity.Zero
    }
}

@Composable
internal fun rememberBarMergeScroll(): BarMergeScroll {
    val length = with(LocalDensity.current) { 110.dp.toPx() }
    val scope = rememberCoroutineScope()
    return remember(length, scope) { BarMergeScroll(length, scope) }
}

/**
 * The cover that grows from the mini player into the full player. The sheet's own position drives it, so
 * it follows the finger both ways. While it is in the air the two real covers are hidden.
 */
internal class ArtFlight(private val progress: () -> Float) {
    var model by mutableStateOf<Any?>(null)
    var small by mutableStateOf<Rect?>(null)
    /** Where the big cover sits within the full player, so that it is right wherever the sheet is. */
    var big by mutableStateOf<Rect?>(null)
    var playerOrigin = Offset.Zero

    val flying by derivedStateOf {
        val to = big
        val p = progress()
        // A big cover that has been scrolled off the top is not something to fly to.
        to != null && small != null && to.bottom > to.height / 2 && p > 0.001f && p < 0.999f
    }

    fun at(): Rect {
        val p = progress().coerceIn(0f, 1f)
        val from = small!!
        val to = big!!
        fun mix(a: Float, b: Float) = a + (b - a) * p
        return Rect(mix(from.left, to.left), mix(from.top, to.top), mix(from.right, to.right), mix(from.bottom, to.bottom))
    }

    val amount get() = progress().coerceIn(0f, 1f)
}

internal val LocalArtFlight = staticCompositionLocalOf<ArtFlight?> { null }

/** Marks the mini player's cover. */
@Composable
internal fun Modifier.artFlightStart(model: Any?): Modifier {
    val flight = LocalArtFlight.current ?: return this
    SideEffect { flight.model = model }
    return onGloballyPositioned {
        // Only at rest: during the flight the sheet has carried the mini player away.
        if (!flight.flying) flight.small = Rect(it.positionInRoot(), it.size.toSize())
    }.graphicsLayer { alpha = if (flight.flying) 0f else 1f }
}

/** Marks the full player's cover. */
@Composable
internal fun Modifier.artFlightEnd(): Modifier {
    val flight = LocalArtFlight.current ?: return this
    return onGloballyPositioned { flight.big = Rect(it.positionInRoot() - flight.playerOrigin, it.size.toSize()) }
        .graphicsLayer { alpha = if (flight.flying) 0f else 1f }
}

/** Marks the full player itself, which the sheet moves. */
@Composable
internal fun Modifier.artFlightPlayer(): Modifier {
    val flight = LocalArtFlight.current ?: return this
    return onGloballyPositioned { flight.playerOrigin = it.positionInRoot() }
}

/** The cover in the air. It goes above everything in the shell. */
@Composable
internal fun ArtFlightOverlay(flight: ArtFlight) {
    if (!flight.flying) return
    val corner = with(LocalDensity.current) { 8.dp.toPx() }
    Cover(
        flight.model,
        Modifier
            .layout { measurable, constraints ->
                val rect = flight.at()
                val placeable = measurable.measure(Constraints.fixed(rect.width.roundToInt(), rect.height.roundToInt()))
                layout(constraints.maxWidth, constraints.maxHeight) {
                    placeable.place(rect.left.roundToInt(), rect.top.roundToInt())
                }
            }
            .graphicsLayer {
                // Rounder while it is small.
                shape = RoundedCornerShape(corner * (1.5f - 0.5f * flight.amount))
                clip = true
            },
        RectangleShape,
    )
}
