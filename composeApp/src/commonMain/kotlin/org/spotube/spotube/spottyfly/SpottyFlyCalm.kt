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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.luminance
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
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
import dev.chrisbanes.haze.glass.GlassOptics
import dev.chrisbanes.haze.glass.GlassStyle
import dev.chrisbanes.haze.glass.OpticalSizeValue
import dev.chrisbanes.haze.glass.RefractionProfile
import dev.chrisbanes.haze.glass.hazeGlass
import dev.chrisbanes.haze.hazeSource
import kotlin.math.abs
import org.spotube.millennium.theme.MillenniumTheme

/** The bundled "Calm Glass" theme. What it changes beyond colours and fonts lives here. */
internal const val CALM_THEME_ID = "calm-glass"

/** Raised whenever the bundled theme file changes, so that installed copies are replaced. */
internal const val CALM_THEME_VERSION = 4

/** Where glass can go. Each has its own switch in the theme's settings, named [setting]. */
internal enum class GlassArea(val setting: String) { Bars("glassBars"), TopBar("glassTopBar"), Menus("glassMenus"), SideMenu("glassSideMenu"), Player("glassPlayer") }

/**
 * Present while the Calm Glass theme is the selected one. [clarity] is how see-through its glass is and
 * [bend] how much it bends what's behind it, both 0 to 1. [pages] is what the bottom bars sit over;
 * [app] also includes those bars, for panels that cover them. [merge] folds the bottom bars into one row
 * as a list is scrolled.
 */
internal class CalmStyle(
    val clarity: Float,
    val bend: Float,
    val areas: Set<GlassArea>,
    val pages: HazeState,
    val app: HazeState,
    val merge: Boolean,
)

internal val LocalCalm = staticCompositionLocalOf<CalmStyle?> { null }

/** Whether [area] is glass at the moment; if not, the caller paints it solid as usual. */
@Composable
internal fun glassOn(area: GlassArea): Boolean = LocalCalm.current?.areas?.contains(area) == true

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

/** Marks the pages the bottom bars' glass shows. */
@Composable
internal fun Modifier.calmGlassSource(): Modifier {
    val calm = LocalCalm.current ?: return this
    return hazeSource(calm.pages)
}

/**
 * A pane of glass over [source], tinted towards [base]. With bending on, it refracts what's behind it
 * near its edges (Android 13 and later; older versions frost or, before 12, fill it nearly solid).
 * [panel]s hold text to be read, so they keep more tint.
 */
@Composable
internal fun Modifier.calmGlass(shape: RoundedCornerShape, base: Color, source: HazeState, panel: Boolean = false): Modifier {
    val calm = LocalCalm.current ?: return this
    val page = MillenniumTheme.colors.background
    val light = page.luminance() > 0.5f
    val tint = base.copy(alpha = (if (panel) 0.92f else 0.80f) - 0.55f * calm.clarity)
    val solid = base.copy(alpha = 0.95f)
    val edge = MillenniumTheme.colors.text.copy(alpha = 0.14f)
    if (calm.bend <= 0f) {
        val frost = remember(page, tint, solid) {
            HazeBlurStyle {
                blurRadius(24.dp)
                backgroundColor(page)
                colorEffects(listOf(HazeColorEffect.tint(tint)))
                fallbackColorEffect(HazeColorEffect.tint(solid))
            }
        }
        return clip(shape).hazeBlur(input = HazeInput.Sources(source), style = frost).border(0.5.dp, edge, shape)
    }
    val glass = remember(shape, page, tint, solid, calm.bend, panel) {
        GlassStyle.regular.then {
            shape(shape)
            optics(
                GlassOptics.regular.copy(
                    refractionStrength = 0.4f + 0.6f * calm.bend,
                    refractionDisplacement = (24 + 48 * calm.bend).dp,
                    refractionProfile = RefractionProfile.Edge((14 + 14 * calm.bend).dp),
                    depth = OpticalSizeValue.Fixed(1f),
                    blurRadius = OpticalSizeValue.Fixed(if (panel) 24.dp else 10.dp),
                )
            )
            // The built-in style follows the system's light or dark; these follow the app's.
            contrast(0f)
            whitePoint(0f)
            chromaMultiplier(1.2f)
            chromaticAberrationStrength(0.04f * calm.bend)
            ambientResponse(if (light) 0.15f else 0.08f)
            specularIntensity(if (light) 0.45f else 0.35f)
            edgeShadow(Color.Black.copy(alpha = if (light) 0.12f else 0.3f))
            edgeOutline(edge, 0.7.dp, topAndBottomStrength = 1f)
            rimHighlight(if (light) 0.7f else 0.35f, 1.dp, 0f)
            backgroundColor(page)
            tint(tint)
            fallbackColor(solid)
        }
    }
    return hazeGlass(input = HazeInput.Sources(source), style = glass)
}

/** The bounce at the ends of a list: the content follows the finger, less and less, then springs back. */
internal object BounceFactory : OverscrollFactory {
    override fun createOverscrollEffect(): OverscrollEffect = Bounce()
    override fun equals(other: Any?) = other === this
    override fun hashCode() = 1
}

private const val PULL = 0.5f
private const val REACH = 600f

/** Less than this is a rounding remainder from a list, not a finger pulling past its end. */
private const val SLACK = 0.5f

internal class Bounce : OverscrollEffect {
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
        val left = (rest - scrolled).let { Offset(if (abs(it.x) < SLACK) 0f else it.x, if (abs(it.y) < SLACK) 0f else it.y) }
        offset += Offset(resisted(offset.x, left.x), resisted(offset.y, left.y))
        return delta
    }

    override suspend fun applyToFling(velocity: Velocity, performFling: suspend (Velocity) -> Velocity) {
        // A flick back into the list scrolls it, whatever stretch is left over; only one that pulls
        // further past the end goes to the spring.
        val intoList = offset.x * velocity.x + offset.y * velocity.y < 0f
        val left = if (intoList || offset.getDistance() < 1f) {
            offset = Offset.Zero
            velocity - performFling(velocity)
        } else velocity
        if (offset == Offset.Zero && abs(left.x) < 1f && abs(left.y) < 1f) return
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
