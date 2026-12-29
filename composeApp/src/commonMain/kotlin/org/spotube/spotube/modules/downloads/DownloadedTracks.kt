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

package org.spotube.spotube.modules.downloads

import co.touchlab.kermit.Logger
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.exists
import io.github.vinceglb.filekit.size
import io.github.vinceglb.filekit.source
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.io.buffered
import kotlinx.io.readAtMostTo
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.SYSTEM
import okio.buffer
import okio.use
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.server.streamFileRange

/** A downloaded audio file that is on the device right now. */
data class DownloadedTrack(
    /** A filesystem path, or a `content://` URI for a user-picked Android folder. */
    val location: String,
    val sizeBytes: Long,
    val contentType: String,
    /** SpottyFly: made smaller from a lossless file, so a lossless copy may be fetched again. */
    val converted: Boolean = false,
) {
    /** Writes [length] bytes starting at [start] to [channel]. */
    suspend fun copyTo(channel: ByteWriteChannel, start: Long, length: Long) {
        if (!location.startsWith("content:")) {
            streamFileRange(FileSystem.SYSTEM, location.toPath(), start, length, channel)
            return
        }
        PlatformFile(location).source().buffered().use { source ->
            source.skip(start)
            val chunk = ByteArray(64 * 1024)
            var remaining = length
            while (remaining > 0) {
                val read = source.readAtMostTo(chunk, 0, minOf(chunk.size.toLong(), remaining).toInt())
                if (read == -1) break
                channel.writeFully(chunk, 0, read)
                remaining -= read
            }
        }
    }
}

@Serializable
private data class DownloadRecord(
    val location: String,
    val sizeBytes: Long,
    val contentType: String,
    val converted: Boolean = false,
)

/**
 * Remembers which file holds each downloaded track, across restarts, so playback can use it
 * instead of the network.
 *
 * Downloads made before this index existed are recognised by the file name the downloader gives
 * them in the current download folder.
 */
class DownloadedTracks(
    private val indexFile: Path,
    private val downloadFolder: () -> String,
    private val fileSystem: FileSystem = FileSystem.SYSTEM
) {
    private val logger = Logger.withTag("DownloadedTracks")
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private var records: Map<String, DownloadRecord>? = null

    /** Call once a download for [trackId] has been written to [location]. */
    suspend fun record(trackId: String, location: String, contentType: String, converted: Boolean = false) = locked {
        val size = sizeOf(location)
        if (size == null || size <= 0) {
            logger.w { "Not indexing $trackId: $location is missing or empty" }
            return@locked
        }
        // The same song on two releases shares one file, so earlier records for it stay. One whose
        // file has since been overwritten by something else no longer matches on size.
        save(load() + (trackId to DownloadRecord(location, size, contentType, converted)))
    }

    /**
     * SpottyFly: the file at [from] has been replaced by the one at [to]. Returns every track it
     * now serves, [trackId] among them, or none if the new file can't be read.
     */
    suspend fun moved(
        trackId: String,
        from: String,
        to: String,
        contentType: String,
        converted: Boolean = false,
    ): Set<String> = locked {
        val size = sizeOf(to)?.takeIf { it > 0 } ?: return@locked emptySet()
        val records = load()
        val ids = records.filterValues { it.location == from }.keys + trackId
        save(records + ids.associateWith { DownloadRecord(to, size, contentType, converted) })
        ids
    }

    /**
     * The downloaded file for [trackId], or null if there is none that can be read in full.
     * [track] allows files downloaded by earlier versions to be found.
     */
    suspend fun find(trackId: String, track: MetadataTrack? = null): DownloadedTrack? = locked {
        val record = load()[trackId]
        if (record != null && sizeOf(record.location) == record.sizeBytes) {
            return@locked DownloadedTrack(record.location, record.sizeBytes, record.contentType, record.converted)
        }
        val found = track?.let(::findByFileName) ?: return@locked null
        save(load() + (trackId to DownloadRecord(found.location, found.sizeBytes, found.contentType)))
        found
    }

    /** SpottyFly: the space the downloads that are still there take, a shared file counted once. */
    suspend fun totalBytes(): Long = locked {
        val now = Clock.System.now().toEpochMilliseconds()
        // Looking at every file takes a while, so the answer is kept until something is saved here.
        total?.takeIf { now - it.second < TOTAL_KEPT_MILLIS }?.first
            ?: load().values.distinctBy { it.location }
                .sumOf { record -> record.sizeBytes.takeIf { sizeOf(record.location) == it } ?: 0L }
                .also { total = it to now }
    }

    private var total: Pair<Long, Long>? = null

    private fun findByFileName(track: MetadataTrack): DownloadedTrack? {
        val folder = downloadFolder()
        if (folder.startsWith("content:")) return null
        val artists = track.artists.joinToString(", ") { it.name }
        // Sanitising replaces most non-Latin letters with "_", so such names can't tell tracks apart.
        if (!survivesSanitising(track.title) || !survivesSanitising(artists)) return null
        val baseName = downloadBaseName(track.title, artists)
        return AUDIO_EXTENSIONS.firstNotNullOfOrNull { extension ->
            val location = "${folder.trimEnd('/')}/$baseName.$extension"
            sizeOf(location)?.takeIf { it > 0 }
                ?.let { DownloadedTrack(location, it, mimeTypeForExtension(extension)) }
        }
    }

    private fun survivesSanitising(name: String): Boolean {
        val wanted = name.count { it.isLetterOrDigit() }
        val kept = name.count { it.isLetterOrDigit() && it.code < 128 }
        return wanted > 0 && kept * 4 >= wanted * 3
    }

    /** Null when the file is gone or can't be read, e.g. a revoked folder grant. */
    private fun sizeOf(location: String): Long? = runCatching {
        if (location.startsWith("content:")) {
            PlatformFile(location).takeIf { it.exists() }?.size()
        } else {
            val path = location.toPath()
            fileSystem.metadataOrNull(path)?.size?.also { fileSystem.source(path).close() }
        }
    }.getOrNull()

    private suspend fun <T> locked(block: () -> T): T =
        withContext(Dispatchers.IO) { mutex.withLock { block() } }

    private fun load(): Map<String, DownloadRecord> = records ?: runCatching {
        if (!fileSystem.exists(indexFile)) emptyMap()
        else json.decodeFromString<Map<String, DownloadRecord>>(
            fileSystem.source(indexFile).buffer().use { it.readUtf8() })
    }.getOrElse {
        logger.w(it) { "Couldn't read the download index, starting a new one" }
        emptyMap()
    }.also { records = it }

    private fun save(updated: Map<String, DownloadRecord>) {
        records = updated
        total = null
        try {
            indexFile.parent?.let { fileSystem.createDirectories(it) }
            val staged = "$indexFile.tmp".toPath()
            fileSystem.sink(staged).buffer().use { it.writeUtf8(json.encodeToString(updated)) }
            fileSystem.atomicMove(staged, indexFile)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.w(e) { "Couldn't write the download index" }
        }
    }
}

private const val TOTAL_KEPT_MILLIS = 30_000L

private val AUDIO_EXTENSIONS = listOf("m4a", "webm", "mp3", "opus", "ogg", "flac", "mp4", "aac", "wav", "ts")

/** The file name, without extension, that a download is saved under. */
internal fun downloadBaseName(title: String, artists: String): String =
    "${artists.sanitizeFilename()} - ${title.sanitizeFilename()}"

private fun String.sanitizeFilename(): String =
    replace(Regex("[^a-zA-Z0-9.\\-_' ]"), "_").take(200)

internal fun mimeTypeForExtension(extension: String): String = when (extension.lowercase()) {
    "m4a", "mp4" -> "audio/mp4"
    "mp3" -> "audio/mpeg"
    "webm" -> "audio/webm"
    "ogg", "opus" -> "audio/ogg"
    "flac" -> "audio/flac"
    "wav" -> "audio/wav"
    "aac" -> "audio/aac"
    "ts" -> "audio/mp2t"
    else -> "audio/*"
}
