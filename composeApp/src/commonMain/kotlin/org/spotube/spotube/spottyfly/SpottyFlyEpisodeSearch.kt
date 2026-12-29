/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.time.Instant

/** An episode found by searching, with the podcast it is from. */
internal data class EpisodeFind(val show: Show, val episode: Episode)

private val json = Json { ignoreUnknownKeys = true }
private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

private fun JsonObject.field(name: String): String =
    (get(name) as? JsonPrimitive)?.content?.trim()?.takeIf { it != "null" }.orEmpty()

private fun String.web() = takeIf { it.startsWith("http") }.orEmpty()

/** "2026-12-25T..." written as feeds write a date: "25 Dec 2026"; empty if it isn't one. */
private fun feedDate(iso: String): String {
    val parts = iso.take(10).split('-')
    if (parts.size != 3) return ""
    val month = parts[1].toIntOrNull()?.let { MONTHS.getOrNull(it - 1) } ?: return ""
    return "${parts[2]} $month ${parts[0]}"
}

private fun finds(text: String, list: String, one: (JsonObject) -> EpisodeFind?): List<EpisodeFind> =
    runCatching { (json.parseToJsonElement(text) as JsonObject)[list] as JsonArray }.getOrNull()
        ?.mapNotNull { (it as? JsonObject)?.let(one) }.orEmpty()

/** The answer to Apple's search for episodes. */
internal fun parseAppleEpisodes(text: String): List<EpisodeFind> = finds(text, "results") { o ->
    val feed = o.field("feedUrl").web()
    val url = o.field("episodeUrl").web()
    val name = o.field("collectionName")
    if (feed.isEmpty() || url.isEmpty()) null
    else EpisodeFind(
        // Apple names no author for an episode's podcast, so the podcast's own name stands in.
        Show(name, o.field("artistName").ifEmpty { name }, feed, o.field("artworkUrl600").ifEmpty { o.field("artworkUrl160") }.web()),
        Episode(
            o.field("trackName"), url, (o.field("trackTimeMillis").toLongOrNull() ?: 0) / 1000,
            date = feedDate(o.field("releaseDate")),
            about = plainText(o.field("description").ifEmpty { o.field("shortDescription") }),
        ),
    )
}

/** The answer to Podcast Index's search of episodes. */
internal fun parseIndexEpisodes(text: String): List<EpisodeFind> = finds(text, "items") { o ->
    val feed = o.field("feedUrl").web()
    val url = o.field("enclosureUrl").web()
    val name = o.field("feedTitle")
    if (feed.isEmpty() || url.isEmpty()) null
    else EpisodeFind(
        Show(name, o.field("feedAuthor").ifEmpty { name }, feed, o.field("feedImage").web().ifEmpty { o.field("image").web() }),
        Episode(
            o.field("title"), url, o.field("duration").toLongOrNull() ?: 0,
            date = o.field("datePublished").toLongOrNull()?.takeIf { it > 0 }
                ?.let { feedDate(Instant.fromEpochSeconds(it).toString()) }.orEmpty(),
            about = plainText(o.field("description")),
            season = o.field("season").toIntOrNull()?.coerceAtLeast(0) ?: 0,
            number = o.field("episode").toIntOrNull()?.coerceAtLeast(0) ?: 0,
            bytes = o.field("enclosureLength").toLongOrNull()?.takeIf { it > 100_000 } ?: 0,
        ),
    )
}

private fun words(term: String) = term.split(' ').filter { it.isNotEmpty() }

/** 0 with every word in the name, 1 with them in the name and what is said about it, 2 otherwise. */
private fun strength(episode: Episode, term: String): Int = when {
    words(term).all { episode.title.contains(it, ignoreCase = true) } -> 0
    matches(episode, term) -> 1
    else -> 2
}

/**
 * [answers] taken in turn, without repeats, those with [term] in their names first. Those in an earlier
 * answer win over the same episode in a later one.
 */
internal fun rankFinds(term: String, own: List<EpisodeFind>, answers: List<List<EpisodeFind>>): List<EpisodeFind> {
    // The same file is often given with different counting tails, so the name is compared too.
    fun address(find: EpisodeFind) = find.episode.url.substringAfter("://").substringBefore('?')
    fun name(find: EpisodeFind) = find.show.title.trim().lowercase() + "\n" + find.episode.title.trim().lowercase()
    val addresses = mutableSetOf<String>()
    val names = mutableSetOf<String>()
    val turns = (0 until (answers.maxOfOrNull { it.size } ?: 0)).flatMap { at -> answers.mapNotNull { it.getOrNull(at) } }
    return (own + turns).filter { find ->
        val new = address(find) !in addresses && name(find) !in names
        if (new) {
            addresses += address(find)
            names += name(find)
        }
        new
    }.sortedBy { strength(it.episode, term) }
}

private const val BEFORE = 30
private const val AFTER = 60

/** The words around [term] in what is said about an episode, where its name doesn't show the match; else empty. */
internal fun snippet(episode: Episode, term: String): String {
    val word = words(term).firstOrNull { !episode.title.contains(it, ignoreCase = true) } ?: return ""
    val about = episode.about.replace('\n', ' ')
    val at = about.indexOf(word, ignoreCase = true)
    if (at < 0) return ""
    var from = (at - BEFORE).coerceAtLeast(0)
    // Not starting in the middle of a word.
    if (from > 0) from = about.indexOf(' ', from).takeIf { it in from until at }?.plus(1) ?: from
    var to = (at + word.length + AFTER).coerceAtMost(about.length)
    if (to < about.length) to = about.lastIndexOf(' ', to).takeIf { it >= at + word.length } ?: to
    return (if (from > 0) "…" else "") + about.substring(from, to).trim() + (if (to < about.length) "…" else "")
}
