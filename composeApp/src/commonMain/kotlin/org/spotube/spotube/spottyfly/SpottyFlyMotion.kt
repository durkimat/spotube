/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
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

/** Folds the bars once a list is scrolled down a little, and unfolds them when it is back at its top. */
internal class BarMergeScroll(private val threshold: Float) : NestedScrollConnection {
    var folded by mutableStateOf(false)
        private set
    private var distance = 0f

    fun unfold() {
        folded = false
        distance = 0f
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        when {
            // Nothing above could take the rest of an upward drag: the list is at its top.
            available.y > 0.5f -> unfold()
            source != NestedScrollSource.UserInput -> Unit
            consumed.y < 0f -> {
                distance -= consumed.y
                if (distance > threshold) folded = true
            }
            consumed.y > 0f -> distance = 0f
        }
        return Offset.Zero
    }
}

@Composable
internal fun rememberBarMergeScroll(): BarMergeScroll {
    val threshold = with(LocalDensity.current) { 28.dp.toPx() }
    return remember(threshold) { BarMergeScroll(threshold) }
}

@Composable
internal fun barMergeAmount(folded: Boolean): () -> Float {
    val amount = animateFloatAsState(
        if (folded) 1f else 0f,
        spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow),
    )
    return remember(amount) { { amount.value } }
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
