package org.spotube.spotube.core.server

import kotlin.concurrent.Volatile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The port the playback proxy really got. It differs from the one in the settings when that one was
 * taken, and track addresses built with the wrong port never play.
 */
object ActiveProxyPort {
    private val port = MutableStateFlow<Int?>(null)

    /** Set when the app is going to run a proxy, so early callers know to wait for it. */
    @Volatile
    var expected = false

    var value: Int?
        get() = port.value
        set(new) {
            port.value = new
        }

    /**
     * The port, waiting for the proxy to start if need be: the saved queue is rebuilt before it has.
     * Null if there is no proxy, or it doesn't come up.
     */
    suspend fun await(): Int? =
        port.value ?: if (expected) withTimeoutOrNull(START_MILLIS) { port.filterNotNull().first() } else null

    private const val START_MILLIS = 5_000L
}
