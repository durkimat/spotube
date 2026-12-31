/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import co.touchlab.kermit.Logger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import kotlin.math.min
import kotlin.time.Duration.Companion.days

internal const val HOME_TILES = "tiles"
internal const val HOME_RECENTS = "recents"
internal const val HOME_FOR_YOU = "foryou"
/** The single block of the services' rows that build 98 had. Only read, to carry a layout over. */
internal const val HOME_SUGGESTIONS = "suggestions"
internal const val HOME_FEATURED = "featured"
internal const val HOME_NEW = "new"
internal const val HOME_CHARTS = "charts"
internal const val HOME_MOODS = "moods"
internal const val HOME_RADIO = "radio"
internal const val HOME_OTHER = "other"
/** The sections made of the services' rows, "For you" apart. */
internal val HOME_GROUPS = listOf(HOME_FEATURED, HOME_NEW, HOME_CHARTS, HOME_MOODS, HOME_RADIO, HOME_OTHER)
private const val CATEGORY = "cat:"
private const val MADE = "own:"

internal fun ownSection(name: String) = MADE + name
internal fun ownName(section: String): String? = section.takeIf { it.startsWith(MADE) }?.removePrefix(MADE)

/** True of a section the services' rows can be dragged into. */
internal fun takesRows(section: String) = section == HOME_FOR_YOU || section in HOME_GROUPS || ownName(section) != null

internal fun categorySection(name: String) = CATEGORY + name
internal fun categoryOf(section: String): String? = section.takeIf { it.startsWith(CATEGORY) }?.removePrefix(CATEGORY)

/** How the listener has arranged Home. Categories and rows go by name, so no one service owns them. */
@Serializable
internal data class HomeLayout(
    val order: List<String> = emptyList(),
    val hidden: Set<String> = emptySet(),
    val categories: List<String> = emptyList(),
    /** Titles of suggestion rows hidden in build 98. */
    val hiddenRows: Set<String> = emptySet(),
    /** Rows the listener has unticked, and rows moved, each by [rowKey]. */
    val rowsOff: Set<String> = emptySet(),
    val moved: Map<String, String> = emptyMap(),
    /** Sections of the listener's own. */
    val own: List<String> = emptyList(),
    /** "Other" is off until asked for. */
    val showOther: Boolean = false,
)

internal fun shows(layout: HomeLayout, section: String): Boolean =
    section !in layout.hidden && (section != HOME_OTHER || layout.showOther)

/** A layout of build 98, with its one block of suggestions, as one of groups. */
internal fun upgraded(layout: HomeLayout): HomeLayout {
    if (HOME_SUGGESTIONS !in layout.order && HOME_SUGGESTIONS !in layout.hidden) return layout
    val order = layout.order.flatMap { if (it == HOME_SUGGESTIONS) HOME_GROUPS else listOf(it) }
    val hidden = if (HOME_SUGGESTIONS in layout.hidden) layout.hidden - HOME_SUGGESTIONS + HOME_GROUPS else layout.hidden
    return layout.copy(order = order, hidden = hidden)
}

/** Every section there is, in the listener's order. One never placed goes beside its usual neighbour. */
internal fun homeSections(layout: HomeLayout): List<String> {
    val all = listOf(HOME_TILES, HOME_RECENTS, HOME_FOR_YOU) + layout.categories.map(::categorySection) +
        (HOME_GROUPS - HOME_OTHER) + layout.own.map(::ownSection) + HOME_OTHER
    val placed = layout.order.filter { it in all }.distinct().toMutableList()
    all.forEach { section ->
        if (section in placed) return@forEach
        // Beside what it stands next to to begin with.
        val before = all.drop(all.indexOf(section) + 1).firstOrNull { it in placed }
        if (before == null) placed.add(section) else placed.add(placed.indexOf(before), section)
    }
    return placed
}

/** Names that end differently each time, so that only their start says what they are. */
private val STARTS = listOf("more like", "similar to", "made for", "soundtrack your")

/** What a row is remembered by: its service, and its name or the unchanging start of it. */
internal fun rowKey(source: String, title: String, featured: Boolean = false): String {
    val name = title.trim().lowercase()
    val pattern = if (featured) "featured" else STARTS.firstOrNull { name.startsWith(it) }?.let { "$it *" } ?: name
    return "$source|$pattern"
}

private fun words(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)

/** Home has its own of these. */
private val ownAlready = words("recently played|jump back in|forgotten favou?rites")
private val usual = listOf(
    HOME_FOR_YOU to words("""made for|\bmix(es|ed)?\b|daily discover|soundtrack your|daylist"""),
    HOME_RADIO to words("""radio|station|^more like|^similar to"""),
    HOME_MOODS to words("""mood|new year|\bnye\b|christmas|^pop$"""),
    HOME_NEW to words("""new release|new (&|and) hot|artists to watch"""),
    HOME_CHARTS to words("""chart|\btop \d+|trending|popular"""),
    HOME_FEATURED to words("""featured|albums for you|curated by|from the community"""),
)

/** Where a row belongs until the listener says otherwise; null for one that isn't shown. */
internal fun usualSection(title: String, featured: Boolean = false): String? = when {
    featured -> HOME_FEATURED
    ownAlready.containsMatchIn(title) -> null
    else -> usual.firstOrNull { it.second.containsMatchIn(title.trim()) }?.first ?: HOME_OTHER
}

/** Where a row is now, counting a section of the listener's own that has since been removed as not moved. */
internal fun sectionOfRow(layout: HomeLayout, source: String, title: String, featured: Boolean = false): String? {
    val usual = usualSection(title, featured) ?: return null
    val moved = layout.moved[rowKey(source, title, featured)]
    return moved?.takeIf { ownName(it) == null || ownName(it) in layout.own } ?: usual
}

internal fun rowOn(layout: HomeLayout, source: String, title: String, featured: Boolean = false): Boolean =
    rowKey(source, title, featured) !in layout.rowsOff && (if (featured) "featured" else title) !in layout.hiddenRows

/** [list] with what is at [from] moved to [to]. */
internal fun <T> moved(list: List<T>, from: Int, to: Int): List<T> =
    if (from !in list.indices || to !in list.indices || from == to) list
    else list.toMutableList().apply { add(to, removeAt(from)) }

internal class SpottyFlyHomeStore(
    dir: Path,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
    /** What to start from, the first time: the categories and the choice made before there was a layout. */
    start: () -> HomeLayout = { HomeLayout() },
) {
    private val file = dir / "home.json"
    private val json = Json { ignoreUnknownKeys = true }
    private val _layout = MutableStateFlow(
        upgraded(
            runCatching { json.decodeFromString(HomeLayout.serializer(), fileSystem.read(file) { readUtf8() }) }
                .getOrElse { start() }
        )
    )
    val layout: StateFlow<HomeLayout> = _layout.asStateFlow()

    fun show(section: String, shown: Boolean) = keep {
        it.copy(
            hidden = if (shown) it.hidden - section else it.hidden + section,
            showOther = if (section == HOME_OTHER) shown else it.showOther,
        )
    }

    fun arrange(order: List<String>) = keep { it.copy(order = order) }

    fun toggleCategory(name: String) = keep { held ->
        val there = held.categories.firstOrNull { it.equals(name, ignoreCase = true) }
        if (there == null) held.copy(categories = held.categories + name)
        else categorySection(there).let {
            held.copy(categories = held.categories - there, order = held.order - it, hidden = held.hidden - it)
        }
    }

    /** Ticks or unticks a row. [titles] are its names, for one hidden in build 98. */
    fun tickRow(key: String, titles: List<String>, on: Boolean) = keep {
        if (on) it.copy(rowsOff = it.rowsOff - key, hiddenRows = it.hiddenRows - titles.toSet())
        else it.copy(rowsOff = it.rowsOff + key)
    }

    /** Puts a row in [section]; [usual] is where it would be anyway, which needs no remembering. */
    fun moveRow(key: String, section: String, usual: String) =
        keep { it.copy(moved = if (section == usual) it.moved - key else it.moved + (key to section)) }

    /** False when there is one of that name already, or no name. */
    fun addSection(name: String): Boolean {
        val wanted = name.trim()
        if (wanted.isEmpty() || _layout.value.own.any { it.equals(wanted, ignoreCase = true) }) return false
        keep { it.copy(own = it.own + wanted) }
        return true
    }

    /** Its rows go back to where they usually are. */
    fun removeSection(name: String) = keep { held ->
        val section = ownSection(name)
        held.copy(
            own = held.own - name, order = held.order - section, hidden = held.hidden - section,
            moved = held.moved.filterValues { it != section },
        )
    }

    private fun keep(change: (HomeLayout) -> HomeLayout) {
        val next = change(_layout.value)
        if (next == _layout.value) return
        _layout.value = next
        runCatching {
            file.parent?.let(fileSystem::createDirectories)
            fileSystem.write(file) { writeUtf8(json.encodeToString(HomeLayout.serializer(), next)) }
        }.onFailure { Logger.withTag("SpottyFly").w(it) { "Couldn't save the layout of Home" } }
    }
}

/**
 * How far to scroll each second while a section is dragged with the finger at [finger] in a view from [top] to
 * [bottom]: nothing away from the edges, slowly on entering one, faster nearer it, and never beyond [most].
 */
internal fun edgeScrollSpeed(finger: Float, top: Float, bottom: Float, edge: Float, most: Float): Float {
    if (edge <= 0f || bottom <= top) return 0f
    val zone = min(edge, (bottom - top) / 3)
    val up = ((top + zone - finger) / zone).coerceIn(0f, 1f)
    val down = ((finger - (bottom - zone)) / zone).coerceIn(0f, 1f)
    return most * (down * down - up * up)
}

/** Interleaved: the first of each, then the second of each, and so on. */
internal fun <T> inTurn(lists: List<List<T>>): List<T> {
    val longest = lists.maxOfOrNull { it.size } ?: return emptyList()
    return (0 until longest).flatMap { at -> lists.mapNotNull { it.getOrNull(at) } }
}

private val videos = Regex("""\bvideos?\b""", RegexOption.IGNORE_CASE)

/** A row of videos has no place in an app that only plays sound. */
internal fun isVideoRow(title: String) = videos.containsMatchIn(title)

private const val TILES = 8

/**
 * The tiles: Liked Songs, what is pinned, what is played most often, then (until there is enough to count)
 * what was played lately and the library's own lists.
 */
internal fun <T> homeTiles(liked: T, pinned: List<T>, most: List<T>, recent: List<T>, library: List<T>, key: (T) -> Any): List<T> =
    (listOf(liked) + pinned + most + recent + library).distinctBy(key).take(TILES)

private val NOT_SINCE = 60.days
private const val OFTEN = 3
private const val FEWEST = 5
private const val MIX_MOST = 50
private const val ARTIST_PLAYS = 5
private const val ARTIST_MIXES = 2

/** Songs played often once and not for two months; none until there are enough to make a mix. */
internal fun notHeardLately(history: History, now: Long): List<MetadataTrack> {
    val since = now - NOT_SINCE.inWholeMilliseconds
    val found = history.plays.groupBy { it.song }.mapNotNull { (id, plays) ->
        val track = history.songs[id]?.track ?: return@mapNotNull null
        if (plays.size < OFTEN || plays.any { it.at > since }) null else track to plays.size
    }.sortedByDescending { it.second }.map { it.first }.take(MIX_MOST)
    return if (found.size < FEWEST) emptyList() else found
}

/** A name and the songs of theirs that were heard, to start "More like …" from. */
internal data class ArtistSeed(val artist: String, val songs: List<MetadataTrack>)

/** The artists played most in the last two months. Radio isn't counted: the station chose it. */
internal fun favouriteArtists(history: History, now: Long): List<ArtistSeed> {
    val since = now - NOT_SINCE.inWholeMilliseconds
    val heard = history.plays.filter { it.at > since && it.station.isEmpty() }
        .mapNotNull { history.songs[it.song]?.track }
    return heard.filter { it.artists.isNotEmpty() }.groupBy { it.artists.first().name }
        .filter { it.value.size >= ARTIST_PLAYS }
        .entries.sortedByDescending { it.value.size }.take(ARTIST_MIXES)
        .map { (artist, songs) -> ArtistSeed(artist, songs.distinctBy { it.id }.take(5)) }
}
