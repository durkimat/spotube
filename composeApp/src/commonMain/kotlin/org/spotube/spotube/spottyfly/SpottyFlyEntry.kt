/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composeunstyled.Text
import org.spotube.millennium.composables.MillenniumTextField
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.spotube.core.ui.theming.AppTheme

/**
 * Something to type into on a service's settings page: its name, a box that is there to be seen, and a
 * line about it. [secret] hides what is typed.
 */
@Composable
internal fun SpottyFlyEntry(
    title: String,
    value: String,
    onChange: (String) -> Unit,
    help: String? = null,
    placeholder: String = "",
    secret: Boolean = false,
) {
    val state = rememberTextFieldState(value)
    val changed by rememberUpdatedState(onChange)
    // Cleared or tidied from outside, the box follows.
    LaunchedEffect(value) {
        if (state.text.toString().trim() != value) state.setTextAndPlaceCursorAtEnd(value)
    }
    LaunchedEffect(state) {
        var before = state.text.toString()
        snapshotFlow { state.text.toString() }.collect {
            if (it != before) changed(it.trim())
            before = it
        }
    }
    Column(
        Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(title, style = AppTheme.typography.titleSmall)
        if (secret) HiddenField(placeholder, state)
        else MillenniumTextField(state = state, placeholder = placeholder, modifier = Modifier.fillMaxWidth())
        if (help != null) Text(help, style = AppTheme.typography.bodySmall, color = AppTheme.colors.onSurfaceVariant)
    }
}

/** Drawn like the two fields above it: [Password]'s own fill is the panel's colour, so it can't be seen there. */
@Composable
internal fun HiddenField(placeholder: String, state: TextFieldState) {
    val colors = MillenniumTheme.colors
    BasicSecureTextField(
        state,
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(colors.text.copy(alpha = 0.06f))
            .padding(horizontal = 14.dp, vertical = 16.dp),
        textStyle = TextStyle(color = colors.text, fontSize = 16.sp),
        cursorBrush = SolidColor(colors.accent),
        decorator = { field ->
            Box {
                if (state.text.isEmpty()) Text(placeholder, style = TextStyle(color = colors.muted, fontSize = 16.sp))
                field()
            }
        },
    )
}
