/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import org.spotube.millennium.theme.MillenniumTheme
import kotlin.math.max

private const val FALL = 1.8f
private const val PEAK_FALL = 0.35f
/** How far up the picture a full bar reaches. */
internal const val SPECTRUM_HEIGHT = 0.5f
private const val DEFAULT_BEND = 0.6f

/**
 * The analyser. Where the phone can, [behind] is drawn and the bars are glass that bends it; otherwise
 * the bars are painted to look like glass, on [plain].
 */
@Composable
internal fun SpectrumBars(plain: Modifier, behind: @Composable (Modifier) -> Unit, modifier: Modifier = Modifier) {
    val accent = MillenniumTheme.colors.accent
    val level = remember { FloatArray(SpottyFlySpectrum.BARS) }
    val peak = remember { FloatArray(SpottyFlySpectrum.BARS) }
    var tick by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) withFrameNanos { time ->
            val step = if (last == 0L) 0f else ((time - last) / 1e9f).coerceAtMost(0.1f)
            last = time
            val heard = SpottyFlySpectrum.now()
            for (i in level.indices) {
                level[i] = max(heard?.get(i) ?: 0f, level[i] - FALL * step)
                peak[i] = max(level[i], peak[i] - PEAK_FALL * step)
            }
            tick = time
        }
    }
    // Two near neighbours of the accent, for a hint of colour across the bars.
    val bent = Modifier.glassBars(
        level, peak, { tick }, accent, turned(accent, -55f), turned(accent, 55f), LocalCalm.current?.bend ?: DEFAULT_BEND,
    )
    if (bent != null) {
        behind(modifier.then(bent))
        return
    }
    Canvas(modifier.then(plain)) {
        tick // Redraw each frame.
        val slot = size.width / level.size
        val width = slot * 0.68f
        val corner = CornerRadius(width / 2, width / 2)
        val rim = Stroke(1.dp.toPx())
        for (i in level.indices) {
            val left = i * slot + (slot - width) / 2
            val height = max(width, level[i] * size.height * SPECTRUM_HEIGHT)
            val top = size.height - height
            val body = Size(width, height)
            drawRoundRect(
                Brush.verticalGradient(listOf(accent.copy(alpha = 0.85f), accent.copy(alpha = 0.3f)), top, size.height),
                Offset(left, top), body, corner,
            )
            drawRoundRect(
                Brush.horizontalGradient(
                    listOf(Color.White.copy(alpha = 0.05f), Color.White.copy(alpha = 0.45f), Color.Transparent),
                    left, left + width * 0.75f,
                ),
                Offset(left, top), body, corner,
            )
            drawRoundRect(
                Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.9f), accent.copy(alpha = 0.5f)), top, size.height),
                Offset(left, top), body, corner, style = rim,
            )
            val cap = size.height - max(width, peak[i] * size.height * SPECTRUM_HEIGHT) - 5.dp.toPx()
            drawRoundRect(accent.copy(alpha = 0.7f), Offset(left, cap), Size(width, 3.dp.toPx()), corner)
        }
    }
}

/** Something for the glass to bend when there is no cover art: slanted bands of the accent colour. */
@Composable
internal fun SpectrumBackdrop(modifier: Modifier = Modifier) {
    val accent = MillenniumTheme.colors.accent
    val base = MillenniumTheme.colors.raised
    Canvas(modifier.clip(RoundedCornerShape(8.dp))) {
        drawRect(base)
        val step = size.width / 5
        for (i in 0 until 12) {
            val x = i * step
            drawLine(
                accent.copy(alpha = if (i % 2 == 0) 0.75f else 0.35f),
                Offset(x + step, -step), Offset(x - size.height - step, size.height + step), strokeWidth = step * 0.36f,
            )
        }
    }
}
