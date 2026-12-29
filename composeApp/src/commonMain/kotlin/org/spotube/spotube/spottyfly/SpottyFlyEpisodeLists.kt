/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

/** A run of episodes under one heading: a series, a year, or (both null and empty) everything. */
internal data class EpisodeGroup(val season: Int, val year: String, val episodes: List<Episode>)

private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

/** "25 Dec 2026" as a number that sorts by date; 0 if it isn't one. */
internal fun dateKey(date: String): Int {
    val parts = date.split(' ')
    if (parts.size != 3) return 0
    val day = parts[0].toIntOrNull() ?: return 0
    val month = MONTHS.indexOf(parts[1].take(3).lowercase()) + 1
    val year = parts[2].toIntOrNull() ?: return 0
    return if (month == 0) 0 else year * 10_000 + month * 100 + day
}

/** Fewer than this need no dividing by year. */
private const val WORTH_DIVIDING = 20

/**
 * [episodes], already newest or oldest first as wanted, under their series; where the feed numbers none,
 * a long list goes under years instead.
 */
internal fun groupEpisodes(episodes: List<Episode>, oldestFirst: Boolean): List<EpisodeGroup> {
    if (episodes.any { it.season > 0 }) {
        val series = episodes.groupBy { it.season }.map { (season, list) -> EpisodeGroup(season, "", list) }
        val numbered = series.filter { it.season > 0 }
            .let { list -> if (oldestFirst) list.sortedBy { it.season } else list.sortedByDescending { it.season } }
        // Trailers and specials have no series, so they go at the end.
        return numbered + series.filter { it.season == 0 }
    }
    val years = episodes.groupBy { dateKey(it.date).let { key -> if (key == 0) "" else (key / 10_000).toString() } }
    return if (episodes.size > WORTH_DIVIDING && years.size > 1) years.map { (year, list) -> EpisodeGroup(0, year, list) }
    else listOf(EpisodeGroup(0, "", episodes))
}

/** Whether every word of [term] is somewhere in the episode's name or what is said about it. */
internal fun matches(episode: Episode, term: String): Boolean =
    term.split(' ').filter { it.isNotEmpty() }
        .all { episode.title.contains(it, ignoreCase = true) || episode.about.contains(it, ignoreCase = true) }

/** What a feed says, without its web page markings. */
internal fun plainText(html: String): String = unescape(
    html.replace(Regex("<(br|/p|/li|/div|/h\\d)\\b[^>]*>", RegexOption.IGNORE_CASE), "\n")
        .replace(Regex("<li\\b[^>]*>", RegexOption.IGNORE_CASE), "• ")
        .replace(Regex("<[^>]*>"), ""),
).replace(Regex("[ \\t\\u00a0]+"), " ").replace(Regex(" ?\\n[\\n ]*\\n ?"), "\n\n").trim()

/** About 128 kbps, for feeds that don't say how big their files are. */
private const val BYTES_A_SECOND = 16_000L

/** Roughly what saving these would take. */
internal fun roughBytes(episodes: List<Episode>): Long =
    episodes.sumOf { if (it.bytes > 0) it.bytes else it.seconds * BYTES_A_SECOND }

/** As many as are put in the player at once. */
private const val QUEUE_MOST = 500
private const val QUEUE_BEFORE = 100

/** Which of [size] to queue when starting at [at]: a long archive is too much to put in all at once. */
internal fun queueWindow(size: Int, at: Int): IntRange {
    if (size <= QUEUE_MOST) return 0 until size
    val from = (at - QUEUE_BEFORE).coerceIn(0, size - QUEUE_MOST)
    return from until from + QUEUE_MOST
}

/** A saved one as it was listed. */
internal fun Kept.episode() = Episode(title, url, seconds, date, about = about, season = season, number = number, bytes = bytes)
