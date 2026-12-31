/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import co.touchlab.kermit.Logger
import io.ktor.client.HttpClient
import io.ktor.client.request.head
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.contentLength
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import okio.FileSystem
import okio.Path
import okio.SYSTEM
import okio.buffer
import okio.use

/** This build's number. Raise it for every release; the release is tagged "test-<number>". */
const val SPOTTYFLY_BUILD = 102

/**
 * The releases' ordinary web pages. GitHub's API answers only 60 times an hour for each internet
 * address, which a household can use up; these have no such limit.
 */
internal const val SPOTTYFLY_RELEASES = "https://github.com/durkimat/spottyfly-builds/releases"

/** Every release holds the app under this name. */
private const val APK = "spottyfly.apk"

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
    private val releases: String = SPOTTYFLY_RELEASES,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
    private val retryMillis: Long = 1_500,
) {
    private val client = client.config { expectSuccess = false }
    // Which release is latest is told by where its page sends you.
    private val pages = client.config { expectSuccess = false; followRedirects = false }
    private val state_ = MutableStateFlow<SpottyFlyUpdate>(SpottyFlyUpdate.Idle)
    val state: StateFlow<SpottyFlyUpdate> = state_.asStateFlow()
    private val busy = Mutex()

    suspend fun check(mayDownload: Boolean) {
        if (!busy.tryLock()) return
        try {
            state_.value = SpottyFlyUpdate.Checking
            // The first try of a session often fails where a second works, so it is made twice.
            val release = try {
                latestRelease()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.withTag("SpottyFly").w { "Checking for an update again: ${e.message}" }
                delay(retryMillis)
                latestRelease()
            }
            if (release == null) {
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

    /** The latest release, or null when this build is already as new. */
    private suspend fun latestRelease(): Release? {
        val answer = pages.head("$releases/latest") { header(HttpHeaders.UserAgent, "SpottyFly") }
        val tag = answer.headers[HttpHeaders.Location]?.substringAfterLast('/')
        val number = checkNotNull(tag?.removePrefix("test-")?.toIntOrNull()) { "GitHub answered ${answer.status.value}" }
        if (number <= build) return null
        val url = "$releases/download/$tag/$APK"
        val asset = client.head(url) { header(HttpHeaders.UserAgent, "SpottyFly") }
        val size = asset.contentLength()?.takeIf { asset.status.value in 200..299 }
        return Release(number, url, checkNotNull(size) { "GitHub answered ${asset.status.value}" })
    }

    private suspend fun download(release: Release, file: Path) {
        fileSystem.deleteRecursively(dir, mustExist = false)
        fileSystem.createDirectories(dir)
        val part = dir / "download.part"
        state_.value = SpottyFlyUpdate.Downloading(release.build, 0)
        get(release.url) { response ->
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

    private suspend fun get(url: String, use: suspend (HttpResponse) -> Unit) {
        client.prepareGet(url) {
            header(HttpHeaders.UserAgent, "SpottyFly")
        }.execute { response ->
            check(response.status.value in 200..299) { "GitHub answered ${response.status.value}" }
            use(response)
        }
    }
}
