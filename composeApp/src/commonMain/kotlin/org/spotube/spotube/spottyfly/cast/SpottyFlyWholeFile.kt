/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly.cast

import okio.Path.Companion.toPath
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Mutex
import co.touchlab.kermit.Logger
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.withTimeout
import okio.Buffer
import okio.FileSystem
import okio.Path
import okio.SYSTEM

/**
 * Fetches a whole song to the phone and has [convert] write it out in the form a player needs.
 * Streaming services send AAC as "fragmented" MP4, which many DLNA players fetch and then can't play.
 */
class SpottyFlyWholeFiles(
    private val client: HttpClient,
    private val dir: Path,
    private val convert: suspend (input: Path, output: Path, format: SpottyFlyCastFormat) -> Unit,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
) {
    private var made = 0
    private var fetched: String? = null
    /** By song and form, least recently used first. A song left as it comes has no file. */
    private val outputs = LinkedHashMap<Pair<String, SpottyFlyCastFormat>, Path?>()
    private val lock = Mutex()

    /**
     * A file on this phone holding the song at [source] as [format], or null if it needs no change or
     * couldn't be made.
     */
    suspend fun fileFor(source: String, format: SpottyFlyCastFormat, key: String = source): String? = try {
        lock.withLock {
            val wanted = key to format
            if (wanted in outputs) {
                // Back to the most recently used end.
                val file = outputs.remove(wanted)
                outputs[wanted] = file
                file?.toString()
            } else {
                withTimeout(TIMEOUT_MILLIS) { make(source, format, wanted) }
            }
        }
    } catch (e: Exception) {
        // A time-out is a kind of cancellation, but only a real one should end the cast.
        if (e is CancellationException && e !is kotlinx.coroutines.TimeoutCancellationException) throw e
        Logger.withTag("SpottyFly").w(e) { "Couldn't prepare the song as $format" }
        null
    }

    /** The song known as [key] has changed at its address: fetch and prepare it afresh. */
    suspend fun forget(key: String) = lock.withLock {
        outputs.keys.filter { it.first == key }.forEach { old ->
            outputs.remove(old)?.let { fileSystem.delete(it, mustExist = false) }
        }
        fetched = null
    }

    private suspend fun make(
        source: String,
        format: SpottyFlyCastFormat,
        wanted: Pair<String, SpottyFlyCastFormat>,
    ): String? {
        fileSystem.createDirectories(dir)
        if (made == 0) fileSystem.list(dir).forEach { fileSystem.delete(it) }
        val input = dir / "fetched"
        // Kept, so that trying another form doesn't fetch the song again.
        if (fetched != source) {
            fetched = null
            val bytes = if (source.startsWith("http")) fetch(source) else read(source.toPath())
            fileSystem.write(input) { write(bytes) }
            fetched = source
        }
        if (format == SpottyFlyCastFormat.M4a && !isFragmentedMp4(fileSystem.read(input) { readByteArray() })) {
            outputs[wanted] = null
            return null
        }
        val output = dir / "${++made}.${if (format == SpottyFlyCastFormat.M4a) "m4a" else format.name.lowercase()}"
        convert(input, output, format)
        if (format == SpottyFlyCastFormat.M4a) {
            val ready = indexFirst(fileSystem.read(output) { readByteArray() })
            fileSystem.write(output) { write(ready) }
        }
        outputs[wanted] = output
        // The one before, the one playing and the one coming next.
        while (outputs.size > 3) outputs.remove(outputs.keys.first())?.let { fileSystem.delete(it, mustExist = false) }
        Logger.withTag("SpottyFly").i { "Prepared the song as $format, ${fileSystem.metadata(output).size} bytes" }
        return output.toString()
    }

    private fun read(file: Path): ByteArray {
        check((fileSystem.metadata(file).size ?: 0) <= LARGEST) { "The song is too large to prepare" }
        return fileSystem.read(file) { readByteArray() }
    }

    /** In pieces, because a music server may crawl when asked for everything at once. */
    private suspend fun fetch(source: String): ByteArray {
        val all = Buffer()
        var total = Long.MAX_VALUE
        while (all.size < total) {
            val from = all.size
            client.prepareGet(source) {
                header(HttpHeaders.Range, "bytes=$from-${from + PIECE - 1}")
            }.execute { response ->
                val bytes = response.bodyAsBytes()
                when {
                    response.status == HttpStatusCode.PartialContent -> {
                        total = checkNotNull(response.headers[HttpHeaders.ContentRange]?.substringAfter('/')?.toLongOrNull()) {
                            "The server didn't say how long the song is"
                        }
                    }
                    response.status == HttpStatusCode.OK && from == 0L -> total = bytes.size.toLong()
                    else -> error("The song couldn't be fetched: ${response.status}")
                }
                check(total <= LARGEST) { "The song is too large to prepare" }
                check(bytes.isNotEmpty()) { "The song stopped arriving" }
                all.write(bytes)
            }
        }
        return all.readByteArray()
    }
}

private const val PIECE = 1L shl 20
private const val LARGEST = 100L shl 20
private const val TIMEOUT_MILLIS = 45_000L

private class Mp4Box(val type: String, val start: Int, val header: Int, val end: Int)

private fun ByteArray.uint32(at: Int): Long = (0..3).fold(0L) { n, i -> (n shl 8) or (this[at + i].toLong() and 0xff) }

private fun ByteArray.putUint32(at: Int, value: Long) {
    for (i in 0..3) this[at + i] = (value shr (8 * (3 - i))).toByte()
}

/** The boxes lying between [from] and [to]; stops at anything that doesn't add up. */
private fun ByteArray.boxes(from: Int = 0, to: Int = size): List<Mp4Box> {
    val found = mutableListOf<Mp4Box>()
    var at = from
    while (at + 8 <= to) {
        var length = uint32(at)
        var header = 8
        if (length == 1L && at + 16 <= to) {
            length = (uint32(at + 8) shl 32) or uint32(at + 12)
            header = 16
        } else if (length == 0L) {
            length = (to - at).toLong()
        }
        if (length < header || length > to - at) break
        found += Mp4Box(decodeToString(at + 4, at + 8), at, header, at + length.toInt())
        at += length.toInt()
    }
    return found
}

internal fun isFragmentedMp4(bytes: ByteArray): Boolean = bytes.boxes().any { it.type == "moof" }

/**
 * Moves an MP4's index ahead of its audio, so a player can start without first asking for the end
 * of the file. Returns [bytes] as they are if the index is already there or isn't understood.
 */
internal fun indexFirst(bytes: ByteArray): ByteArray {
    val top = bytes.boxes()
    val index = top.firstOrNull { it.type == "moov" } ?: return bytes
    val audio = top.firstOrNull { it.type == "mdat" } ?: return bytes
    if (index.start < audio.start) return bytes
    val moved = bytes.copyOfRange(index.start, index.end)
    // Everything between the audio's old start and the index shifts along by the index's size.
    fun fix(from: Int, to: Int): Boolean {
        for (box in moved.boxes(from, to)) {
            val body = box.start + box.header
            when (box.type) {
                "trak", "mdia", "minf", "stbl" -> if (!fix(body, box.end)) return false
                "stco", "co64" -> {
                    val wide = if (box.type == "co64") 8 else 4
                    val count = moved.uint32(body + 4)
                    if (count < 0 || body + 8 + count * wide > box.end) return false
                    for (i in 0 until count.toInt()) {
                        // The low half of a 64-bit offset is enough for files this size.
                        val at = body + 8 + i * wide + (wide - 4)
                        val old = moved.uint32(at)
                        if (old >= audio.start && old < index.start) moved.putUint32(at, old + moved.size)
                    }
                }
            }
        }
        return true
    }
    if (!fix(index.header, moved.size)) return bytes
    return bytes.copyOfRange(0, audio.start) + moved +
        bytes.copyOfRange(audio.start, index.start) + bytes.copyOfRange(index.end, bytes.size)
}
