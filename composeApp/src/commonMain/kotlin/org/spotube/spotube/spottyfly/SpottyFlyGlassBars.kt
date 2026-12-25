/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

/**
 * Bars of glass that bend whatever this modifier is applied to, drawn by a shader on the graphics
 * chip. [levels] and [peaks] are read each time [tick] changes, 0 to 1 of the height. [bend] is how
 * strongly the glass refracts, 0 to 1. Null where the platform has no such shaders.
 */
@Composable
internal expect fun Modifier.glassBars(
    levels: FloatArray,
    peaks: FloatArray,
    tick: () -> Long,
    accent: Color,
    left: Color,
    right: Color,
    bend: Float,
): Modifier?
