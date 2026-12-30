package org.spotube.spotube.spottyfly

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

/**
 * Pulling the library down asks the sources again, then [reload]s the list. Without this the pull only
 * reloads the copy kept on the phone, which is read from the sources every few hours.
 */
@Composable
internal fun rememberSpottyFlyReread(reload: () -> Unit): () -> Unit {
    val collection: SpottyFlyCollection = koinInject()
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
