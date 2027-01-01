/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import io.ktor.client.HttpClient
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.contentLength
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import java.io.File

// The voice is an asset of a SpottyFly release, so it stays put whatever later builds come out.
const val VOICE_URL = "https://github.com/durkimat/spottyfly-builds/releases/download/test-108/hamish-voice.zip"
const val VOICE_SHA256 = "b793629bb49600c855f698a4e12c449200ad5f5d84892c7deb0ce8ff3b2e98c6"
const val VOICE_MEGABYTES = 72

suspend fun fetchVoice(http: HttpClient, url: String, into: File, progress: (Float) -> Unit) {
    http.prepareGet(url).execute { response ->
        check(response.status.isSuccess()) { "The voice download was refused (${response.status.value})" }
        val total = response.contentLength() ?: (VOICE_MEGABYTES * 1_000_000L)
        val channel = response.bodyAsChannel()
        val buffer = ByteArray(1 shl 16)
        var got = 0L
        var said = -1
        into.outputStream().use { out ->
            while (true) {
                val read = channel.readAvailable(buffer, 0, buffer.size)
                if (read < 0) break
                out.write(buffer, 0, read)
                got += read
                val percent = (got * 100 / total).toInt().coerceIn(0, 100)
                if (percent != said) {
                    said = percent
                    progress(percent / 100f)
                }
            }
        }
    }
}
