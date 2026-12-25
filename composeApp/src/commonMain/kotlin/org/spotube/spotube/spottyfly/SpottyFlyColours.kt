/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.ui.graphics.Color

/** [colour] with its hue moved round by [degrees], keeping how light and how strong it looks. */
internal fun turned(colour: Color, degrees: Float): Color {
    val r = colour.red
    val g = colour.green
    val b = colour.blue
    val high = maxOf(r, g, b)
    val low = minOf(r, g, b)
    val spread = high - low
    if (spread == 0f) return colour
    val hue = 60f * when (high) {
        r -> ((g - b) / spread).mod(6f)
        g -> (b - r) / spread + 2f
        else -> (r - g) / spread + 4f
    }
    return Color.hsv((hue + degrees).mod(360f), spread / high, high)
}
