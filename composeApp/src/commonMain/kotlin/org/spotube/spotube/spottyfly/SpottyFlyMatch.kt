package org.spotube.spotube.spottyfly

import okio.FileSystem
import okio.Path
import org.spotube.plugin_interfaces.plugin_apis.audio.AudioSource
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack

// A source's search answers with whatever it ranks first: asked for a song it hasn't got, that can be a radio
// programme about the artist. A result is only played if it names the song.

/** Words that make a result a different recording, unless the song itself is called that. */
private val otherRecordings = listOf(
    "mashup", "karaoke", "cover", "instrumental", "nightcore", "sped up", "slowed", "remix", "tribute",
    "reaction", "interview", "chronique", "tutorial",
)

private val additions = Regex("""\s*(\(.*?\)|\[.*?]| - .*$|\bfeat\..*$|\bft\..*$)""", RegexOption.IGNORE_CASE)
private val joined = Regex("""\s*(,|&|\bfeat\.?\b|\bft\.?\b|\bwith\b|\band\b|\bx\b)\s*""", RegexOption.IGNORE_CASE)

private const val ACCENTED = "àáâãäåāçćčèéêëēėęìíîïīłñńòóôõöøōśšùúûüūýÿžźż"
private const val UNACCENTED = "aaaaaaaccceeeeeeeiiiiilnnooooooossuuuuuyyzzz"

/** Lower case, without accents. */
private fun folded(text: String) = buildString {
    text.lowercase().forEach { letter ->
        val at = ACCENTED.indexOf(letter)
        append(if (at < 0) letter else UNACCENTED[at])
    }
}

/** Only letters and digits, so that punctuation and spacing don't matter. */
private fun squashed(text: String) = folded(text.replace("&", " and ")).filter(Char::isLetterOrDigit)

private fun words(text: String) = " " + folded(text).split(Regex("""[^\p{L}\p{N}]+""")).joinToString(" ") + " "

/** Whether [result], found by searching, is [track]: its title, by one of its artists. */
internal fun isTheSong(track: MetadataTrack, result: AudioSource): Boolean {
    // The song's own entry, asked for by its address, is the song whatever it is called there.
    if (result.id == track.id) return true
    return namesSong(track.title, track.artists.map { it.name }, result.title, result.artist)
}

internal fun namesSong(title: String, artists: List<String>, foundTitle: String, foundArtist: String?): Boolean {
    val wanted = squashed(title.replace(additions, "")).ifEmpty { squashed(title) }
    val found = squashed(foundTitle)
    if (wanted.isNotEmpty() && wanted !in found) return false
    val asked = words(title)
    val offered = words(foundTitle)
    if (otherRecordings.any { " $it " in offered && " $it " !in asked }) return false
    val names = artists.flatMap { it.split(joined) + it }
        .map { squashed(it).removePrefix("the") }.filter { it.isNotEmpty() }
    val credit = squashed(foundArtist.orEmpty())
    return names.isEmpty() || names.any { it in credit || it in found }
}

/** The SoundCloud source that comes with the app: anyone can upload there, so it has a stricter rule. */
internal val SOUNDCLOUD_AUDIO_ID by lazy { BUNDLED.first { it.name == "SoundCloud Audio" }.id }

/**
 * Whether [uploader] is one of [artists] themselves. A fan's karaoke or remix is often titled with the artist's name,
 * and needn't say what it is, so the title proves nothing.
 */
internal fun byTheArtist(artists: List<String>, uploader: String?): Boolean {
    val by = squashed(uploader.orEmpty()).removePrefix("the")
    return artists.flatMap { it.split(joined) + it }.map { squashed(it).removePrefix("the") }.filter { it.isNotEmpty() }
        .any { by == it || by == "official$it" || by.removePrefix(it) in OWN_ACCOUNT }
}

/** Once each time the rule is switched [on], throws away what SoundCloud supplied before. */
internal suspend fun forgetSoundCloudSongs(
    marker: Path,
    on: Boolean,
    suppliers: Map<String, SpottyFlyCopy>,
    fileSystem: FileSystem = FileSystem.SYSTEM,
    forget: suspend (trackId: String) -> Unit,
) {
    if (!on) {
        fileSystem.delete(marker, mustExist = false)
        return
    }
    if (fileSystem.exists(marker)) return
    suppliers.filterValues { it.pluginId == SOUNDCLOUD_AUDIO_ID }.keys.forEach { forget(it) }
    marker.parent?.let(fileSystem::createDirectories)
    fileSystem.write(marker) {}
}

private val OWN_ACCOUNT = setOf("official", "music", "vevo", "topic")

/** Whether [result] from [pluginId] may be played for [track] without being picked by hand. */
internal fun isFromTheRightUploader(
    track: MetadataTrack, result: AudioSource, pluginId: String, artistsOnly: Boolean,
): Boolean = !artistsOnly || pluginId != SOUNDCLOUD_AUDIO_ID || result.id == track.id ||
    byTheArtist(track.artists.map { it.name }, result.artist)

/**
 * Once, after updating from a build that didn't check results: throws away cached songs that came from a backup
 * source, as any of them may be something else. They are fetched again, checked, when next played.
 */
internal suspend fun forgetUncheckedSongs(
    marker: Path,
    suppliers: Map<String, SpottyFlyCopy>,
    main: String,
    forget: suspend (trackId: String) -> Unit,
    fileSystem: FileSystem = FileSystem.SYSTEM,
) {
    if (fileSystem.exists(marker)) return
    // No plugin means the listener's own library.
    suppliers.filterValues { it.pluginId != null && it.pluginId != main }.keys.forEach { forget(it) }
    marker.parent?.let(fileSystem::createDirectories)
    fileSystem.write(marker) {}
}
