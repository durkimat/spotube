/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.spotube.spotube.core.navigation.NavigationCommands
import org.spotube.spotube.core.navigation.Routes
import org.spotube.spotube.modules.plugin.MetadataAuthViewModel
import org.spotube.spotube.modules.plugin.PluginManager
import compose.icons.FeatherIcons
import compose.icons.feathericons.LogIn
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.spotube.core.network.connectivity.NetworkMonitor
import org.spotube.spotube.core.network.connectivity.NetworkStatus
import spotube.composeapp.generated.resources.*

@Composable
internal fun spottyFlyOffline(): Boolean {
    val status by koinInject<NetworkMonitor>().status.collectAsState()
    return status != NetworkStatus.Online
}

/**
 * Says what happened in plain words. Where the music service only needs signing in to, or there isn't one, it says
 * that and offers to, instead of showing the service's refusal. Otherwise, with a connection, a little of the original message is kept
 * underneath so that a fault can still be reported.
 */
@Composable
internal fun SpottyFlyError(message: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val offline = spottyFlyOffline()
    val service by koinInject<PluginManager>().selectedMetadataPlugin.collectAsState()
    val auth: MetadataAuthViewModel = koinViewModel()
    val account by auth.uiState.collectAsState()
    if (!offline && (service == null || account.loginRequired)) {
        val navigation: NavigationCommands = koinInject()
        Column(modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (service == null) {
                Words(stringResource(Res.string.spottyfly_no_plugin), 16, lines = 4)
                SpottyFlyAction(stringResource(Res.string.spottyfly_add_plugins), SpottyFlyIcons.Add) {
                    navigation.navigateTo(Routes.Plugins)
                }
            } else {
                val name = account.pluginName.orEmpty()
                Words(stringResource(Res.string.spottyfly_sign_in_needed, name), 16, lines = 4)
                SpottyFlyAction(stringResource(Res.string.spottyfly_sign_in_to, name), FeatherIcons.LogIn, onClick = auth::login)
            }
        }
        return
    }
    Column(modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Words(
            stringResource(if (offline) Res.string.spottyfly_needs_connection else Res.string.spottyfly_load_failed),
            16, lines = 4,
        )
        if (!offline) Words(message, 12, color = MillenniumTheme.colors.muted, lines = 3)
        FilterChip(stringResource(Res.string.spottyfly_retry), false, onRetry)
    }
}
