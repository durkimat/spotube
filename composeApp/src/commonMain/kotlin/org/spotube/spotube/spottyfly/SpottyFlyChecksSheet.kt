/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.composeunstyled.Text
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.millennium.composables.MillenniumButton
import org.spotube.millennium.composables.MillenniumButtonStyle
import org.spotube.spotube.core.share.ExportFolder
import org.spotube.spotube.core.share.ShareService
import org.spotube.spotube.core.ui.theming.AppTheme
import spotube.composeapp.generated.resources.*
import kotlin.time.Clock

@Composable
internal fun SpottyFlyChecksSheet(onDismiss: () -> Unit) {
    val checks: SpottyFlyChecks = koinInject()
    val share: ShareService = koinInject()
    val folder: ExportFolder = koinInject()
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val state by checks.state.collectAsState()
    val title = stringResource(Res.string.spottyfly_checks_title)
    SpottyFlySheet(title, onDismiss) {
        Text(
            stringResource(Res.string.spottyfly_checks_about),
            style = AppTheme.typography.bodySmall,
            color = AppTheme.colors.onSurfaceVariant,
        )
        Row(
            Modifier.fillMaxWidth().padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MillenniumButton(onClick = { if (state.running) checks.stop() else checks.start() }) {
                Text(
                    stringResource(
                        if (state.running) Res.string.spottyfly_checks_stop else Res.string.spottyfly_checks_run,
                    ),
                )
            }
            if (!state.running && state.lines.isNotEmpty()) {
                MillenniumButton(
                    onClick = {
                        scope.launch {
                            val file = folder.newFile("spottyfly-checks-${Clock.System.now().epochSeconds}.txt")
                            checks.write(file)
                            share.shareFile(file, title, "text/plain")
                        }
                    },
                    style = MillenniumButtonStyle.Secondary,
                ) { Text(stringResource(Res.string.logs_action_share)) }
                MillenniumButton(
                    onClick = { clipboard.setText(AnnotatedString(state.lines.joinToString("\n"))) },
                    style = MillenniumButtonStyle.Secondary,
                ) { Text(stringResource(Res.string.spottyfly_checks_copy)) }
            }
        }
        state.lines.forEach { line ->
            Text(
                line,
                style = AppTheme.typography.bodySmall,
                color = if ("FAILED" in line) AppTheme.colors.error else AppTheme.colors.onSurface,
            )
        }
        if (state.running) SpottyFlySpinner()
    }
}
