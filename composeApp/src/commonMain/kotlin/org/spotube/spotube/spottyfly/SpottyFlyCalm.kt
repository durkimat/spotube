/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.core.spring
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.OverscrollFactory
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.hazeSource
import kotlin.math.abs
import org.spotube.millennium.theme.MillenniumTheme

/** The bundled "Calm Glass" theme. What it changes beyond colours and fonts lives here. */
internal const val CALM_THEME_ID = "calm-glass"

/** Present while the Calm Glass theme is the selected one. [clarity] is how see-through its glass is, 0 to 1. */
internal class CalmStyle(val clarity: Float, val haze: HazeState)

internal val LocalCalm = staticCompositionLocalOf<CalmStyle?> { null }

/** Green Room's text sizes, moved up to the larger scale. */
internal fun calmSize(size: Int): Int = when {
    size <= 11 -> size + 1
    size == 12 -> 13
    size <= 14 -> size + 2
    size <= 16 -> 17
    size <= 18 -> size + 2
    size <= 20 -> 22
    size <= 22 -> 28
    else -> size + 6
}

/** Large text sits closer together. In sp. */
internal fun calmSpacing(size: Int): Float = when {
    size >= 28 -> -0.5f
    size >= 17 -> -0.3f
    size >= 15 -> -0.2f
    else -> 0f
}

/** The vertical space around a list row, roomier in Calm Glass. */
@Composable
internal fun rowSpace(normal: Dp): Dp = if (LocalCalm.current != null) normal + 4.dp else normal

/** Marks the pages the glass blurs. */
@Composable
internal fun Modifier.calmGlassSource(): Modifier {
    val calm = LocalCalm.current ?: return this
    return hazeSource(calm.haze)
}

/**
 * Frosted glass over the pages, tinted towards [base]. Where the system can't blur (before
 * Android 12) it falls back to a nearly solid panel.
 */
@Composable
internal fun Modifier.calmGlass(shape: Shape, base: Color, outline: Boolean = true): Modifier {
    val calm = LocalCalm.current ?: return this
    val page = MillenniumTheme.colors.background
    val style = HazeBlurStyle {
        blurRadius(24.dp)
        backgroundColor(page)
        colorEffects(listOf(HazeColorEffect.tint(base.copy(alpha = 0.85f - 0.6f * calm.clarity))))
        fallbackColorEffect(HazeColorEffect.tint(base.copy(alpha = 0.95f)))
    }
    val edge = if (outline) Modifier.border(0.5.dp, MillenniumTheme.colors.text.copy(alpha = 0.14f), shape) else Modifier
    return clip(shape).hazeBlur(input = HazeInput.Sources(calm.haze), style = style).then(edge)
}

/** The bounce at the ends of a list: the content follows the finger, less and less, then springs back. */
internal object BounceFactory : OverscrollFactory {
    override fun createOverscrollEffect(): OverscrollEffect = Bounce()
    override fun equals(other: Any?) = other === this
    override fun hashCode() = 1
}

private const val PULL = 0.5f
private const val REACH = 600f

private class Bounce : OverscrollEffect {
    private var offset by mutableStateOf(Offset.Zero)

    override val isInProgress: Boolean get() = offset != Offset.Zero

    override val node: DelegatableNode = object : Modifier.Node(), LayoutModifierNode {
        override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
            val placeable = measurable.measure(constraints)
            return layout(placeable.width, placeable.height) {
                placeable.placeWithLayer(0, 0) {
                    translationX = offset.x
                    translationY = offset.y
                }
            }
        }
    }

    override fun applyToScroll(delta: Offset, source: NestedScrollSource, performScroll: (Offset) -> Offset): Offset {
        // Scrolling back first takes up the stretch.
        val back = Offset(takeBack(offset.x, delta.x), takeBack(offset.y, delta.y))
        offset += back
        val rest = delta - back
        val scrolled = performScroll(rest)
        if (source != NestedScrollSource.UserInput) return back + scrolled
        val left = rest - scrolled
        offset += Offset(resisted(offset.x, left.x), resisted(offset.y, left.y))
        return delta
    }

    override suspend fun applyToFling(velocity: Velocity, performFling: suspend (Velocity) -> Velocity) {
        val left = if (offset == Offset.Zero) velocity - performFling(velocity) else velocity
        AnimationState(
            typeConverter = Offset.VectorConverter,
            initialValue = offset,
            initialVelocity = Offset(left.x * PULL, left.y * PULL),
        ).animateTo(Offset.Zero, spring(dampingRatio = 1f, stiffness = 220f, visibilityThreshold = Offset(0.5f, 0.5f))) {
            offset = value
        }
        offset = Offset.Zero
    }

    private fun takeBack(stretch: Float, delta: Float): Float = when {
        stretch > 0f && delta < 0f -> maxOf(delta, -stretch)
        stretch < 0f && delta > 0f -> minOf(delta, -stretch)
        else -> 0f
    }

    private fun resisted(stretch: Float, delta: Float): Float = delta * PULL / (1f + abs(stretch) / REACH)
}
