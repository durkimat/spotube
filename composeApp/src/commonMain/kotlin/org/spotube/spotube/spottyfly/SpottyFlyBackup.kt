/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import co.touchlab.kermit.Logger
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.dialogs.FileKitDialogSettings
import io.github.vinceglb.filekit.dialogs.compose.rememberFilePickerLauncher
import io.github.vinceglb.filekit.dialogs.compose.rememberFileSaverLauncher
import io.github.vinceglb.filekit.readBytes
import io.github.vinceglb.filekit.write
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import org.spotube.millennium.composables.MillenniumDialog
import org.spotube.millennium.composables.MillenniumDialogBody
import org.spotube.millennium.composables.MillenniumDialogClose
import org.spotube.millennium.composables.MillenniumDialogHeader
import org.spotube.millennium.composables.MillenniumDialogTitle
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.spotube.modules.settings.components.SettingCardItem
import spotube.composeapp.generated.resources.*

/** Keeps the app's settings and sign-ins in a file, where the platform can. */
interface SpottyFlyBackup {
    /** The backup file's contents. */
    fun seal(password: String): ByteArray

    /** Gets [sealed] ready to be put back by [restart]; false when the password doesn't open it. */
    fun stage(sealed: ByteArray, password: String): Boolean

    fun restart()
}

private const val SHORTEST_PASSWORD = 8

private enum class Result { Saved, Failed, Wrong }

/** "Back up" and "Restore" on the Data page; only the latter while the app is first being set up. */
@Composable
internal fun SpottyFlyBackupRows(backup: SpottyFlyBackup, restoreOnly: Boolean = false) {
    val scope = rememberCoroutineScope()
    var choosing by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf<PlatformFile?>(null) }
    var ready by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Result?>(null) }

    fun work(block: suspend () -> Result?) {
        busy = true
        result = null
        scope.launch {
            result = try {
                withContext(Dispatchers.IO) { block() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Logger.withTag("SpottyFly").w(e) { "Backup or restore failed" }
                Result.Failed
            }
            busy = false
        }
    }

    val saver = rememberFileSaverLauncher(dialogSettings = FileKitDialogSettings.createDefault()) { file ->
        val chosen = password
        password = ""
        if (file != null) work { file.write(backup.seal(chosen)); Result.Saved }
    }
    val picker = rememberFilePickerLauncher(dialogSettings = FileKitDialogSettings.createDefault()) { picked = it }

    if (!restoreOnly) SettingCardItem(
        title = stringResource(Res.string.spottyfly_backup_save),
        subtitle = stringResource(
            when {
                busy -> Res.string.spottyfly_backup_working
                result == Result.Saved -> Res.string.spottyfly_backup_saved
                result == Result.Failed -> Res.string.spottyfly_backup_failed
                else -> Res.string.spottyfly_backup_save_help
            }
        ),
        onClick = { if (!busy) choosing = true },
    )
    SettingCardItem(
        title = stringResource(Res.string.spottyfly_backup_restore),
        subtitle = stringResource(
            if (result == Result.Wrong) Res.string.spottyfly_backup_wrong else Res.string.spottyfly_backup_restore_help
        ),
        onClick = { if (!busy) picker.launch() },
    )

    if (choosing) {
        val first = rememberTextFieldState()
        val again = rememberTextFieldState()
        Ask(stringResource(Res.string.spottyfly_backup_save), { choosing = false }) {
            Words(stringResource(Res.string.spottyfly_backup_password_help), 13, color = MillenniumTheme.colors.muted, lines = 4)
            Password(stringResource(Res.string.spottyfly_backup_password), first)
            Password(stringResource(Res.string.spottyfly_backup_again), again)
            val good = first.text.length >= SHORTEST_PASSWORD && first.text.toString() == again.text.toString()
            Action(stringResource(Res.string.spottyfly_backup_choose), good) {
                password = first.text.toString()
                choosing = false
                saver.launch("spottyfly-backup", "sfbackup")
            }
        }
    }
    picked?.let { file ->
        val entered = rememberTextFieldState()
        Ask(stringResource(Res.string.spottyfly_backup_restore), { picked = null }) {
            Words(stringResource(Res.string.spottyfly_backup_replaces), 13, color = MillenniumTheme.colors.muted, lines = 4)
            Password(stringResource(Res.string.spottyfly_backup_password), entered)
            Action(stringResource(Res.string.spottyfly_backup_restore), entered.text.isNotEmpty()) {
                val chosen = entered.text.toString()
                picked = null
                work {
                    if (backup.stage(file.readBytes(), chosen)) {
                        ready = true
                        null
                    } else Result.Wrong
                }
            }
        }
    }
    if (ready) {
        // Nothing is changed until the app starts again, so there is no going on without it.
        Ask(stringResource(Res.string.spottyfly_backup_restore), {}) {
            Words(stringResource(Res.string.spottyfly_backup_restart_help), 13, lines = 4)
            Action(stringResource(Res.string.spottyfly_backup_restart), true) { backup.restart() }
        }
    }
}

@Composable
private fun Ask(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val dialogGlass = spottyFlyDialogGlass()
    MillenniumDialog(modifier = dialogGlass ?: Modifier, panelBackground = dialogGlass?.let { SolidColor(Color.Transparent) }, visible = true, onDismissRequest = onDismiss) {
        MillenniumDialogHeader(background = spottyFlyDialogBar()) {
            MillenniumDialogTitle(text = title)
            MillenniumDialogClose()
        }
        MillenniumDialogBody(scrollable = false) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
        }
    }
}

@Composable
internal fun Password(label: String, state: TextFieldState) {
    val colors = MillenniumTheme.colors
    Words(label, 12, weight = FontWeight.Bold)
    BasicSecureTextField(
        state,
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(colors.raised).padding(12.dp),
        textStyle = TextStyle(color = colors.text, fontSize = 16.sp),
        cursorBrush = SolidColor(colors.accent),
    )
}

@Composable
private fun Action(label: String, enabled: Boolean, onClick: () -> Unit) {
    val colors = MillenniumTheme.colors
    Box(
        Modifier.clip(CircleShape).background(if (enabled) colors.text else colors.raised)
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 18.dp, vertical = 10.dp),
    ) {
        Words(label, 13, weight = FontWeight.Bold, color = if (enabled) colors.background else colors.muted)
    }
}
