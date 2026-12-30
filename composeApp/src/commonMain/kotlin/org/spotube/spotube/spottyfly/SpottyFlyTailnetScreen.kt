/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.spotube.modules.settings.components.SettingCardItem
import org.spotube.spotube.modules.plugin.TAILSCALE_PLUGIN
import org.spotube.spotube.modules.settings.components.SwitchSettingCard
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.composeunstyled.Text
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.millennium.composables.MillenniumButton
import org.spotube.millennium.composables.MillenniumButtonStyle
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.plugin_interfaces.plugin_apis.metadata.album.MetadataAlbum
import org.spotube.spotube.core.ui.theming.AppTheme
import org.spotube.spotube.modules.plugin.components.PluginCallout
import org.spotube.spotube.modules.plugin.components.PluginPanel
import spotube.composeapp.generated.resources.*
import org.spotube.spotube.openUrlInBrowser

/** Joining the listener's Tailscale network, on its page among the plugins. So far it carries HolyArrs. */
@Composable
internal fun SpottyFlyTailnetFields(
    holyArrs: SpottyFlyHolyArrs = koinInject(),
    tailnet: SpottyFlyTailnet = koinInject(),
) {
    if (!tailnet.offered) return
    val joined by tailnet.joined.collectAsState()
    val reachable by holyArrs.reachable.collectAsState()
    val over by holyArrs.overTailscale.collectAsState()
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<TailnetCheck?>(null) }
    // Held only until it has been used.
    var key by remember { mutableStateOf("") }
    var how by remember { mutableStateOf(false) }

    when (result) {
        TailnetCheck.ApiKey -> PluginCallout(stringResource(Res.string.spottyfly_tailnet_api_key), isWarning = true)
        TailnetCheck.Failed -> PluginCallout(stringResource(Res.string.spottyfly_tailnet_failed), isWarning = true)
        else -> if (joined) PluginCallout(stringResource(
            when {
                !reachable -> Res.string.spottyfly_tailnet_joined
                over -> Res.string.spottyfly_tailnet_over
                else -> Res.string.spottyfly_tailnet_direct
            }
        ))
    }
    PluginPanel {
        if (!joined) SpottyFlyEntry(
            title = stringResource(Res.string.spottyfly_tailnet_key),
            help = stringResource(Res.string.spottyfly_tailnet_key_help),
            value = key,
            onChange = {
                key = it
                result = null
            },
            placeholder = "tskey-auth-…",
            secret = true,
        )
        MillenniumButton(
            onClick = {
                busy = true
                result = null
                scope.launch {
                    try {
                        if (joined) tailnet.leave() else {
                            result = tailnet.join(key)
                            if (result == TailnetCheck.Joined) key = ""
                        }
                        holyArrs.nudge()
                    } finally {
                        busy = false
                    }
                }
            },
            enabled = !busy && (joined || key.isNotBlank()),
            loading = busy,
            style = if (joined) MillenniumButtonStyle.Secondary else MillenniumButtonStyle.Primary,
            modifier = Modifier.fillMaxWidth().padding(14.dp),
        ) {
            Text(stringResource(if (joined) Res.string.spottyfly_tailnet_leave else Res.string.spottyfly_tailnet_join))
        }
    }
    if (!joined) MillenniumButton(
        onClick = { how = true },
        style = MillenniumButtonStyle.Secondary,
        modifier = Modifier.fillMaxWidth(),
    ) { Text(stringResource(Res.string.spottyfly_tailnet_how)) }
    if (how) SpottyFlySheet(stringResource(Res.string.spottyfly_tailnet_how), { how = false }) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Steps(
                stringResource(Res.string.spottyfly_tailnet_how_title),
                listOf(
                    stringResource(Res.string.spottyfly_tailnet_how_1),
                    stringResource(Res.string.spottyfly_tailnet_how_2),
                    stringResource(Res.string.spottyfly_tailnet_how_3),
                    stringResource(Res.string.spottyfly_tailnet_how_4),
                ),
                stringResource(Res.string.spottyfly_tailnet_how_note),
            )
            MillenniumButton(
                onClick = { openUrlInBrowser(TAILSCALE_KEYS_PAGE) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(Res.string.spottyfly_tailnet_how_open)) }
        }
    }
}

private const val TAILSCALE_KEYS_PAGE = "https://login.tailscale.com/admin/settings/keys"

/** Reaching home from outside it, listed on the Plugins page beside the kinds of source. */
@Composable
internal fun SpottyFlyAwaySources(
    open: Boolean,
    onToggle: () -> Unit,
    onSetUp: () -> Unit,
    tailnet: SpottyFlyTailnet = koinInject(),
) {
    val joined by tailnet.joined.collectAsState()
    Column {
        SpottyFlyFoldHeader(
            title = stringResource(Res.string.spottyfly_away_title),
            summary = if (open) null else if (joined) TAILSCALE_PLUGIN.name else stringResource(Res.string.spottyfly_away_off),
            open = open,
            onToggle = onToggle,
        )
        if (!open) return@Column
        Text(
            stringResource(Res.string.spottyfly_away_help),
            Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            style = AppTheme.typography.bodySmall,
            color = AppTheme.colors.onSurfaceVariant,
        )
        SettingCardItem(
            title = TAILSCALE_PLUGIN.name,
            subtitle = stringResource(if (joined) Res.string.spottyfly_away_joined else Res.string.spottyfly_rec_set_up),
            onClick = onSetUp,
        )
    }
}
