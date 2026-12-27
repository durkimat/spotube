/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.runtime.*
import org.spotube.millennium.composables.MillenniumDialogHeader
import org.spotube.millennium.composables.MillenniumDialogTitle
import org.spotube.millennium.composables.MillenniumDialogClose
import org.spotube.millennium.composables.MillenniumDialogBody
import org.spotube.millennium.composables.MillenniumDialogFooter
import org.spotube.millennium.composables.MillenniumDialog
import org.spotube.millennium.composables.MillenniumButton
import org.spotube.millennium.composables.MillenniumButtonStyle
import com.composeunstyled.Text
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.mp.KoinPlatform
import spotube.composeapp.generated.resources.*

/** Null where there is nothing to install with (the desktop builds). */
@Composable
private fun rememberDevice(): SpottyFlyDevice? = remember { KoinPlatform.getKoin().getOrNull<SpottyFlyDevice>() }

private fun SpottyFlyDevice.mayDownloadUpdate(prefs: SpottyFlyPrefs) = !isMetered() || prefs.mobileDownloads.value

/** Looks for a newer build when the app opens, and offers it once it has been fetched. */
@Composable
internal fun SpottyFlyUpdatePrompt() {
    val device = rememberDevice() ?: return
    val prefs: SpottyFlyPrefs = koinInject()
    val updater: SpottyFlyUpdater = koinInject()
    val state by updater.state.collectAsState()
    var later by remember { mutableStateOf(false) }
    val offline by prefs.offline.collectAsState()
    LaunchedEffect(offline) { if (!offline) updater.check(device.mayDownloadUpdate(prefs)) }
    val ready = state as? SpottyFlyUpdate.Ready ?: return
    if (later) return
    val dialogGlass = spottyFlyDialogGlass()
    MillenniumDialog(modifier = dialogGlass ?: Modifier, panelBackground = dialogGlass?.let { SolidColor(Color.Transparent) }, visible = true, onDismissRequest = { later = true }) {
        MillenniumDialogHeader(background = spottyFlyDialogBar()) {
            MillenniumDialogTitle(text = stringResource(Res.string.spottyfly_update_title))
            MillenniumDialogClose()
        }
        MillenniumDialogBody {
            Words(stringResource(Res.string.spottyfly_update_ready, ready.build), 14, lines = 4)
        }
        MillenniumDialogFooter(background = spottyFlyDialogBar()) {
            MillenniumButton(onClick = { later = true }, style = MillenniumButtonStyle.Secondary) {
                Text(stringResource(Res.string.spottyfly_update_later))
            }
            MillenniumButton(onClick = { later = true; device.install(ready.file.toString()) }) {
                Text(stringResource(Res.string.spottyfly_update_install))
            }
        }
    }
}

/** The settings row: which build this is, and checking for a newer one. */
@Composable
internal fun SpottyFlyUpdateStatus() {
    val device = rememberDevice() ?: return
    val prefs: SpottyFlyPrefs = koinInject()
    val updater: SpottyFlyUpdater = koinInject()
    val state by updater.state.collectAsState()
    val scope = rememberCoroutineScope()
    val status = when (val now = state) {
        SpottyFlyUpdate.Idle -> stringResource(Res.string.spottyfly_update_tap)
        SpottyFlyUpdate.Checking -> stringResource(Res.string.spottyfly_update_checking)
        SpottyFlyUpdate.Current -> stringResource(Res.string.spottyfly_update_current)
        is SpottyFlyUpdate.Waiting -> stringResource(Res.string.spottyfly_update_waiting, now.build)
        is SpottyFlyUpdate.Downloading -> stringResource(Res.string.spottyfly_update_downloading, now.build, now.percent)
        is SpottyFlyUpdate.Ready -> stringResource(Res.string.spottyfly_update_tap_install, now.build)
        SpottyFlyUpdate.Failed -> stringResource(Res.string.spottyfly_update_failed)
    }
    DeviceRow(
        stringResource(Res.string.spottyfly_update_row, SPOTTYFLY_BUILD), status,
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    ) {
        val now = state
        if (now is SpottyFlyUpdate.Ready) device.install(now.file.toString())
        // Tapping is the go-ahead, even on mobile data.
        else scope.launch { updater.check(mayDownload = true) }
    }
}
