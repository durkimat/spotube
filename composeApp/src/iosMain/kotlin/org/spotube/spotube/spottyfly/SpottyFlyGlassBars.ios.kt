/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

@Composable
internal actual fun Modifier.glassBars(
    levels: FloatArray,
    peaks: FloatArray,
    tick: () -> Long,
    accent: Color,
    left: Color,
    right: Color,
    bend: Float,
): Modifier? = null
