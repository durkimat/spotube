/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import kotlin.random.Random
import org.jetbrains.compose.resources.StringResource
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import spotube.composeapp.generated.resources.*

/** A song the DJ may play, with what is known about the listener and it. */
internal data class DjSong(
    val track: MetadataTrack,
    val plays: Int = 0,
    val lastAt: Long = 0,
    val liked: Boolean = false,
    /** The hours of the day it has been heard at. */
    val hours: List<Int> = emptyList(),
)

/** The DJ's ideas for a run of songs. [key] names its lines. */
internal enum class DjTheme(val key: String, val label: StringResource) {
    Favourites("favourites", Res.string.spottyfly_dj_favourites),
    Forgotten("forgotten", Res.string.spottyfly_dj_forgotten),
    Liked("liked", Res.string.spottyfly_dj_liked),
    Spotlight("spotlight", Res.string.spottyfly_dj_spotlight),
    Versus("versus", Res.string.spottyfly_dj_versus),
    Letter("letter", Res.string.spottyfly_dj_letter),
    Word("word", Res.string.spottyfly_dj_word),
    Short("short", Res.string.spottyfly_dj_short),
    Long("long", Res.string.spottyfly_dj_long),
    OneWord("oneword", Res.string.spottyfly_dj_oneword),
    Numbers("numbers", Res.string.spottyfly_dj_numbers),
    Once("once", Res.string.spottyfly_dj_once),
    Unheard("unheard", Res.string.spottyfly_dj_unheard),
    Chain("chain", Res.string.spottyfly_dj_chain),
    Brackets("brackets", Res.string.spottyfly_dj_brackets),
    Hour("hour", Res.string.spottyfly_dj_hour),
    Wildcard("wildcard", Res.string.spottyfly_dj_wildcard),
    /** Songs from a source that the listener doesn't have yet; made by the DJ itself, as it needs a connection. */
    Fresh("fresh", Res.string.spottyfly_dj_fresh),
    // Asked for by the listener, never the DJ's own idea.
    /** What they asked for in their own words, chosen by the AI they set up. */
    Asked("asked", Res.string.spottyfly_dj_asked),
    Older("older", Res.string.spottyfly_dj_older),
    Newer("newer", Res.string.spottyfly_dj_newer),
    Livelier("livelier", Res.string.spottyfly_dj_livelier),
    Chilled("chilled", Res.string.spottyfly_dj_chilled),
    More("more", Res.string.spottyfly_dj_more),
}

/** What the listener can ask for, which holds until they ask for something else. */
internal enum class DjMood(val theme: DjTheme) {
    Older(DjTheme.Older), Newer(DjTheme.Newer), Livelier(DjTheme.Livelier), Chilled(DjTheme.Chilled), More(DjTheme.More),
}

internal data class DjRun(val theme: DjTheme, val songs: List<DjSong>, val values: Map<String, String> = emptyMap())

internal const val DJ_RUN = 4
private const val DJ_FEWEST = 3
private const val DAY = 86_400_000L

private val WORDS = listOf(
    "love", "night", "time", "heart", "day", "dream", "fire", "rain", "blue", "dance", "home", "girl", "boy", "man",
    "world", "baby", "light", "sun", "moon", "summer", "black", "red", "gold", "life", "soul", "river", "road", "star",
)

/** A title as it would be said: without what is in brackets or says which pressing it is. */
internal fun spokenTitle(title: String): String {
    val bare = title.replace(Regex("""\s*[(\[][^)\]]*[)\]]"""), "")
        .replace(Regex("""\s+-\s+.*(remaster|version|edit|mix|live|mono|stereo).*$""", RegexOption.IGNORE_CASE), "")
        .trim()
    return bare.ifEmpty { title }
}

private val DjSong.artist: String get() = track.artists.firstOrNull()?.name.orEmpty()
private val DjSong.said: String get() = spokenTitle(track.title)
private fun words(text: String) = text.lowercase().split(Regex("[^\\p{L}\\p{N}']+")).filter { it.isNotEmpty() }

/** Songs for one idea, or null when the library can't make it. */
private fun songsFor(theme: DjTheme, pool: List<DjSong>, now: Long, hour: Int, random: Random): DjRun? {
    fun of(songs: List<DjSong>, values: Map<String, String> = emptyMap()): DjRun? {
        // One song a title, so that two pressings of it don't share a run.
        val chosen = songs.shuffled(random).distinctBy { it.said.lowercase() }.take(DJ_RUN)
        return if (chosen.size < DJ_FEWEST) null else DjRun(theme, chosen, values)
    }
    fun artists(fewest: Int) = pool.filter { it.artist.isNotBlank() }.groupBy { it.artist }.filterValues { it.size >= fewest }
    return when (theme) {
        DjTheme.Favourites -> of(pool.filter { it.plays >= 2 }.sortedByDescending { it.plays }.take(40))
        DjTheme.Forgotten -> of(pool.filter { it.plays >= 2 && now - it.lastAt > 60 * DAY })
        DjTheme.Liked -> of(pool.filter { it.liked })
        DjTheme.Spotlight -> artists(DJ_FEWEST).entries.toList().randomOrNull(random)
            ?.let { (name, songs) -> of(songs, mapOf("artist" to name)) }
        DjTheme.Versus -> artists(2).entries.shuffled(random).take(2).takeIf { it.size == 2 }?.let { (one, two) ->
            val first = one.value.shuffled(random).take(2)
            val second = two.value.shuffled(random).take(2)
            DjRun(theme, listOf(first[0], second[0], first[1], second[1]), mapOf("artist" to one.key, "artist2" to two.key))
        }
        DjTheme.Letter -> pool.groupBy { it.said.firstOrNull()?.uppercaseChar() }
            .filter { (letter, songs) -> letter?.isLetter() == true && songs.size >= DJ_RUN }
            .entries.toList().randomOrNull(random)?.let { (letter, songs) -> of(songs, mapOf("letter" to letter.toString())) }
        DjTheme.Word -> WORDS.shuffled(random).firstNotNullOfOrNull { word ->
            of(pool.filter { word in words(it.said) }, mapOf("word" to word))
        }
        DjTheme.Short -> of(pool.filter { it.track.durationMs in 30_000L until 180_000L })
        DjTheme.Long -> of(pool.filter { it.track.durationMs > 330_000L })
        DjTheme.OneWord -> of(pool.filter { words(it.said).size == 1 })
        DjTheme.Numbers -> of(pool.filter { song -> song.said.any { it.isDigit() } })
        DjTheme.Once -> of(pool.filter { it.plays == 1 })
        DjTheme.Unheard -> of(pool.filter { it.plays == 0 })
        DjTheme.Chain -> chain(pool, random)?.let { DjRun(theme, it) }
        DjTheme.Brackets -> of(pool.filter { '(' in it.track.title })
        DjTheme.Hour -> of(pool.filter { song -> song.hours.count { kotlin.math.abs(it - hour) <= 1 } >= 2 })
        DjTheme.Wildcard -> of(pool)
        // Made on request, by [moodRun].
        DjTheme.Asked, DjTheme.Fresh, DjTheme.Older, DjTheme.Newer, DjTheme.Livelier, DjTheme.Chilled, DjTheme.More -> null
    }
}

/** Each title starting with the letter the one before ends with. */
private fun chain(pool: List<DjSong>, random: Random): List<DjSong>? {
    fun first(song: DjSong) = song.said.firstOrNull { it.isLetterOrDigit() }?.lowercaseChar()
    fun last(song: DjSong) = song.said.lastOrNull { it.isLetterOrDigit() }?.lowercaseChar()
    val starting = pool.shuffled(random).groupBy(::first)
    for (start in pool.shuffled(random).take(30)) {
        val found = mutableListOf(start)
        while (found.size < DJ_RUN) {
            val next = starting[last(found.last())]?.firstOrNull { song -> found.none { it.said.equals(song.said, true) } }
                ?: break
            found += next
        }
        if (found.size >= DJ_FEWEST) return found
    }
    return null
}

/**
 * The next run: an idea not used lately, with songs not played lately in this session. Null when there is too little
 * to make anything of.
 */
internal fun djRun(
    pool: List<DjSong>, recentThemes: List<DjTheme>, played: Set<String>, now: Long, hour: Int, random: Random,
): DjRun? {
    val unplayed = pool.filter { it.track.id !in played }
    val from = if (unplayed.size >= DJ_RUN) unplayed else pool
    // The plain lucky dip is kept rarer than the ideas, and last when nothing else can be made.
    val asked = DjMood.entries.map { it.theme } + DjTheme.Asked
    val ideas = DjTheme.entries.filter { it != DjTheme.Fresh && it != DjTheme.Wildcard && it !in asked }
    val order = (ideas.filterNot { it in recentThemes }.shuffled(random) + ideas.filter { it in recentThemes }.shuffled(random))
        .toMutableList()
    order.add(random.nextInt(3, 8).coerceAtMost(order.size), DjTheme.Wildcard)
    return order.firstNotNullOfOrNull { songsFor(it, from, now, hour, random) }
}

internal fun releaseYear(track: MetadataTrack): Int? =
    track.album?.releaseDate?.take(4)?.toIntOrNull()?.takeIf { it in 1900..2100 }

/** Half and double time feel alike, so tempos are compared within one octave. */
internal fun feltTempo(bpm: Double): Double {
    var felt = bpm
    while (felt in 1.0..<70.0) felt *= 2
    while (felt > 160.0) felt /= 2
    return felt
}

/**
 * A run for what was asked, going by [current], the song playing. [tempos] holds the measured songs by id. Null when
 * not enough is known to do it: a release date for older and newer, a measured tempo for livelier and chilled.
 */
internal fun moodRun(
    mood: DjMood, pool: List<DjSong>, current: MetadataTrack?, played: Set<String>, tempos: Map<String, Double>,
    random: Random,
): DjRun? {
    val others = pool.filter { it.track.id != current?.id }
    fun <T : Comparable<T>> beyond(value: (MetadataTrack) -> T?, fits: (T, T) -> Boolean): List<DjSong> {
        val known = others.mapNotNull { value(it.track) }.sorted()
        val from = current?.let(value) ?: known.getOrNull(known.size / 2) ?: return emptyList()
        return others.filter { song -> value(song.track)?.let { fits(it, from) } == true }
    }
    val fitting = when (mood) {
        DjMood.Older -> beyond(::releaseYear) { it, from -> it < from }
        DjMood.Newer -> beyond(::releaseYear) { it, from -> it > from }
        DjMood.Livelier -> beyond({ track -> tempos[track.id]?.let(::feltTempo) }) { it, from -> it >= from + 5 }
        DjMood.Chilled -> beyond({ track -> tempos[track.id]?.let(::feltTempo) }) { it, from -> it <= from - 5 }
        DjMood.More -> {
            val by = current?.artists?.firstOrNull()?.name
            val year = current?.let(::releaseYear)
            others.filter { song ->
                (by != null && song.artist == by) ||
                    (year != null && releaseYear(song.track)?.let { kotlin.math.abs(it - year) <= 2 } == true)
            }
        }
    }
    val unplayed = fitting.filter { it.track.id !in played }
    val chosen = (if (unplayed.size >= DJ_RUN) unplayed else fitting)
        .shuffled(random).distinctBy { it.said.lowercase() }.take(DJ_RUN)
    return if (chosen.size < 2) null else DjRun(mood.theme, chosen, mapOf("artist" to current?.artists?.firstOrNull()?.name.orEmpty()))
}
