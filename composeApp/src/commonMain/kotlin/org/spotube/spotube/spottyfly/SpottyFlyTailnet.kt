/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import co.touchlab.kermit.Logger
import io.ktor.client.HttpClient
import io.ktor.http.Url
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What a platform can do about Tailscale. Only Android has it (`tailnet/` in the repository). */
internal interface SpottyFlyTailnetEngine {
    /** Whether this phone has joined a network before, and so can come back without a key. */
    val joined: Boolean

    /** Joins, or with an empty key comes back. Blocks until it is there; throws if it can't get there. */
    fun start(authKey: String): Link

    /** Calls [then] each time the phone moves to another network. */
    fun watch(then: () -> Unit) {}

    /** Leaves for good: what was kept is forgotten. */
    fun forget()

    interface Link {
        /** A port on this phone that is a web proxy to [target] ("host:port") and nowhere else. */
        fun proxy(target: String): Int
        fun stop()
    }
}

/** What came of an auth key. */
internal enum class TailnetCheck { Joined, ApiKey, Failed }

/**
 * Reaches the listener's own server from anywhere, as a member of their Tailscale network. It needs no
 * Tailscale app and no VPN, and carries nothing but SpottyFly's requests to that one server. It is only
 * running while the server can't be reached directly.
 */
internal class SpottyFlyTailnet(
    private val engine: SpottyFlyTailnetEngine?,
    private val proxied: (proxy: String) -> HttpClient,
) {
    private val log = Logger.withTag("SpottyFly")
    private val changing = Mutex()
    private var link: SpottyFlyTailnetEngine.Link? = null
    private var carrying: Pair<String, HttpClient>? = null

    val offered get() = engine != null

    /** Whether the last try at connecting came to nothing, for its status light. */
    var failedLast = false
        private set

    fun watch(then: () -> Unit) { engine?.watch(then) }

    private val _joined = MutableStateFlow(engine?.joined == true)
    val joined: StateFlow<Boolean> = _joined.asStateFlow()

    suspend fun join(authKey: String): TailnetCheck = changing.withLock {
        val engine = engine ?: return@withLock TailnetCheck.Failed
        val key = authKey.trim()
        // An access token would let whoever holds it run the whole network: it is not to be used here.
        if (key.startsWith("tskey-api-") || key.startsWith("tskey-client-")) return@withLock TailnetCheck.ApiKey
        close()
        engine.forget()
        link = started(engine, key)
        if (link == null) engine.forget()
        _joined.value = link != null
        if (link != null) TailnetCheck.Joined else TailnetCheck.Failed
    }

    suspend fun leave() = changing.withLock {
        close()
        engine?.forget()
        _joined.value = false
    }

    /** A client whose requests reach [server] over the network, or null if there is no way to. */
    suspend fun client(server: String): HttpClient? = changing.withLock {
        val engine = engine ?: return@withLock null
        if (!_joined.value) return@withLock null
        val target = runCatching { Url(server).let { "${it.host}:${it.port}" } }.getOrNull() ?: return@withLock null
        carrying?.takeIf { it.first == target }?.let { return@withLock it.second }
        val there = link ?: started(engine, "")?.also { link = it } ?: return@withLock null
        val port = runCatching { there.proxy(target) }.getOrNull() ?: return@withLock null
        carrying?.second?.close()
        proxied("http://127.0.0.1:$port").also { carrying = target to it }
    }

    /** Nothing needs carrying: the server can be reached without it. */
    suspend fun rest() = changing.withLock { close() }

    private suspend fun started(engine: SpottyFlyTailnetEngine, key: String) = try {
        withContext(Dispatchers.IO) { engine.start(key) }.also { failedLast = false }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        // Its words can name the key, so only the kind is noted. A missing native library is an Error.
        log.w { "Tailscale couldn't connect: ${e::class.simpleName}" }
        failedLast = true
        null
    }

    private fun close() {
        carrying?.second?.close()
        carrying = null
        link?.stop()
        link = null
    }
}
