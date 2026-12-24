/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import compose.icons.FeatherIcons
import compose.icons.feathericons.X
import org.jetbrains.compose.resources.stringResource
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.spotube.core.ui.theming.AppIcon
import spotube.composeapp.generated.resources.*

/** Room at the end of a search box so the words don't run under the cross. */
internal val ClearableFieldPadding = PaddingValues(start = 12.dp, top = 8.dp, end = 40.dp, bottom = 8.dp)

/** The cross that empties a search box; not there while the box is empty. */
@Composable
internal fun ClearTextButton(state: TextFieldState, modifier: Modifier = Modifier) {
    if (state.text.isEmpty()) return
    Box(
        modifier.size(32.dp).clip(CircleShape).clickable(role = Role.Button) { state.clearText() },
        contentAlignment = Alignment.Center,
    ) {
        AppIcon(
            FeatherIcons.X,
            stringResource(Res.string.spottyfly_clear_text),
            Modifier.size(18.dp),
            tint = MillenniumTheme.colors.muted,
        )
    }
}

/** A search box with the cross laid over its right-hand end. [field] must fill the width it is given. */
@Composable
internal fun ClearableField(state: TextFieldState, modifier: Modifier = Modifier, field: @Composable (Modifier) -> Unit) {
    Box(modifier, contentAlignment = Alignment.CenterEnd) {
        field(Modifier.fillMaxWidth())
        ClearTextButton(state, Modifier.padding(end = 6.dp))
    }
}
