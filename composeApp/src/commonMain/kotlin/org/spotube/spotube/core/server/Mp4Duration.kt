/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.core.server

import okio.Buffer
import okio.FileHandle

/**
 * A song put together from pieces can keep a header giving the length of its first piece, about ten
 * seconds. Android's reader believes it, so when casting the clock and the words stopped there. This
 * writes the length the pieces really hold. The file keeps its size, and anything that isn't a
 * fragmented MP4, or already says about the right length, is left alone. True if it was changed.
 */
internal fun mendMp4Duration(file: FileHandle): Boolean = mend(
    file.size(),
    { at, count -> Buffer().also { file.read(at, it, count.toLong()) }.readByteArray() },
    { at, bytes -> file.write(at, bytes, 0, bytes.size) },
)

internal fun mendMp4Duration(song: ByteArray): Boolean = mend(
    song.size.toLong(),
    { at, count -> song.copyOfRange(at.toInt(), at.toInt() + count) },
    { at, bytes -> bytes.copyInto(song, at.toInt()) },
)

/** Where a length is written, and what a second counts as there. */
private class Field(val at: Long, val wide: Boolean, val old: Long, val scale: Long)

private const val LARGEST_HEADER = 4L * 1024 * 1024

private fun mend(size: Long, read: (Long, Int) -> ByteArray, write: (Long, ByteArray) -> Unit): Boolean = try {
    rewrite(size, read, write)
} catch (e: IndexOutOfBoundsException) {
    // A header too short to hold what it says it does: leave the file as it is.
    false
}

private fun rewrite(size: Long, read: (Long, Int) -> ByteArray, write: (Long, ByteArray) -> Unit): Boolean {
    var moovAt = 0L
    var moov: ByteArray? = null
    var movieScale = 0L
    var trackScale = 0L
    var track = 0L
    var usual = 0L
    var from: Long? = null
    var to = 0L
    val fields = mutableListOf<Field>()

    var at = 0L
    while (at + 8 <= size) {
        val header = read(at, minOf(16L, size - at).toInt())
        var length = header.number(0, 4)
        var skip = 8
        if (length == 1L && header.size == 16) { length = header.number(8, 8); skip = 16 }
        if (length == 0L) length = size - at
        if (length < skip || length > size - at) return false
        val type = header.decodeToString(4, 8)
        if ((type == "moov" || type == "moof") && length <= LARGEST_HEADER) {
            val box = read(at, length.toInt())
            if (type == "moov") {
                moov = box
                moovAt = at
                box.boxes(skip, box.size) { name, start, end ->
                    when (name) {
                        "mvhd" -> {
                            val wide = box[start].toInt() == 1
                            movieScale = box.number(start + if (wide) 20 else 12, 4)
                            fields += box.field(start + if (wide) 24 else 16, wide, movieScale)
                        }
                        "trak" -> if (track == 0L) box.boxes(start, end) { child, childStart, childEnd ->
                            val wide = box[childStart].toInt() == 1
                            if (child == "tkhd") {
                                track = box.number(childStart + if (wide) 20 else 12, 4)
                                fields += box.field(childStart + if (wide) 28 else 20, wide, movieScale)
                            }
                            if (child == "mdia") box.boxes(childStart, childEnd) { media, mediaStart, _ ->
                                if (media == "mdhd") {
                                    val long = box[mediaStart].toInt() == 1
                                    trackScale = box.number(mediaStart + if (long) 20 else 12, 4)
                                    fields += box.field(mediaStart + if (long) 24 else 16, long, trackScale)
                                }
                            }
                        }
                        "mvex" -> box.boxes(start, end) { child, childStart, _ ->
                            if (child == "mehd") fields += box.field(childStart + 4, box[childStart].toInt() == 1, movieScale)
                            if (child == "trex" && box.number(childStart + 4, 4) == track) {
                                usual = box.number(childStart + 12, 4)
                            }
                        }
                    }
                }
            } else {
                box.boxes(skip, box.size) { name, start, end ->
                    if (name != "traf") return@boxes
                    var ours = false
                    var each = usual
                    var time = to
                    var held = 0L
                    box.boxes(start, end) { child, childStart, _ ->
                        val flags = box.number(childStart + 1, 3).toInt()
                        when (child) {
                            "tfhd" -> {
                                ours = box.number(childStart + 4, 4) == track
                                val before = (if (flags and 1 != 0) 8 else 0) + (if (flags and 2 != 0) 4 else 0)
                                if (flags and 8 != 0) each = box.number(childStart + 8 + before, 4)
                            }
                            "tfdt" -> time = box.number(childStart + 4, if (box[childStart].toInt() == 1) 8 else 4)
                            "trun" -> {
                                val count = box.number(childStart + 4, 4).toInt()
                                var sample = childStart + 8 + (if (flags and 1 != 0) 4 else 0) + (if (flags and 4 != 0) 4 else 0)
                                if (flags and 0x100 == 0) {
                                    held += count * each
                                } else {
                                    val step = 4 * (8..11).count { flags and (1 shl it) != 0 }
                                    repeat(count) { held += box.number(sample, 4); sample += step }
                                }
                            }
                        }
                    }
                    if (ours) {
                        if (from == null) from = time
                        to = maxOf(to, time + held)
                    }
                }
            }
        }
        at += length
    }

    val header = moov ?: return false
    val start = from ?: return false
    if (trackScale <= 0 || movieScale <= 0 || to <= start) return false
    val millis = (to - start) * 1000 / trackScale
    // The movie's own length is what is read; within a second of the truth it is left.
    val said = fields.firstOrNull { it.scale == movieScale } ?: return false
    if (kotlin.math.abs(said.old * 1000 / movieScale - millis) <= 1000) return false
    for (field in fields) {
        if (field.scale <= 0) continue
        val value = millis * field.scale / 1000
        if (!field.wide && value > 0xFFFFFFFFL) continue
        val bytes = if (field.wide) 8 else 4
        val written = ByteArray(bytes) { (value shr (8 * (bytes - 1 - it))).toByte() }
        written.copyInto(header, field.at.toInt())
        write(moovAt + field.at, written)
    }
    return true
}

private fun ByteArray.field(at: Int, wide: Boolean, scale: Long) =
    Field(at.toLong(), wide, number(at, if (wide) 8 else 4), scale)

private fun ByteArray.number(at: Int, bytes: Int): Long {
    var value = 0L
    for (i in at until at + bytes) value = (value shl 8) or (this[i].toLong() and 0xFF)
    return value
}

/** Each box between [from] and [to], with where its contents start and end. */
private fun ByteArray.boxes(from: Int, to: Int, block: (name: String, start: Int, end: Int) -> Unit) {
    var at = from
    while (at + 8 <= to) {
        val length = number(at, 4)
        if (length < 8 || length > to - at) return
        block(decodeToString(at + 4, at + 8), at + 8, at + length.toInt())
        at += length.toInt()
    }
}
