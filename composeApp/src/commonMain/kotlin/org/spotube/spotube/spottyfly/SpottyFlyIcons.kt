/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Our own line icons for the bottom bar, outlined at rest and filled when selected. */
internal object SpottyFlyIcons {
    private fun icon(name: String, path: String, filled: Boolean = false, width: Float = 2f) =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
            pathData = addPathNodes(path),
            fill = if (filled) SolidColor(Color.Black) else null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ).build()

    private const val HOUSE = "M3 10.5 L12 3 L21 10.5 V21 H14.5 V15 H9.5 V21 H3 Z"
    private const val LENS = "M4 10.5 a6.5 6.5 0 1 0 13 0 a6.5 6.5 0 1 0 -13 0 M15.5 15.5 L21 21"
    private const val SHELVES = "M4 3 V21 M10 3 V21 M15 4 L20.5 20.5"

    val Home = icon("home", HOUSE)
    val HomeSelected = icon("homeSelected", HOUSE, filled = true)
    val Search = icon("search", LENS)
    val SearchSelected = icon("searchSelected", LENS, width = 3f)
    val Library = icon("library", SHELVES)
    val LibrarySelected = icon("librarySelected", SHELVES, width = 3f)
    val Create = icon("create", "M12 4 V20 M4 12 H20")
    val Grid = icon("grid", "M4 4 H10 V10 H4 Z M14 4 H20 V10 H14 Z M4 14 H10 V20 H4 Z M14 14 H20 V20 H14 Z")
    val Rows = icon("rows", "M9 6 H20 M9 12 H20 M9 18 H20 M4 6 H4.5 M4 12 H4.5 M4 18 H4.5")
}
