/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.composeunstyled.Text
import org.jetbrains.compose.resources.stringResource
import org.spotube.spotube.core.ui.theming.AppTheme
import spotube.composeapp.generated.resources.*

/** The launcher icon's foreground, bundled as an Android asset; desktop shows only the tile. */
private const val APP_ICON = "file:///android_asset/spottyfly_logo.png"

@Composable
internal fun SpottyFlyLogo() {
    // Scaled up as a launcher does: the outer third of an adaptive icon layer is margin.
    Box(Modifier.size(96.dp).clip(RoundedCornerShape(22.dp)).background(Color(0xFF121212))) {
        AsyncImage(APP_ICON, null, Modifier.fillMaxSize().scale(1.5f))
    }
}

@Composable
internal fun SpottyFlyWordmark(modifier: Modifier = Modifier, fontSize: TextUnit) {
    Text(
        stringResource(Res.string.spottyfly_name),
        modifier = modifier,
        style = TextStyle(fontWeight = FontWeight.ExtraBold),
        fontSize = fontSize,
        color = AppTheme.colors.onSurface,
    )
}
