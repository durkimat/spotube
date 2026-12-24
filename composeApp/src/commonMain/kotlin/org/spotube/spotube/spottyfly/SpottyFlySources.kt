/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import kotlinx.coroutines.sync.Mutex
import okio.FileSystem
import okio.Path
import okio.SYSTEM
import org.spotube.spotube.core.zipline.PluginService
import kotlin.time.Clock

/** A place in the user's list of music sources. */
data class SpottyFlySource(val id: String, val on: Boolean)

/** What one source offered for a song. */
internal class SpottyFlyOffer<T>(val value: T, val rank: SpottyFlyRank, val pluginId: String)

/**
 * Which sources to ask for a song, and whose answer to use: the quality asked for comes first,
 * and the user's order decides between sources that are equal on that.
 */
class SpottyFlySources(
    private val saved: () -> List<SpottyFlySource>?,
    private val backups: () -> List<String>,
    private val services: suspend (List<String>) -> List<PluginService>,
    private val levelFor: (download: Boolean) -> SpottyFlyLevel,
    /** Whether a cached song may be fetched afresh: only with a free, working connection. */
    private val mayRefetch: () -> Boolean = { false },
    dir: Path? = null,
    val offline: () -> Boolean = { false },
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val lock = kotlinx.atomicfu.locks.SynchronizedObject()
    /** Track id to the sources whose audio for it was refused, and when. */
    private val refused = HashMap<String, Map<String, Long>>()
    private val used = HashMap<String, String>()
    /** Songs whose version the user picked by hand, on the main source. */
    private val pinned = HashSet<String>()
    private val remembered = HashMap<Any, Pair<String, Int>>()
    private val resolved = HashMap<String, SpottyFlyLevel>()
    private val resolving = HashMap<String, Mutex>()
    private val levelsFile = dir?.let { it / "cached_levels" }
    private val cached: HashMap<String, SpottyFlyLevel> = loadLevels()

    fun level(download: Boolean) = levelFor(download)

    /** The sources that are switched on, in order. The one picked on the plugins page leads. */
    suspend fun candidates(trackId: String, main: PluginService): List<PluginService> {
        if (kotlinx.atomicfu.locks.synchronized(lock) { trackId in pinned }) return listOf(main)
        val on = saved()?.filter { it.on }?.map { it.id } ?: backups()
        val others = on.filter { it != main.pluginId }
        return listOf(main) + if (others.isEmpty()) emptyList() else services(others)
    }

    /** One resolution per song at a time: the player and the preloader often ask together. */
    fun turnFor(trackId: String): Mutex = kotlinx.atomicfu.locks.synchronized(lock) {
        resolving.getOrPut(trackId) { Mutex() }
    }

    /** Asks [candidates] in turn until one meets the level, and otherwise takes the best offer. */
    internal suspend fun <T> choose(
        trackId: String,
        level: SpottyFlyLevel,
        candidates: List<PluginService>,
        ask: suspend (PluginService) -> SpottyFlyOffer<T>?,
    ): SpottyFlyOffer<T>? {
        val bad = kotlinx.atomicfu.locks.synchronized(lock) {
            refused[trackId].orEmpty().filterValues { now() - it < MEMORY_MILLIS }.keys
        }
        val key = Triple(trackId, level, candidates.map { it.pluginId })
        val asked = HashMap<String, SpottyFlyOffer<T>?>()
        // Whoever answered last time, so a replay doesn't go round them all again.
        kotlinx.atomicfu.locks.synchronized(lock) { remembered[key] }?.let { (pluginId, tier) ->
            val source = candidates.firstOrNull { it.pluginId == pluginId }
            if (source != null && pluginId !in bad) {
                val offer = ask(source).also { asked[pluginId] = it }
                if (offer != null && offer.rank.tier <= tier) return took(trackId, level, key, offer)
            }
        }
        var best: SpottyFlyOffer<T>? = null
        fun standing(offer: SpottyFlyOffer<T>) = (if (offer.pluginId in bad) 10 else 0) + offer.rank.tier
        for (source in candidates) {
            val id = source.pluginId
            val offer = (if (id in asked) asked[id] else ask(source)) ?: continue
            // Only strictly better beats an earlier source.
            if (best == null || standing(offer) < standing(best)) best = offer
            if (standing(offer) == 0) break
        }
        return best?.let { took(trackId, level, key, it) }
    }

    private fun <T> took(trackId: String, level: SpottyFlyLevel, key: Any, offer: SpottyFlyOffer<T>): SpottyFlyOffer<T> {
        kotlinx.atomicfu.locks.synchronized(lock) {
            used[trackId] = offer.pluginId
            resolved[trackId] = level
            remembered[key] = offer.pluginId to offer.rank.tier
        }
        return offer
    }

    /** The audio last supplied for [trackId] couldn't be fetched: prefer another source next time. */
    fun failed(trackId: String) = kotlinx.atomicfu.locks.synchronized(lock) {
        val last = used.remove(trackId) ?: return@synchronized
        refused[trackId] = refused[trackId].orEmpty() + (last to now())
    }

    /** The user chose a version of this song by hand, so use that. */
    fun pin(trackId: String) = kotlinx.atomicfu.locks.synchronized(lock) {
        pinned += trackId
        used -= trackId
        refused -= trackId
    }

    /** A song has just been stored in the cache. */
    fun stored(trackId: String) = kotlinx.atomicfu.locks.synchronized(lock) {
        val level = resolved[trackId] ?: return@synchronized
        cached[trackId] = level
        val file = levelsFile ?: return@synchronized
        fileSystem.createDirectories(file.parent!!)
        fileSystem.write(file) { writeUtf8(cached.entries.joinToString("\n") { "${it.key} ${it.value.name}" }) }
    }

    /** True if the cached copy of this song was fetched at a lower level than now wanted. */
    fun isCachedBelow(trackId: String): Boolean {
        if (!mayRefetch()) return false
        // Anything cached before levels were noted was fetched at the old setting, about High.
        val had = kotlinx.atomicfu.locks.synchronized(lock) { cached[trackId] } ?: SpottyFlyLevel.High
        return levelFor(false) > had
    }

    private fun loadLevels(): HashMap<String, SpottyFlyLevel> {
        val levels = HashMap<String, SpottyFlyLevel>()
        val file = levelsFile ?: return levels
        if (!fileSystem.exists(file)) return levels
        fileSystem.read(file) { readUtf8() }.lines().forEach { line ->
            val level = SpottyFlyLevel.entries.firstOrNull { it.name == line.substringAfterLast(' ') }
            if (level != null) levels[line.substringBeforeLast(' ')] = level
        }
        return levels
    }

    private companion object {
        const val MEMORY_MILLIS = 30 * 60_000L
    }
}
