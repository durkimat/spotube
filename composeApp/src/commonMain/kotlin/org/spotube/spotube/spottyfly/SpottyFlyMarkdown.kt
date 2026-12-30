/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.runtime.Composable
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.style.TextDecoration
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownColor
import com.mikepenz.markdown.m3.markdownTypography
import org.spotube.spotube.core.ui.theming.AppTheme

/**
 * Markdown in the app's own colours. The renderer takes Material's, which don't follow our theme,
 * so that its text was all but invisible in the dark.
 */
@Composable
internal fun SpottyFlyMarkdown(content: String) {
    Markdown(
        content = content,
        colors = markdownColor(text = AppTheme.colors.onSurface),
        typography = markdownTypography(
            textLink = TextLinkStyles(SpanStyle(color = AppTheme.colors.primary, textDecoration = TextDecoration.Underline)),
        ),
    )
}
