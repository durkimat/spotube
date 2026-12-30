/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.spotube.openUrlInBrowser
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

/** Where HolyArrs is and the key to it, for its page among the plugins. */
@Composable
internal fun SpottyFlyHolyArrsFields(holyArrs: SpottyFlyHolyArrs = koinInject()) {
    val account by holyArrs.account.collectAsState()
    val reachable by holyArrs.reachable.collectAsState()
    val scope = rememberCoroutineScope()
    var server by remember { mutableStateOf(account.server) }
    var key by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<HolyCheck?>(null) }
    var help by remember { mutableStateOf(false) }
    // Left empty, the key already saved is the one used.
    val usedKey = key.ifBlank { account.apiKey }
    val changed = key.isNotBlank() || server != account.server

    val said = result?.let { checkText(it) } ?: when {
        !account.ready || changed -> null
        reachable -> stringResource(Res.string.spottyfly_holyarrs_ok)
        else -> stringResource(Res.string.spottyfly_holyarrs_away)
    }
    if (said != null) PluginCallout(said, isWarning = result == HolyCheck.Refused || result == HolyCheck.CannotSave)

    PluginPanel {
        SpottyFlyEntry(
            title = stringResource(Res.string.spottyfly_holyarrs_address),
            help = stringResource(Res.string.spottyfly_holyarrs_address_help),
            value = server,
            onChange = {
                server = it
                result = null
            },
            placeholder = "192.168.1.10:6262",
        )
        SpottyFlyEntry(
            title = stringResource(Res.string.spottyfly_holyarrs_key),
            help = stringResource(
                when {
                    key.isNotBlank() -> Res.string.spottyfly_holyarrs_key_entered
                    account.apiKey.isNotBlank() -> Res.string.spottyfly_holyarrs_key_saved
                    else -> Res.string.spottyfly_holyarrs_key_help
                }
            ),
            value = key,
            onChange = {
                key = it
                result = null
            },
            secret = true,
        )
        MillenniumButton(
            onClick = {
                testing = true
                result = null
                scope.launch {
                    try {
                        result = holyArrs.connect(server, usedKey)
                        if (result != HolyCheck.Refused) {
                            key = ""
                            server = holyArrs.account.value.server
                        }
                    } finally {
                        testing = false
                    }
                }
            },
            enabled = !testing && server.isNotBlank() && usedKey.isNotBlank(),
            loading = testing,
            style = if (account.ready && !changed) MillenniumButtonStyle.Secondary else MillenniumButtonStyle.Primary,
            modifier = Modifier.fillMaxWidth().padding(14.dp),
        ) {
            Text(stringResource(
                if (account.ready && !changed) Res.string.spottyfly_holyarrs_test else Res.string.spottyfly_holyarrs_connect,
            ))
        }
    }

    SpottyFlyTailnetFields(holyArrs)

    if (account.ready) {
        val prefs: SpottyFlyPrefs = koinInject()
        val upgrades by prefs.holyUpgrades.collectAsState()
        PluginPanel {
            SwitchSettingCard(
                title = stringResource(Res.string.spottyfly_holy_upgrades),
                subtitle = stringResource(Res.string.spottyfly_holy_upgrades_help),
                checked = upgrades,
                onCheckedChange = prefs::setHolyUpgrades,
            )
        }
    }

    MillenniumButton(
        onClick = { help = !help },
        style = MillenniumButtonStyle.Secondary,
        modifier = Modifier.fillMaxWidth(),
    ) { Text(stringResource(if (help) Res.string.spottyfly_holyarrs_help_hide else Res.string.spottyfly_holyarrs_help)) }
    if (help) PluginPanel {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Steps(
                stringResource(Res.string.spottyfly_holyarrs_help_quick),
                listOf(
                    stringResource(Res.string.spottyfly_holyarrs_help_quick_1),
                    stringResource(Res.string.spottyfly_holyarrs_help_quick_2),
                    stringResource(Res.string.spottyfly_holyarrs_help_quick_3),
                    stringResource(Res.string.spottyfly_holyarrs_help_quick_4),
                ),
                stringResource(Res.string.spottyfly_holyarrs_help_quick_note),
            )
            Steps(
                stringResource(Res.string.spottyfly_holyarrs_help_safe),
                listOf(
                    stringResource(Res.string.spottyfly_holyarrs_help_safe_1),
                    stringResource(Res.string.spottyfly_holyarrs_help_safe_2),
                    stringResource(Res.string.spottyfly_holyarrs_help_safe_3),
                    stringResource(Res.string.spottyfly_holyarrs_help_safe_4),
                    stringResource(Res.string.spottyfly_holyarrs_help_safe_5),
                ),
                stringResource(Res.string.spottyfly_holyarrs_help_safe_note),
            )
        }
    }
}

@Composable
private fun Steps(title: String, steps: List<String>, note: String) {
    Text(title, style = AppTheme.typography.titleSmall)
    steps.forEachIndexed { at, step -> Text("${at + 1}. $step", style = AppTheme.typography.bodySmall) }
    Text(note, style = AppTheme.typography.bodySmall, color = AppTheme.colors.onSurfaceVariant)
}

/** Joining the listener's Tailscale network, so that HolyArrs is reached from anywhere. */
@Composable
private fun SpottyFlyTailnetFields(holyArrs: SpottyFlyHolyArrs, tailnet: SpottyFlyTailnet = koinInject()) {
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

private const val SHOWN = 100

/** Requests in the order they are shown: those needing the listener first, and those that have come last. */
internal fun spottyFlyRequested(wishes: List<HolyWish>): List<HolyWish> = wishes
    .sortedBy { listOf(HolyStage.Unmatched, HolyStage.Waiting, HolyStage.Queued, HolyStage.Arrived).indexOf(it.stage) }
    .take(SHOWN)

/** The album in the HolyArrs library that a request that has arrived asked for, or null if none surely is. */
internal fun spottyFlyArrivedAlbum(wish: HolyWish, albums: List<MetadataAlbum.Detailed>): MetadataAlbum.Detailed? {
    val theirs = albums.filter { album -> album.artists.any { holyArtist(it.name) == holyArtist(wish.artist) } }
    return theirs.firstOrNull { holyPlain(it.title) == holyPlain(wish.album) }
        ?: theirs.firstOrNull { sameAlbum(it.title, wish.album) }
}

/** What can be done about one request. */
@Composable
internal fun SpottyFlyRequestSheet(wish: HolyWish, close: () -> Unit, holyArrs: SpottyFlyHolyArrs = koinInject()) {
    val scope = rememberCoroutineScope()
    SpottyFlySheet(wish.album, close) {
        Words(wish.artist + " • " + requestText(wish), 13, color = MillenniumTheme.colors.muted, lines = 3)
        if (wish.stage != HolyStage.Arrived) DeviceRow(stringResource(Res.string.spottyfly_holyarrs_again), null) {
            scope.launch {
                holyArrs.again(wish.id)
                close()
            }
        }
        DeviceRow(
            stringResource(Res.string.spottyfly_holyarrs_forget),
            stringResource(Res.string.spottyfly_holyarrs_forget_about).takeIf { wish.stage == HolyStage.Waiting },
        ) {
            scope.launch {
                holyArrs.forget(wish.id)
                close()
            }
        }
    }
}

@Composable
internal fun requestText(wish: HolyWish): String = when (wish.stage) {
    HolyStage.Arrived -> stringResource(Res.string.spottyfly_holyarrs_arrived)
    HolyStage.Waiting ->
        if (wish.held > 0) stringResource(Res.string.spottyfly_holyarrs_partly, wish.held, wish.total)
        else stringResource(Res.string.spottyfly_holyarrs_waiting)
    HolyStage.Queued -> stringResource(
        if (wish.snag == HolySnag.Limit) Res.string.spottyfly_holyarrs_limit else Res.string.spottyfly_holyarrs_queued,
    )
    HolyStage.Unmatched -> stringResource(
        when (wish.snag) {
            HolySnag.NoArtist -> Res.string.spottyfly_holyarrs_no_artist
            HolySnag.NoSong -> Res.string.spottyfly_holyarrs_no_song
            HolySnag.LeftOut -> Res.string.spottyfly_holyarrs_left_out
            HolySnag.Refused -> Res.string.spottyfly_holyarrs_refused_ask
            else -> Res.string.spottyfly_holyarrs_no_album
        },
    )
}

@Composable
private fun checkText(result: HolyCheck): String = stringResource(
    when (result) {
        HolyCheck.Ok -> Res.string.spottyfly_holyarrs_ok
        HolyCheck.Refused -> Res.string.spottyfly_holyarrs_refused
        HolyCheck.Unreachable -> Res.string.spottyfly_holyarrs_unreachable
        HolyCheck.CannotAsk -> Res.string.spottyfly_holyarrs_cannot_ask
        HolyCheck.CannotSave -> Res.string.spottyfly_holyarrs_cannot_save
        HolyCheck.NeedsApproval -> Res.string.spottyfly_holyarrs_needs_approval
    },
)
