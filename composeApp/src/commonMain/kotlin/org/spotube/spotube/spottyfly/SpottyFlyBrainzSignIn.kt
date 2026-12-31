/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import com.composeunstyled.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.millennium.composables.MillenniumButton
import org.spotube.millennium.composables.MillenniumButtonStyle
import org.spotube.spotube.core.db.Database
import org.spotube.spotube.core.ui.component.AdaptiveDialogBottomSheet
import org.spotube.spotube.core.ui.theming.AppTheme
import org.spotube.spotube.modules.plugin.PluginManager
import org.spotube.spotube.modules.plugin.PluginManagerStates
import org.spotube.spotube.modules.plugin.components.PluginCallout
import org.spotube.spotube.modules.plugin.components.PluginDialogActions
import org.spotube.spotube.modules.plugin.components.PluginDialogBody
import org.spotube.spotube.modules.plugin.components.PluginDialogTitle
import org.spotube.spotube.modules.plugin.components.PluginPanel
import spotube.composeapp.generated.resources.*

private const val TOKEN_PAGE = "https://listenbrainz.org/settings/"

internal enum class BrainzSignIn { ASKING, CHECKING, REFUSED, UNREACHABLE }

/** ListenBrainz turning a token down says so; anything else is not having reached it. */
internal fun brainzFailure(message: String?): BrainzSignIn =
    if (message?.contains("token", ignoreCase = true) == true) BrainzSignIn.REFUSED else BrainzSignIn.UNREACHABLE

/**
 * Signing in to ListenBrainz on our own panel rather than the plugin's web page. The token is left for
 * the plugin, which checks it and keeps it, and is taken away again whatever happens.
 */
internal class SpottyFlyBrainzSignIn(
    private val plugins: PluginManager,
    private val services: SpottyFlyBackupServices,
    private val database: Database,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow<BrainzSignIn?>(null)
    /** Null while the panel is closed. */
    val state: StateFlow<BrainzSignIn?> = _state.asStateFlow()

    fun open() {
        _state.value = BrainzSignIn.ASKING
    }

    fun close() {
        _state.value = null
    }

    fun edited() {
        if (_state.value != null && _state.value != BrainzSignIn.CHECKING) _state.value = BrainzSignIn.ASKING
    }

    fun signIn(token: String) {
        if (token.isBlank() || _state.value == BrainzSignIn.CHECKING) return
        _state.value = BrainzSignIn.CHECKING
        scope.launch {
            val key = stringPreferencesKey("$BRAINZ_ID:lb_pending")
            val failure = try {
                val installed = plugins.state.value as? PluginManagerStates.Data
                val entry = installed?.plugins?.firstOrNull { it.id == BRAINZ_ID }
                val selected = installed?.selectedPlugins?.values?.any { it.id == BRAINZ_ID } == true
                // The same running copy the rest of the app is listening to.
                val service = plugins.ziplineServices.value?.values?.firstOrNull { selected && it?.pluginId == BRAINZ_ID }
                    ?: entry?.let { services.one(it) }
                    ?: error("The plugin isn't installed")
                database.pluginsDataStore.edit { it[key] = token.trim() }
                plugins.withScope { service.use { coreAPI.login() } }
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Only the kind of failure: nothing here may put the token in a log.
                Logger.withTag("SpottyFly").w { "ListenBrainz sign-in failed: ${brainzFailure(e.message)}" }
                brainzFailure(e.message)
            } finally {
                withContext(NonCancellable) { database.pluginsDataStore.edit { it.remove(key) } }
            }
            // Closed by the listener meanwhile, it stays closed.
            if (_state.value != null) _state.value = failure
        }
    }
}

@Composable
internal fun SpottyFlyBrainzSignInSheet(signIn: SpottyFlyBrainzSignIn = koinInject()) {
    val state by signIn.state.collectAsState()
    val now = state ?: return
    var token by remember { mutableStateOf("") }
    val web = LocalUriHandler.current
    val title = stringResource(Res.string.spottyfly_brainz_title)
    AdaptiveDialogBottomSheet(
        onDismiss = signIn::close,
        title = { PluginDialogTitle(title) },
        dialogTitle = title,
        actions = { PluginDialogActions(secondaryLabel = stringResource(Res.string.common_close), onSecondary = signIn::close) },
    ) {
        PluginDialogBody {
            when (now) {
                BrainzSignIn.REFUSED -> PluginCallout(stringResource(Res.string.spottyfly_brainz_refused), isWarning = true)
                BrainzSignIn.UNREACHABLE -> PluginCallout(stringResource(Res.string.spottyfly_brainz_unreachable), isWarning = true)
                else -> Unit
            }
            PluginPanel {
                SpottyFlyEntry(
                    title = stringResource(Res.string.spottyfly_brainz_token),
                    value = token,
                    onChange = {
                        token = it
                        signIn.edited()
                    },
                    secret = true,
                )
                MillenniumButton(
                    onClick = { signIn.signIn(token) },
                    enabled = token.isNotBlank() && now != BrainzSignIn.CHECKING,
                    loading = now == BrainzSignIn.CHECKING,
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                ) { Text(stringResource(Res.string.spottyfly_holyarrs_connect)) }
            }
            PluginPanel {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Steps(
                        stringResource(Res.string.spottyfly_brainz_help),
                        listOf(
                            stringResource(Res.string.spottyfly_brainz_help_1),
                            stringResource(Res.string.spottyfly_brainz_help_2),
                            stringResource(Res.string.spottyfly_brainz_help_3),
                        ),
                        stringResource(Res.string.spottyfly_brainz_help_note),
                    )
                }
            }
            MillenniumButton(
                onClick = { web.openUri(TOKEN_PAGE) },
                style = MillenniumButtonStyle.Secondary,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(Res.string.spottyfly_brainz_open)) }
        }
    }
}
