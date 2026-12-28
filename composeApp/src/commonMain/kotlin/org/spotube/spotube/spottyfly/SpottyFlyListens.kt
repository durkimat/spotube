package org.spotube.spotube.spottyfly

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path
import okio.SYSTEM
import org.spotube.plugin_interfaces.plugin_apis.scrobble.ScrobbleTrack
import co.touchlab.kermit.Logger
import org.spotube.spotube.core.network.connectivity.NetworkStatus
import org.spotube.spotube.core.zipline.PluginService

/**
 * Listens waiting to reach the scrobbling service. Each one is written down before it is sent and
 * struck off once the service takes it, so none is lost with no connection or a closed app.
 */
class SpottyFlyListens(
    private val file: Path,
    private val online: () -> Boolean,
    private val status: StateFlow<NetworkStatus>,
    private val plugin: StateFlow<PluginService?>,
    private val scope: CoroutineScope,
    private val retryEvery: Duration = 10.minutes,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
) {
    private val logger = Logger.withTag("Scrobble")

    @Serializable
    private data class Unsent(val pluginId: String, val track: ScrobbleTrack, val refusals: Int = 0)

    private val json = Json { ignoreUnknownKeys = true }
    private val held = Mutex()
    private val sending = Mutex()
    private var listens: List<Unsent>? = null

    suspend fun waiting(): Int = held.withLock { load().size }

    fun start() {
        // Back online, offline mode switched off, or the plugin ready.
        scope.launch {
            combine(status, plugin) { now, service -> now to service?.pluginId }
                .distinctUntilChanged()
                .collect { flush() }
        }
        // A weak signal, or the service being down, changes nothing the app can see.
        scope.launch {
            while (true) {
                delay(retryEvery)
                flush()
            }
        }
    }

    suspend fun add(pluginId: String, track: ScrobbleTrack) {
        held.withLock { store((load() + Unsent(pluginId, track)).takeLast(MOST)) }
        flush()
    }

    /** Sends what it can, oldest first. */
    suspend fun flush() = sending.withLock {
        if (!online()) return@withLock
        val service = plugin.value ?: return@withLock
        val refused = mutableListOf<Unsent>()
        var inARow = 0
        var sent = 0
        for (one in held.withLock { load() }.filter { it.pluginId == service.pluginId }) {
            if (!online() || inARow >= GIVE_UP_AFTER) break
            try {
                withTimeout(SEND_TIMEOUT) { service.use { scrobbleAPI.scrobble(one.track) } }
                held.withLock { store(load() - one) }
                inARow = 0
                sent++
                logger.d { "Scrobbled \"${one.track.trackName}\" by ${one.track.artistName} via ${service.pluginId}" }
            } catch (e: CancellationException) {
                // A send that timed out counts as a failure; anything else is the app stopping.
                if (e !is kotlinx.coroutines.TimeoutCancellationException) throw e
                inARow++
            } catch (e: Exception) {
                inARow++
                refused += one
                logger.w(e) { "Couldn't send \"${one.track.trackName}\"; kept to try again" }
            }
        }
        // Refused while others were taken: the fault is in that listen, which mustn't stay for ever.
        if (sent > 0 && refused.isNotEmpty()) held.withLock {
            store(load().mapNotNull {
                if (it !in refused) it
                else it.copy(refusals = it.refusals + 1).takeIf { next -> next.refusals < MOST_REFUSALS }
            })
        }
    }

    private fun load(): List<Unsent> = listens ?: runCatching {
        if (!fileSystem.exists(file)) emptyList()
        else json.decodeFromString<List<Unsent>>(fileSystem.read(file) { readUtf8() })
    }.getOrElse { emptyList() }.also { listens = it }

    private fun store(next: List<Unsent>) {
        listens = next
        runCatching {
            file.parent?.let(fileSystem::createDirectories)
            val half = file.parent!! / "${file.name}.new"
            fileSystem.write(half) { writeUtf8(json.encodeToString<List<Unsent>>(next)) }
            fileSystem.atomicMove(half, file)
        }.onFailure { logger.w(it) { "Couldn't save the listens waiting to be sent" } }
    }

    private companion object {
        const val MOST = 2_000
        const val MOST_REFUSALS = 5
        const val GIVE_UP_AFTER = 3
        val SEND_TIMEOUT = 30.seconds
    }
}
