/*
 * Copyright (C) 2026 Kingkor Roy Tirtho and Spotube Contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package org.spotube.spotube.core.offline

import okio.IOException
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.currentCoroutineContext
import kotlin.coroutines.ContinuationInterceptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import okio.ByteString.Companion.encodeUtf8
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.SYSTEM
import okio.buffer
import okio.use
import org.spotube.spotube.core.network.connectivity.NetworkMonitor
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Keeps the last successful answer to library, playlist and album requests on disk, so that what
 * the listener has browsed (and may have downloaded) can still be opened without a connection.
 *
 * The network is always preferred. The saved copy is used when the device is offline, the request
 * fails, or it takes longer than [slowAfter] on a weak signal.
 */
class OfflineSnapshots(
    private val directory: Path,
    private val networkMonitor: NetworkMonitor,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
    private val slowAfter: Duration = 4.seconds
) {
    /** SpottyFly: a slow request is left to finish here, so the saved copy still gets renewed. */
    private val renewing = CoroutineScope(SupervisorJob())
    private val logger = Logger.withTag("OfflineSnapshots")
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()

    suspend fun <T : Any> fetch(
        pluginId: String,
        key: String,
        serializer: KSerializer<T>,
        load: suspend () -> T
    ): T {
        val file = pluginDirectory(pluginId) / "${key.encodeUtf8().sha256().hex()}.json"
        val saved = read(file, serializer)
            ?: run {
                // SpottyFly: offline mode must not reach the network, and fails like no signal.
                if (!networkMonitor.isOnline) throw IOException("No connection")
                return load().also { write(file, serializer, it) }
            }

        if (!networkMonitor.isOnline) {
            logger.i { "Offline, using the saved copy of $key" }
            return saved
        }
        // Only the request is timed, not the saving of its answer.
        val loaded = CompletableDeferred<Result<T>>()
        val asked = renewing.launch(currentCoroutineContext()[ContinuationInterceptor] ?: Dispatchers.Default) {
            val result = runCatching { load() }
                .onFailure { logger.w(it) { "Request failed for $key" } }
            loaded.complete(result)
            result.onSuccess { write(file, serializer, it) }
        }
        val answer = withTimeoutOrNull(slowAfter) { loaded.await() }
        if (answer == null) logger.i { "Too slow, using the saved copy of $key" } else asked.join()
        return answer?.getOrNull() ?: saved
    }

    /** Forgets everything saved for [pluginId], e.g. when its account signs out. */
    suspend fun clear(pluginId: String) {
        // Nothing still on its way may put a copy back.
        renewing.coroutineContext.cancelChildren()
        remove(pluginId)
    }

    private suspend fun remove(pluginId: String) = locked {
        runCatching { fileSystem.deleteRecursively(pluginDirectory(pluginId)) }
            .onFailure { logger.w(it) { "Couldn't clear saved copies for $pluginId" } }
        Unit
    }

    private fun pluginDirectory(pluginId: String): Path =
        directory / pluginId.encodeUtf8().sha256().hex().take(16)

    private suspend fun <T> read(file: Path, serializer: KSerializer<T>): T? = locked {
        runCatching {
            if (!fileSystem.exists(file)) null
            else json.decodeFromString(serializer, fileSystem.source(file).buffer().use { it.readUtf8() })
        }.getOrElse {
            logger.w(it) { "Ignoring an unreadable saved copy" }
            null
        }
    }

    private suspend fun <T> write(file: Path, serializer: KSerializer<T>, value: T) = locked {
        runCatching {
            file.parent?.let { fileSystem.createDirectories(it) }
            val staged = "$file.tmp".toPath()
            fileSystem.sink(staged).buffer().use { it.writeUtf8(json.encodeToString(serializer, value)) }
            fileSystem.atomicMove(staged, file)
        }.onFailure { logger.w(it) { "Couldn't save a copy for offline use" } }
        Unit
    }

    private suspend fun <T> locked(block: () -> T): T =
        withContext(Dispatchers.IO) { mutex.withLock { block() } }
}
