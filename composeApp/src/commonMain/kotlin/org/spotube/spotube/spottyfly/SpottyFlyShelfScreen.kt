/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composeunstyled.Text
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.millennium.composables.MillenniumButton
import org.spotube.millennium.composables.MillenniumTextField
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.spotube.core.ui.theming.AppTheme
import org.spotube.spotube.modules.plugin.components.PluginCallout
import org.spotube.spotube.modules.plugin.components.PluginPanel
import spotube.composeapp.generated.resources.*

/** The listener's Audiobookshelf sign-in, for its page among the plugins. Signing out is that page's button. */
@Composable
internal fun SpottyFlyShelfFields(shelf: SpottyFlyAudiobookshelf = koinInject()) {
    val account by shelf.account.collectAsState()
    if (account.signedIn) {
        PluginCallout(stringResource(Res.string.spottyfly_books_shelf_signed_in, account.server, account.user))
        return
    }
    val server = rememberTextFieldState(account.server)
    val user = rememberTextFieldState(account.user)
    val password = rememberTextFieldState()
    var trying by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf<ShelfSignIn?>(null) }
    val scope = rememberCoroutineScope()

    failed?.let {
        PluginCallout(
            stringResource(if (it == ShelfSignIn.Refused) Res.string.spottyfly_books_refused else Res.string.spottyfly_books_unreachable),
            isWarning = true,
        )
    }
    PluginPanel {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            MillenniumTextField(state = server, placeholder = stringResource(Res.string.spottyfly_books_server), modifier = Modifier.fillMaxWidth())
            MillenniumTextField(state = user, placeholder = stringResource(Res.string.spottyfly_books_user), modifier = Modifier.fillMaxWidth())
            HiddenField(stringResource(Res.string.spottyfly_books_password), password)
            MillenniumButton(
                onClick = {
                    trying = true
                    failed = null
                    scope.launch {
                        try {
                            failed = shelf.signIn(server.text.toString(), user.text.toString(), password.text.toString())
                                .takeIf { it != ShelfSignIn.Ok }
                        } finally {
                            trying = false
                        }
                    }
                },
                enabled = !trying && server.text.isNotBlank() && user.text.isNotBlank(),
                loading = trying,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(Res.string.spottyfly_books_sign_in)) }
        }
    }
}

/** Drawn like the two fields above it: [Password]'s own fill is the panel's colour, so it can't be seen there. */
@Composable
private fun HiddenField(placeholder: String, state: TextFieldState) {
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

/** Where audiobooks come from, listed on the Plugins page beside the other kinds of source. */
@Composable
internal fun SpottyFlyAudiobookSources(
    open: Boolean,
    onToggle: () -> Unit,
    onSetUp: () -> Unit,
    shelf: SpottyFlyAudiobookshelf = koinInject(),
) {
    val account by shelf.account.collectAsState()
    val free = stringResource(Res.string.spottyfly_audiobooks_free)
    Column {
        SpottyFlyFoldHeader(
            title = stringResource(Res.string.spottyfly_audiobooks_title),
            summary = if (open) null else if (account.signedIn) "$free, $SHELF_NAME" else free,
            open = open,
            onToggle = onToggle,
        )
        if (!open) return@Column
        Text(
            stringResource(Res.string.spottyfly_audiobooks_help),
            Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            style = AppTheme.typography.bodySmall,
            color = AppTheme.colors.onSurfaceVariant,
        )
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onSetUp).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SpottyFlySourceBadge(SHELF_SOURCE_ID, size = 26.dp)
            Column(Modifier.weight(1f)) {
                Text(SHELF_NAME, style = AppTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    stringResource(if (account.signedIn) Res.string.spottyfly_rec_ready else Res.string.spottyfly_rec_set_up),
                    style = AppTheme.typography.bodySmall,
                    color = AppTheme.colors.onSurfaceVariant,
                )
            }
        }
    }
}
