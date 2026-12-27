/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import org.spotube.millennium.composables.MillenniumAlertDialog
import org.spotube.millennium.composables.MillenniumDialog
import org.spotube.millennium.composables.MillenniumDialogBody
import org.spotube.millennium.composables.MillenniumDialogFooter
import org.spotube.millennium.composables.MillenniumDialogHeader
import org.spotube.spotube.core.ui.theming.AppTheme

/** A question with its answers: the app's usual dialog, made of glass where SpottyFly's popups are. */
@Composable
fun SpottyFlyAlertDialog(
    visible: Boolean,
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    description: (@Composable () -> Unit)? = null,
    content: (@Composable ColumnScope.() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit,
) {
    val glass = spottyFlyDialogGlass()
    if (glass == null) {
        MillenniumAlertDialog(
            visible = visible,
            onDismissRequest = onDismissRequest,
            title = title,
            modifier = modifier,
            description = description,
            content = content,
            actions = actions,
        )
        return
    }
    MillenniumDialog(
        visible = visible,
        onDismissRequest = onDismissRequest,
        modifier = modifier.safeDrawingPadding().then(glass),
        panelBackground = SolidColor(Color.Transparent),
    ) {
        MillenniumDialogHeader(background = spottyFlyDialogBar()) { ProvideTitle(title) }
        MillenniumDialogBody {
            description?.invoke()
            content?.invoke(this)
        }
        MillenniumDialogFooter(background = spottyFlyDialogBar()) { actions() }
    }
}

@Composable
private fun ProvideTitle(title: @Composable () -> Unit) {
    androidx.compose.runtime.CompositionLocalProvider(
        com.composeunstyled.LocalTextStyle provides AppTheme.typography.titleLarge,
    ) { title() }
}
