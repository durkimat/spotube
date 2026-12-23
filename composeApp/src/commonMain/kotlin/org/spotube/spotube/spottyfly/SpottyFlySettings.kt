/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import org.koin.compose.koinInject
import org.spotube.spotube.modules.settings.components.SwitchSettingCard
import org.spotube.spotube.modules.settings.sections.settingsSectionCard

/** The way back once the standard interface is in use. */
internal fun LazyListScope.spottyFlySettingsSection() {
    settingsSectionCard(
        items = listOf {
            val prefs: SpottyFlyPrefs = koinInject()
            val enabled by prefs.enabled.collectAsState()
            SwitchSettingCard(
                title = "SpottyFly interface",
                subtitle = "Turn off to use the standard Spotube layout",
                checked = enabled,
                onCheckedChange = prefs::setEnabled,
            )
        }
    )
}
