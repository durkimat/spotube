/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import co.touchlab.kermit.Logger
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import okio.ByteString.Companion.encodeUtf8
import okio.FileSystem
import okio.Path
import okio.SYSTEM
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack

/**
 * Cover art kept beside the downloads, so the lock screen and notification still have a picture
 * with no connection. The player hands those a web address, which they can't load offline.
 */
object SpottyFlyCovers {
    /** Set once at start-up; until then every address is passed through unchanged. */
    var dir: Path? = null

    private fun fileFor(url: String): Path? = dir?.let { it / url.encodeUtf8().sha256().hex() }

    /** The saved copy of [url] if there is one, else [url] itself. */
    fun localOr(url: String): String {
        val file = fileFor(url) ?: return url
        return if (FileSystem.SYSTEM.exists(file)) "file://$file" else url
    }

    /** The same picture the player asks for: the largest the track, or its album, has. */
    internal fun urlFor(track: MetadataTrack): String? =
        track.thumbnails?.maxByOrNull { it.width * it.height }?.url
            ?: track.album?.thumbnails?.maxByOrNull { it.width * it.height }?.url

    fun isSaved(url: String): Boolean = localOr(url) != url

    /** Saves any cover not yet on the device. A failure is retried next time. */
    internal suspend fun save(tracks: List<MetadataTrack>, client: HttpClient) {
        saveAll(tracks.mapNotNull(::urlFor), client)
    }

    internal suspend fun saveAll(urls: List<String>, client: HttpClient) {
        for (url in urls.distinct()) {
            val file = fileFor(url) ?: return
            if (!url.startsWith("http") || FileSystem.SYSTEM.exists(file)) continue
            try {
                val response = client.get(url)
                if (!response.status.isSuccess()) continue
                val bytes = response.bodyAsBytes()
                FileSystem.SYSTEM.createDirectories(file.parent!!)
                val temporary = file.parent!! / "${file.name}.tmp"
                FileSystem.SYSTEM.write(temporary) { write(bytes) }
                FileSystem.SYSTEM.atomicMove(temporary, file)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.withTag("SpottyFly").d(e) { "Couldn't save a cover" }
            }
        }
    }
}
