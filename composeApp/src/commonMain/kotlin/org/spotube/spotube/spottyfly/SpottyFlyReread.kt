package org.spotube.spotube.spottyfly

import org.jetbrains.compose.resources.stringResource
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import org.spotube.spotube.core.i18n.getString
import org.spotube.spotube.core.network.connectivity.NetworkMonitor
import org.spotube.spotube.core.network.connectivity.NetworkStatus
import org.spotube.spotube.modules.shell.LocalAppSnackbarHostState
import org.spotube.spotube.spottyfly.library.SpottyFlyCollection
import spotube.composeapp.generated.resources.*

/** How the page around asks the services again and reloads itself, for its own "Sync now". */
val LocalSpottyFlyReload = androidx.compose.runtime.compositionLocalOf<(() -> Unit)?> { null }

/**
 * Pulling the library down asks the sources again, then [reload]s the list. Without this the pull only
 * reloads the copy kept on the phone, which is read from the sources every few hours.
 */
@Composable
internal fun rememberSpottyFlyReread(reload: () -> Unit): () -> Unit {
    val collection: SpottyFlyCollection = koinInject()
    val sync: SpottyFlySync = koinInject()
    val network: NetworkMonitor = koinInject()
    val messages = LocalAppSnackbarHostState.current
    val scope = rememberCoroutineScope()
    val after by rememberUpdatedState(reload)
    var running by remember { mutableStateOf(false) }
    return {
        if (!running) {
            running = true
            scope.launch {
                try {
                    if (network.status.value != NetworkStatus.Online) {
                        messages?.showSnackbar(getString(Res.string.spottyfly_reread_no_connection))
                    } else {
                        val checking = launch { messages?.showSnackbar(getString(Res.string.spottyfly_rereading)) }
                        sync.syncAll()
                        collection.sync(force = true)
                        checking.cancel()
                        after()
                        if (collection.status.value.sources.values.any { it.failed }) {
                            messages?.showSnackbar(getString(Res.string.spottyfly_reread_failed))
                        }
                    }
                } finally {
                    running = false
                }
            }
        }
    }
}

/**
 * Pull to refresh for a page that reads from a service: [reload] reads it again. With no connection
 * it says so and leaves what is shown alone. Only in SpottyFly's own look.
 */
@Composable
internal fun SpottyFlyPagePull(
    reload: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    /** Whether the page's top bar lies over the list, so the hint must show below it. */
    underBar: Boolean = false,
    content: @Composable () -> Unit,
) {
    val network: NetworkMonitor = koinInject()
    val messages = LocalAppSnackbarHostState.current
    val scope = rememberCoroutineScope()
    val offline = stringResource(Res.string.spottyfly_reread_no_connection)
    val top = if (!underBar) 0.dp else WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 56.dp
    SpottyFlyPullToRefresh(
        {
            if (network.status.value != NetworkStatus.Online) scope.launch { messages?.showSnackbar(offline) }
            else reload()
        },
        modifier, top, enabled && LocalSpottyFly.current != null, content,
    )
}
