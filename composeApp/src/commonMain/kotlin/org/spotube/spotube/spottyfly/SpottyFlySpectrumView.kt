/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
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
private const val PEAK_FALL = 0.6f

/** The analyser, drawn as glass rods: a tinted body, a bright rim, a streak of light and a floating cap. */
@Composable
internal fun SpectrumBars(modifier: Modifier = Modifier) {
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
    Canvas(modifier) {
        tick // Redraw each frame.
        val slot = size.width / level.size
        val width = slot * 0.68f
        val corner = CornerRadius(width / 2, width / 2)
        val rim = Stroke(1.dp.toPx())
        for (i in level.indices) {
            val left = i * slot + (slot - width) / 2
            val height = max(width, level[i] * (size.height - width))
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
            val cap = size.height - max(width, peak[i] * (size.height - width)) - 5.dp.toPx()
            drawRoundRect(accent.copy(alpha = 0.7f), Offset(left, cap), Size(width, 3.dp.toPx()), corner)
        }
    }
}
