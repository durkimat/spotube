/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.size.Size
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.spotube.core.ui.theming.AppIcon
import org.spotube.spotube.core.ui.theming.AppTheme
import org.spotube.spotube.resources.iconsax.Iconsax
import org.spotube.spotube.resources.iconsax.IconsaxMusic

@Composable
internal fun Words(
    text: String,
    size: Int,
    modifier: Modifier = Modifier,
    weight: FontWeight = FontWeight.Normal,
    color: Color = MillenniumTheme.colors.text,
    lines: Int = 1,
) {
    val calm = LocalCalm.current != null
    val shown = if (calm) calmSize(size) else size
    BasicText(
        text,
        modifier = modifier,
        maxLines = lines,
        overflow = TextOverflow.Ellipsis,
        style = AppTheme.typography.labelSmall.merge(
            TextStyle(color = color, fontSize = shown.sp, lineHeight = (shown + 6).sp, fontWeight = weight).let {
                if (calm) it.copy(letterSpacing = calmSpacing(shown).sp) else it
            }
        ),
    )
}

/** Cover art, or a music note where there is none. [model] is whatever Coil can load. */
@Composable
internal fun Cover(
    model: Any?, modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(4.dp), onError: () -> Unit = {},
) {
    Box(modifier.clip(shape).background(MillenniumTheme.colors.raised), contentAlignment = Alignment.Center) {
        val empty = model == null || model == ""
        // The note stands in until the picture is there, and goes: a logo with no background would show it.
        var shown by remember(model) { mutableStateOf(false) }
        if (!shown) AppIcon(Iconsax.IconsaxMusic, null, Modifier.fillMaxSize(0.4f), tint = MillenniumTheme.colors.muted)
        if (!empty) AsyncImage(
            model, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
            onSuccess = { shown = true }, onError = { onError() },
        )
    }
}

@Composable
internal fun FilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = MillenniumTheme.colors
    Box(
        Modifier.clip(CircleShape).background(if (selected) colors.accent else colors.raised)
            .clickable(role = Role.Tab, onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Words(label, 13, weight = FontWeight.Medium, color = if (selected) colors.background else colors.text)
    }
}

@Composable
internal fun RoundButton(
    icon: ImageVector,
    description: String,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    iconSize: Dp = 24.dp,
    background: Color = Color.Transparent,
    tint: Color = MillenniumTheme.colors.text,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        modifier.size(size).clip(CircleShape).background(background)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        AppIcon(icon, description, Modifier.size(iconSize), tint = if (enabled) tint else tint.copy(alpha = 0.4f))
    }
}

/**
 * A soft colour taken from the artwork, fading into the background. Loading the image at a few
 * pixels and stretching it gives the colours without any per-platform palette code.
 */
@Composable
internal fun ColourWash(model: Any?, modifier: Modifier = Modifier, strength: Float = 0.55f) {
    val background = MillenniumTheme.colors.background
    val context = LocalPlatformContext.current
    Box(modifier) {
        if (model != null && model != "") {
            AsyncImage(
                model = ImageRequest.Builder(context).data(model).size(Size(3, 3)).build(),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.FillBounds,
                filterQuality = FilterQuality.Medium,
                alpha = strength,
            )
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, background))))
    }
}
