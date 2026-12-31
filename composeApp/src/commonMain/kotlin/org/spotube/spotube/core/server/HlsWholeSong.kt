/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.core.server

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.isSuccess
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okio.Buffer

/** A song that came as a playlist of pieces, joined back into one file. */
internal class HlsSong(val bytes: ByteArray, val contentType: String)

/** What to fetch, in order, or a variant playlist to read instead. */
internal data class HlsPlan(val variant: String? = null, val pieces: List<String> = emptyList())

/**
 * Reads a playlist. Null for what can't be joined: live streams, encrypted ones and byte ranges.
 */
internal fun hlsPlan(text: String, resolve: (String) -> String): HlsPlan? {
    val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
    if (lines.firstOrNull() != "#EXTM3U") return null
    val variants = lines.indices.filter { lines[it].startsWith("#EXT-X-STREAM-INF") }.mapNotNull { at ->
        val bandwidth = Regex("[:,]BANDWIDTH=(\\d+)").find(lines[at])?.groupValues?.get(1)?.toLongOrNull() ?: 0
        lines.drop(at + 1).firstOrNull { !it.startsWith("#") }?.let { bandwidth to it }
    }
    if (variants.isNotEmpty()) return HlsPlan(variant = resolve(variants.maxBy { it.first }.second))
    if ("#EXT-X-ENDLIST" !in lines) return null
    if (lines.any { it.startsWith("#EXT-X-BYTERANGE") }) return null
    if (lines.any { it.startsWith("#EXT-X-KEY") && "METHOD=NONE" !in it }) return null
    val start = lines.firstOrNull { it.startsWith("#EXT-X-MAP") }
    if (start != null && "BYTERANGE" in start) return null
    val first = start?.let { Regex("URI=\"([^\"]+)\"").find(it)?.groupValues?.get(1) }
    val pieces = listOfNotNull(first) + lines.filter { !it.startsWith("#") }
    return if (pieces.isEmpty()) null else HlsPlan(pieces = pieces.map(resolve))
}

private fun audioType(bytes: ByteArray): String {
    fun at(index: Int) = bytes.getOrNull(index)?.toInt()?.and(0xff) ?: 0
    return when {
        bytes.size > 8 && bytes.decodeToString(4, 8) in listOf("ftyp", "styp") -> "audio/mp4"
        at(0) == 0x47 -> "video/mp2t"
        at(0) == 0xff && at(1) and 0xf6 == 0xf0 -> "audio/aac"
        else -> "audio/mpeg"
    }
}

private const val LARGEST_SONG = 80L * 1024 * 1024

internal suspend fun fetchHlsSong(
    client: HttpClient,
    url: String,
    resolve: (base: String, uri: String) -> String,
    /** Told how many of the pieces have arrived. */
    progress: (done: Int, total: Int) -> Unit = { _, _ -> },
): HlsSong? {
    var at = url
    var plan: HlsPlan? = null
    // A list of variants, then the list of pieces.
    repeat(3) {
        if (plan?.pieces?.isNotEmpty() == true) return@repeat
        val response = client.get(at)
        if (!response.status.isSuccess()) return null
        val base = at
        plan = hlsPlan(response.bodyAsBytes().decodeToString()) { resolve(base, it) } ?: return null
        plan?.variant?.let { at = it }
    }
    val pieces = plan?.pieces.orEmpty()
    if (pieces.isEmpty()) return null
    val atOnce = Semaphore(6)
    var size = 0L
    var done = 0
    val parts = coroutineScope {
        pieces.map { piece ->
            async {
                atOnce.withPermit {
                    val response = client.get(piece)
                    check(response.status.isSuccess()) { "A piece of the song was refused: ${response.status}" }
                    response.bodyAsBytes().also {
                        size += it.size
                        done += 1
                        progress(done, pieces.size)
                        check(size <= LARGEST_SONG) { "Too large to be a song" }
                    }
                }
            }
        }.awaitAll()
    }
    val joined = Buffer().apply { parts.forEach { write(it) } }.readByteArray()
    val type = audioType(joined)
    // The header is the first piece's, and would give that piece's length for the whole song.
    if (type == "audio/mp4") mendMp4Duration(joined)
    return HlsSong(joined, type)
}

/** True for a playlist, which is never a song to be kept. */
internal fun isPlaylistType(contentType: String?): Boolean = contentType != null &&
    (contentType.contains("mpegurl", ignoreCase = true) || contentType.contains("dash+xml", ignoreCase = true))
