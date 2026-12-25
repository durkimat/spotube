/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import co.touchlab.kermit.Logger
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.json.*
import okio.FileSystem
import okio.Path
import okio.SYSTEM
import okio.buffer
import okio.use

/** This build's number. Raise it for every release; the release is tagged "test-<number>". */
const val SPOTTYFLY_BUILD = 20

internal const val SPOTTYFLY_RELEASES = "https://api.github.com/repos/durkimat/spottyfly-builds/releases/latest"

sealed interface SpottyFlyUpdate {
    data object Idle : SpottyFlyUpdate
    data object Checking : SpottyFlyUpdate
    data object Current : SpottyFlyUpdate
    /** Newer, but not fetched yet, to spare mobile data. */
    data class Waiting(val build: Int) : SpottyFlyUpdate
    data class Downloading(val build: Int, val percent: Int) : SpottyFlyUpdate
    data class Ready(val build: Int, val file: Path) : SpottyFlyUpdate
    data object Failed : SpottyFlyUpdate
}

private class Release(val build: Int, val url: String, val size: Long)

/**
 * Fetches newer SpottyFly builds from the public releases. Android still asks before installing,
 * and refuses anything not signed with the same key as the app.
 */
class SpottyFlyUpdater(
    client: HttpClient,
    private val dir: Path,
    private val build: Int = SPOTTYFLY_BUILD,
    private val latest: String = SPOTTYFLY_RELEASES,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
) {
    private val client = client.config { expectSuccess = false }
    private val json = Json { ignoreUnknownKeys = true }
    private val state_ = MutableStateFlow<SpottyFlyUpdate>(SpottyFlyUpdate.Idle)
    val state: StateFlow<SpottyFlyUpdate> = state_.asStateFlow()
    private val busy = Mutex()

    suspend fun check(mayDownload: Boolean) {
        if (!busy.tryLock()) return
        try {
            state_.value = SpottyFlyUpdate.Checking
            val release = latestRelease()
            if (release == null || release.build <= build) {
                fileSystem.deleteRecursively(dir, mustExist = false)
                state_.value = SpottyFlyUpdate.Current
                return
            }
            val file = dir / "spottyfly-${release.build}.apk"
            if (fileSystem.metadataOrNull(file)?.size != release.size) {
                if (!mayDownload) {
                    state_.value = SpottyFlyUpdate.Waiting(release.build)
                    return
                }
                download(release, file)
            }
            state_.value = SpottyFlyUpdate.Ready(release.build, file)
        } catch (e: CancellationException) {
            state_.value = SpottyFlyUpdate.Idle
            throw e
        } catch (e: Exception) {
            Logger.withTag("SpottyFly").w { "Couldn't check for an update: ${e.message}" }
            state_.value = SpottyFlyUpdate.Failed
        } finally {
            busy.unlock()
        }
    }

    private suspend fun latestRelease(): Release? {
        var found: Release? = null
        get(latest, "application/vnd.github+json") { response ->
            val release = json.parseToJsonElement(response.bodyAsText()).jsonObject
            val number = release.getValue("tag_name").jsonPrimitive.content.removePrefix("test-").toIntOrNull()
            val apk = release.getValue("assets").jsonArray.map { it.jsonObject }
                .firstOrNull { it.getValue("name").jsonPrimitive.content.endsWith(".apk") }
            if (number != null && apk != null) {
                found = Release(number, apk.getValue("url").jsonPrimitive.content, apk.getValue("size").jsonPrimitive.long)
            }
        }
        return found
    }

    private suspend fun download(release: Release, file: Path) {
        fileSystem.deleteRecursively(dir, mustExist = false)
        fileSystem.createDirectories(dir)
        val part = dir / "download.part"
        state_.value = SpottyFlyUpdate.Downloading(release.build, 0)
        get(release.url, "application/octet-stream") { response ->
            val channel = response.bodyAsChannel()
            val chunk = ByteArray(64 * 1024)
            var total = 0L
            fileSystem.sink(part).buffer().use { sink ->
                while (true) {
                    val read = channel.readAvailable(chunk, 0, chunk.size)
                    if (read < 0) break
                    sink.write(chunk, 0, read)
                    total += read
                    val percent = (total * 100 / release.size.coerceAtLeast(1)).toInt()
                    state_.value = SpottyFlyUpdate.Downloading(release.build, percent)
                }
            }
            check(total == release.size) { "Only $total of ${release.size} bytes arrived" }
        }
        fileSystem.atomicMove(part, file)
    }

    private suspend fun get(url: String, accept: String, use: suspend (HttpResponse) -> Unit) {
        client.prepareGet(url) {
            header(HttpHeaders.Accept, accept)
            header(HttpHeaders.UserAgent, "SpottyFly")
        }.execute { response ->
            check(response.status.value in 200..299) { "GitHub answered ${response.status.value}" }
            use(response)
        }
    }
}
