/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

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
}
