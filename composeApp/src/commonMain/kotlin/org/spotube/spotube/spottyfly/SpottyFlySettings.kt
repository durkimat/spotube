/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.spotube.modules.settings.components.TextInputSettingCard
import org.spotube.spotube.core.ui.theming.AppTheme
import com.composeunstyled.Text
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.spotube.spotube.modules.plugin.PluginAbility
import org.spotube.spotube.modules.plugin.PluginManager
import org.spotube.spotube.modules.plugin.PluginManagerStates
import org.jetbrains.compose.resources.stringResource
import spotube.composeapp.generated.resources.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import org.koin.compose.koinInject
import org.spotube.spotube.modules.settings.components.SwitchSettingCard
import org.spotube.spotube.modules.settings.sections.settingsSectionCard

/** The way back once the standard interface is in use. */
internal fun LazyListScope.spottyFlySettingsSection() {
    settingsSectionCard(
        items = listOf({
            val prefs: SpottyFlyPrefs = koinInject()
            val enabled by prefs.enabled.collectAsState()
            SwitchSettingCard(
                title = stringResource(Res.string.spottyfly_setting_title),
                subtitle = stringResource(Res.string.spottyfly_setting_subtitle),
                checked = enabled,
                onCheckedChange = prefs::setEnabled,
            )
        }, {
            val prefs: SpottyFlyPrefs = koinInject()
            val mobile by prefs.mobileDownloads.collectAsState()
            SwitchSettingCard(
                title = stringResource(Res.string.spottyfly_mobile_title),
                subtitle = stringResource(Res.string.spottyfly_mobile_subtitle),
                checked = mobile,
                onCheckedChange = prefs::setMobileDownloads,
            )
        })
    )
    settingsSectionCard(items = listOf({ BackupSources() }))
    settingsSectionCard(
        items = listOf({ SpottyFlyUpdateStatus() })
    )
    settingsSectionCard(
        items = listOf({
            val prefs: SpottyFlyPrefs = koinInject()
            val server by prefs.musicAssistant.collectAsState()
            TextInputSettingCard(
                title = stringResource(Res.string.spottyfly_assistant_address),
                subtitle = server.first.ifBlank { stringResource(Res.string.spottyfly_assistant_address_help) },
                value = server.first,
                onValueSaved = { prefs.setMusicAssistant(it, prefs.musicAssistant.value.second) },
                placeholder = "192.168.1.10",
            )
        }, {
            val prefs: SpottyFlyPrefs = koinInject()
            val server by prefs.musicAssistant.collectAsState()
            TextInputSettingCard(
                title = stringResource(Res.string.spottyfly_assistant_token),
                subtitle = stringResource(
                    if (server.second.isBlank()) Res.string.spottyfly_assistant_token_help
                    else Res.string.spottyfly_assistant_token_saved
                ),
                value = server.second,
                onValueSaved = { prefs.setMusicAssistant(prefs.musicAssistant.value.first, it) },
            )
        })
    )
}

/** Which other audio plugins to try, in the order they were switched on. */
@Composable
private fun BackupSources() {
    val prefs: SpottyFlyPrefs = koinInject()
    val plugins: PluginManager = koinInject()
    val installed by plugins.audioPlugins.collectAsState()
    val state by plugins.state.collectAsState()
    val chosen by prefs.backupSources.collectAsState()
    val main = (state as? PluginManagerStates.Data)?.selectedPlugins?.get(PluginAbility.AUDIO)
    val others = installed.filter { it.id != main?.id }
    // The order among the ones that are installed and not currently the main source.
    val order = chosen.filter { id -> others.any { it.id == id } }
    Column {
        Text(
            stringResource(Res.string.spottyfly_backup_title),
            Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp),
            style = AppTheme.typography.titleSmall,
        )
        Text(
            if (others.isEmpty()) stringResource(Res.string.spottyfly_backup_none)
            else stringResource(Res.string.spottyfly_backup_help, main?.name.orEmpty()),
            Modifier.padding(16.dp),
            style = AppTheme.typography.bodySmall,
            color = AppTheme.colors.onSurfaceVariant,
        )
        others.forEach { plugin ->
            val position = order.indexOf(plugin.id)
            SwitchSettingCard(
                title = plugin.name,
                subtitle = if (position < 0) stringResource(Res.string.spottyfly_backup_off)
                else stringResource(Res.string.spottyfly_backup_position, position + 1),
                checked = position >= 0,
                onCheckedChange = { prefs.setBackupSource(plugin.id, it) },
            )
        }
    }
}
