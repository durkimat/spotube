/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import kotlin.math.abs

/** An album as HolyArrs lists it, whether in the library or only known to exist. */
internal data class HolyAlbum(
    val mbid: String,
    val name: String,
    /** The number HolyArrs keeps it under; none until it is in the library. */
    val id: Int? = null,
    val kinds: Set<String> = emptySet(),
    val year: Int? = null,
    /** HolyArrs is set to leave this kind of album out for this artist, so asking is refused. */
    val leftOut: Boolean = false,
    val held: Int = 0,
    val missing: Int = 0,
)

internal data class HolyTrack(val name: String, val lengthMs: Long, val fileId: Int?, val at: String = "")

private const val ACCENTED = "àáâãäåāăąçćčďđèéêëēėęěğìíîïīįıłñńňòóôõöøōőřŕśšşșťţțùúûüūůűųýÿžźż"
private const val PLAIN = "aaaaaaaaacccddeeeeeeeegiiiiiiilnnnoooooooorrsssstttuuuuuuuuyyzzz"

/** Additions to a name that don't make it a different recording. */
private val sameRecording = Regex(
    """\s*[(\[](?:feat\.?|ft\.?|featuring|with)\s[^)\]]*[)\]]""" +
        """|\s*[(\[][^)\]]*\bremaster(?:ed)?\b[^)\]]*[)\]]""" +
        """|\s+-\s+[^-]*\bremaster(?:ed)?\b.*$""" +
        """|\s+(?:feat\.?|ft\.|featuring)\s.*$""",
    RegexOption.IGNORE_CASE,
)

/** Additions to an album's name that leave it the same album, if perhaps with songs added. */
private val edition = Regex(
    """\s*[(\[][^)\]]*\b(?:edition|deluxe|expanded|anniversary|version|bonus|reissue|explicit)\b[^)\]]*[)\]]""" +
        """|\s+-\s+(?:single|ep)$""",
    RegexOption.IGNORE_CASE,
)

/** A name with case, accents and punctuation put aside. A name of nothing but punctuation is kept. */
internal fun holyPlain(name: String): String {
    val plain = buildString {
        for (letter in name.lowercase()) when {
            letter == '&' -> append(" and ")
            letter == '\'' || letter == '’' || letter == '‘' || letter == '.' -> Unit
            letter == 'æ' -> append("ae")
            letter == 'œ' -> append("oe")
            letter == 'ß' -> append("ss")
            letter in ACCENTED -> append(PLAIN[ACCENTED.indexOf(letter)])
            letter.isLetterOrDigit() -> append(letter)
            else -> append(' ')
        }
    }.trim().replace(Regex("""\s+"""), " ")
    return plain.ifEmpty { name.trim().lowercase() }
}

internal fun holySong(name: String) = holyPlain(name.replace(sameRecording, "").ifBlank { name })

internal fun holyAlbumName(name: String) =
    holyPlain(name.replace(sameRecording, "").replace(edition, "").ifBlank { name })

internal fun holyArtist(name: String) = holyPlain(name).removePrefix("the ").ifEmpty { holyPlain(name) }

/** Whether the names stand for one album: the same in full, or once "Deluxe" and the like are put aside. */
internal fun sameAlbum(one: String, other: String) =
    holyPlain(one) == holyPlain(other) || holyAlbumName(one) == holyAlbumName(other)

/** Kinds of album whose songs share their names with other recordings. */
private val otherRecordings = setOf("live", "remix", "demo", "dj-mix", "mixtape/street", "interview", "audio drama")

/**
 * The track on [album] that is [song], or null if none surely is. The name has to be the same. On
 * the song's own album its length is only a check; on any other it has to be all but the same too.
 */
internal fun holyFind(song: MetadataTrack, album: HolyAlbum, tracks: List<HolyTrack>, albumName: String?): HolyTrack? {
    val own = albumName != null && sameAlbum(albumName, album.name)
    if (!own && album.kinds.any { it.lowercase() in otherRecordings }) return null
    val name = holySong(song.title)
    val named = tracks.filter { holySong(it.name) == name }
    val near = named.filter { track ->
        if (track.lengthMs <= 0 || song.durationMs <= 0) own && named.size == 1
        else abs(track.lengthMs - song.durationMs) <= if (own) OWN_ALBUM_MILLIS else OTHER_ALBUM_MILLIS
    }
    return near.minByOrNull { abs(it.lengthMs - song.durationMs) }
}

/** The one of [albums] that [name] is, most exact first, or null. */
internal fun holyAlbum(name: String, year: Int?, albums: List<HolyAlbum>): HolyAlbum? {
    val exact = albums.filter { holyPlain(it.name) == holyPlain(name) }
    val alike = exact.ifEmpty { albums.filter { sameAlbum(it.name, name) } }
    // An album and its title song share a name often enough: the year tells most of them apart.
    return alike.minWithOrNull(
        compareBy<HolyAlbum> { if (year == null || it.year == null) 0 else abs(it.year - year) }
            .thenBy { if (it.kinds.any { kind -> kind.lowercase() in otherRecordings }) 1 else 0 }
            .thenBy { if (it.kinds.any { kind -> kind.equals("album", true) }) 0 else 1 }
    )
}

private const val OWN_ALBUM_MILLIS = 8_000L
private const val OTHER_ALBUM_MILLIS = 2_500L
