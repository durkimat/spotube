/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly.cast

/** A way of sending a song to a player that needs it in a particular form. */
enum class SpottyFlyCastFormat(
    /** The names players give this kind of audio, the usual one first. */
    val types: List<String>,
) {
    /** As the source has it. */
    Original(emptyList()),
    /** AAC in an ordinary (not fragmented) M4A. */
    M4a(listOf("audio/mp4", "audio/x-m4a", "audio/m4a")),
    /** The same AAC without a container round it. */
    Aac(listOf("audio/aac", "audio/vnd.dlna.adts", "audio/x-aac", "audio/aacp")),
    Flac(listOf("audio/flac", "audio/x-flac")),
    Wav(listOf("audio/wav", "audio/x-wav", "audio/wave", "audio/vnd.wave")),
    /** Re-encoded small, for a network that can't keep up. */
    SmallAac(listOf("audio/aac", "audio/vnd.dlna.adts", "audio/x-aac", "audio/aacp")),
}

private val MP3 = listOf("audio/mpeg", "audio/mp3", "audio/x-mpeg")
private val OGG = listOf("audio/ogg", "application/ogg", "audio/x-ogg")

/** [type] as a player that lists [accepted] spells it. */
internal fun spelled(type: String, accepted: List<String>): String {
    if (type in accepted) return type
    val names = (SpottyFlyCastFormat.entries.map { it.types } + listOf(MP3, OGG)).firstOrNull { type in it } ?: listOf(type)
    return names.firstOrNull { it in accepted } ?: type
}

/**
 * What to try, best first, for a song of type [source]. Nothing here loses quality until the last:
 * the first leaves the audio untouched and the others unpack it. A player that lists what it takes
 * is only offered those; one that lists nothing we know is offered everything.
 */
internal fun castLadder(
    source: String,
    accepted: List<String>,
    /** Whether it can be given a fragmented MP4 as the service sends it. */
    takesFragmented: Boolean = false,
): List<SpottyFlyCastFormat> {
    val mp4 = if (source == "audio/mp4") listOf(SpottyFlyCastFormat.M4a, SpottyFlyCastFormat.Aac) else emptyList()
    val asItComes = if (mp4.isEmpty() || takesFragmented) listOf(SpottyFlyCastFormat.Original) else emptyList()
    val first = asItComes + mp4
    val all = first + listOf(SpottyFlyCastFormat.Flac, SpottyFlyCastFormat.Wav, SpottyFlyCastFormat.SmallAac)
    val listed = all.filter { format ->
        val types = if (format == SpottyFlyCastFormat.Original) listOf(spelled(source, accepted)) else format.types
        types.any { it in accepted }
    }
    return listed.ifEmpty { all }
}

/** Where the format that worked on each player is kept. */
interface SpottyFlyCastChoices {
    fun get(player: String): SpottyFlyCastFormat?
    fun set(player: String, format: SpottyFlyCastFormat)
    /** The volume last chosen from here for [player], out of 100. */
    fun level(player: String): Int?
    fun setLevel(player: String, level: Int)

    class InMemory : SpottyFlyCastChoices {
        private val chosen = mutableMapOf<String, SpottyFlyCastFormat>()
        override fun get(player: String) = chosen[player]
        override fun set(player: String, format: SpottyFlyCastFormat) { chosen[player] = format }
        private val levels = mutableMapOf<String, Int>()
        override fun level(player: String) = levels[player]
        override fun setLevel(player: String, level: Int) { levels[player] = level }
    }
}
