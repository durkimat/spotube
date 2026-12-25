/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import org.spotube.millennium.theme.MillenniumTheme
import kotlin.math.roundToInt

/** A settings slider that only moves for a tap or a sideways drag, so scrolling past it changes nothing. */
@Composable
internal fun SettingSlider(value: Float, range: ClosedFloatingPointRange<Float>, step: Float, label: String, onChange: (Float) -> Unit) {
    val colors = MillenniumTheme.colors
    val change by rememberUpdatedState(onChange)
    val current by rememberUpdatedState(value)
    val span = (range.endInclusive - range.start).coerceAtLeast(0.0001f)
    fun snapped(to: Float) =
        (range.start + ((to - range.start) / step).roundToInt() * step).coerceIn(range.start, range.endInclusive)
    fun set(to: Float) {
        val next = snapped(to)
        if (next != current) change(next)
    }
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(40.dp)
            .semantics {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(value, range)
                setProgress { set(it); true }
            }
            .pointerInput(range, step) {
                val edge = 10.dp.toPx()
                fun at(x: Float) = range.start + ((x - edge) / (size.width - edge * 2)).coerceIn(0f, 1f) * span
                detectTapGestures { set(at(it.x)) }
            }
            .pointerInput(range, step) {
                val edge = 10.dp.toPx()
                fun at(x: Float) = range.start + ((x - edge) / (size.width - edge * 2)).coerceIn(0f, 1f) * span
                detectHorizontalDragGestures { event, _ ->
                    event.consume()
                    set(at(event.position.x))
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val part = ((value - range.start) / span).coerceIn(0f, 1f)
        val travel = maxWidth - 20.dp
        Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp).height(6.dp).clip(CircleShape).background(colors.raised))
        Box(Modifier.padding(start = 10.dp).width(travel * part).height(6.dp).clip(CircleShape).background(colors.text))
        Box(Modifier.offset(x = travel * part).size(20.dp).clip(CircleShape).background(colors.text))
    }
}
