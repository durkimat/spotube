/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.cancel
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import okio.FileSystem
import okio.Path
import okio.SYSTEM
import org.spotube.spotube.core.zipline.PluginService
import kotlin.time.Clock

enum class SpottyFlyOutcome { Asking, Found, Nothing, Slow, Failed }

data class SpottyFlyTried(val pluginId: String, val outcome: SpottyFlyOutcome)

/** A place in the user's list of music sources. */
data class SpottyFlySource(val id: String, val on: Boolean)

/** Somewhere a song can be asked for: a plugin, or with no [plugin] the listener's own HolyArrs. */
class SpottyFlySupplier(val id: String, val plugin: PluginService?)

/**
 * [plugins], which are in order, with HolyArrs where the listener put it in [saved]. Until they
 * have, it is [first] and on, or else last and off.
 */
internal fun placeHolyArrs(
    plugins: List<SpottyFlySource>, saved: List<SpottyFlySource>?, first: Boolean,
): List<SpottyFlySource> {
    val at = saved?.indexOfFirst { it.id == HOLYARRS_ID } ?: -1
    if (saved == null || at < 0) return SpottyFlySource(HOLYARRS_ID, first).let { if (first) listOf(it) + plugins else plugins + it }
    val before = saved.take(at).count { one -> plugins.any { it.id == one.id } }
    return plugins.take(before) + saved[at] + plugins.drop(before)
}

/** What one source offered for a song. */
internal class SpottyFlyOffer<T>(val value: T, val rank: SpottyFlyRank, val pluginId: String)

/** The copy of a song in use: from which source, and how good. No source means a download. */
data class SpottyFlyCopy(val pluginId: String?, val kbps: Int?, val codec: String? = null) {
    val lossless get() = pluginId != null && kbps == null
}

/** How long a source may say nothing before the next is asked alongside it. */
private const val PATIENCE_MILLIS = 5_000L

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
    /** Whether the listener has set up a HolyArrs of their own. */
    private val holyArrs: () -> Boolean = { false },
    dir: Path? = null,
    val offline: () -> Boolean = { false },
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    /** How a source did with a song, for its status light. */
    private val heard: (String, Boolean) -> Unit = { _, _ -> },
) {
    private val lock = kotlinx.atomicfu.locks.SynchronizedObject()

    /** For the listener: who has been asked for each recent song, and what came of it. */
    val tried = MutableStateFlow<Map<String, List<SpottyFlyTried>>>(emptyMap())

    fun note(trackId: String, pluginId: String, outcome: SpottyFlyOutcome) = tried.update { all ->
        if (outcome == SpottyFlyOutcome.Failed) heard(pluginId, false)
        if (outcome == SpottyFlyOutcome.Found || outcome == SpottyFlyOutcome.Nothing) heard(pluginId, true)
        val list = all[trackId].orEmpty()
        val now = if (list.any { it.pluginId == pluginId }) {
            list.map { if (it.pluginId == pluginId) SpottyFlyTried(pluginId, outcome) else it }
        } else list + SpottyFlyTried(pluginId, outcome)
        (all - trackId + (trackId to now)).entries.toList().takeLast(20).associate { it.key to it.value }
    }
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

    /** What downloads do about songs that only come in lossless. Set by whoever builds this. */
    var lossless: () -> SpottyFlyLossless = { SpottyFlyLossless.Convert }

    /** The sources that are switched on, in order. The one picked on the plugins page leads. */
    suspend fun candidates(trackId: String, main: PluginService): List<SpottyFlySupplier> {
        if (kotlinx.atomicfu.locks.synchronized(lock) { trackId in pinned }) {
            return listOf(SpottyFlySupplier(main.pluginId, main))
        }
        val all = everyone(main)
        // Picked from HolyArrs' own list, so it has the very song, where the others could only guess at it.
        return if (ofHolyArrs(trackId)) all.sortedByDescending { it.id == HOLYARRS_ID } else all
    }

    /** The main source and every other one switched on, in the user's order. */
    suspend fun everyone(main: PluginService): List<SpottyFlySupplier> {
        val listed = saved()
        val on = listed?.filter { it.on }?.map { it.id } ?: backups()
        val others = on.filter { it != main.pluginId && it != HOLYARRS_ID }
        val plugins = listOf(main) + if (others.isEmpty()) emptyList() else services(others)
        val order = plugins.map { SpottyFlySource(it.pluginId, true) }
        return (if (holyArrs()) placeHolyArrs(order, listed, first = true) else order).filter { it.on }
            .map { one -> SpottyFlySupplier(one.id, plugins.firstOrNull { it.pluginId == one.id }) }
    }

    /** One resolution per song at a time: the player and the preloader often ask together. */
    fun turnFor(trackId: String): Mutex = kotlinx.atomicfu.locks.synchronized(lock) {
        resolving.getOrPut(trackId) { Mutex() }
    }

    /** Asks [candidates] in turn until one meets the level, and otherwise takes the best offer. */
    internal suspend fun <T> choose(
        trackId: String,
        level: SpottyFlyLevel,
        candidates: List<SpottyFlySupplier>,
        /** How long the others may take once a copy that will do is in hand; null waits for them all. */
        graceMillis: Long? = null,
        willDo: (T) -> Boolean = { false },
        ask: suspend (SpottyFlySupplier) -> SpottyFlyOffer<T>?,
    ): SpottyFlyOffer<T>? {
        val bad = kotlinx.atomicfu.locks.synchronized(lock) {
            refused[trackId].orEmpty().filterValues { now() - it < MEMORY_MILLIS }.keys
        }
        val key = Triple(trackId, level, candidates.map { it.id })
        // Whoever answered last time, so a replay doesn't go round them all again.
        val again = kotlinx.atomicfu.locks.synchronized(lock) { remembered[key] }?.takeIf { it.first !in bad }
        // A source the listener chose for this song goes first, and its answer is final.
        val pick = kotlinx.atomicfu.locks.synchronized(lock) { choices[trackId] }?.takeIf { it !in bad }
        // An album can reach HolyArrs at any time, and it is quick to say no. So where it is listed ahead
        // of whoever answered last time, it is still asked ahead of them.
        val lastAt = candidates.indexOfFirst { it.id == again?.first }
        val order = candidates.withIndex().sortedBy { (at, source) ->
            when {
                source.id == pick -> 0
                source.id == HOLYARRS_ID && at < lastAt -> 1
                at == lastAt -> 2
                else -> 3
            }
        }.map { it.value }
        var best: SpottyFlyOffer<T>? = null
        fun standing(offer: SpottyFlyOffer<T>) = (if (offer.pluginId in bad) 10 else 0) + offer.rank.tier
        // Only strictly better beats a source higher in the list, whichever answered first.
        fun place(offer: SpottyFlyOffer<T>) = candidates.indexOfFirst { it.id == offer.pluginId }
        /** Takes in an answer, and says whether there is no need to wait for any more. */
        fun consider(offer: SpottyFlyOffer<T>?): Boolean {
            if (offer == null) return false
            if (offer.pluginId == pick) {
                best = offer
                return true
            }
            val held = best
            if (held == null || standing(offer) < standing(held) ||
                (standing(offer) == standing(held) && place(offer) < place(held))
            ) best = offer
            return standing(offer) == 0 || (offer.pluginId == again?.first && offer.rank.tier <= again.second)
        }

        if (graceMillis == null) {
            // Nobody is waiting to hear it, so one at a time.
            for (source in order) if (consider(ask(source))) break
        } else {
            // Not a child of the caller: a source that is slow to stop must not hold up the song.
            val asking = CoroutineScope(currentCoroutineContext().minusKey(Job) + SupervisorJob())
            try {
                val answers = Channel<SpottyFlyOffer<T>?>(Channel.UNLIMITED)
                var started = 0
                var waiting = 0
                fun startNext() {
                    val source = order.getOrNull(started) ?: return
                    started++
                    waiting++
                    asking.launch {
                        var offer: SpottyFlyOffer<T>? = null
                        try {
                            offer = ask(source)
                        } finally {
                            answers.trySend(offer)
                        }
                    }
                }
                startNext()
                while (waiting > 0) {
                    // Silence from one source doesn't keep the next from being asked.
                    val answer = if (started < order.size) {
                        withTimeoutOrNull(PATIENCE_MILLIS) { answers.receiveCatching() }
                    } else {
                        answers.receiveCatching()
                    }
                    if (answer == null) {
                        startNext()
                        continue
                    }
                    waiting--
                    if (consider(answer.getOrNull())) break
                    val inHand = best
                    if (inHand != null && inHand.pluginId !in bad && willDo(inHand.value)) {
                        while (started < order.size) startNext()
                        withTimeoutOrNull(graceMillis) {
                            while (waiting > 0) {
                                val other = answers.receive()
                                waiting--
                                if (consider(other)) break
                            }
                        }
                        break
                    }
                    startNext()
                }
            } finally {
                asking.cancel()
            }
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

    fun usedFor(trackId: String): String? = kotlinx.atomicfu.locks.synchronized(lock) { used[trackId] }

    /** The audio last supplied for [trackId] couldn't be fetched: prefer another source next time. */
    fun failed(trackId: String) = kotlinx.atomicfu.locks.synchronized(lock) {
        val last = used.remove(trackId) ?: return@synchronized
        refused[trackId] = refused[trackId].orEmpty() + (last to now())
    }

    /** The user chose a version of this song by hand, so use that. */
    fun pin(trackId: String) = kotlinx.atomicfu.locks.synchronized(lock) {
        pinned += trackId
        if (choices.remove(trackId) != null) writeChoices()
        used -= trackId
        refused -= trackId
    }

    private val choicesFile = dir?.let { it / "source_choices" }
    private val choices: LinkedHashMap<String, String> by lazy {
        LinkedHashMap<String, String>().also { map ->
            lines(choicesFile).forEach { if (' ' in it) map[it.substringBeforeLast(' ')] = it.substringAfterLast(' ') }
        }
    }

    /** The listener wants this song from [pluginId] from now on. */
    fun use(trackId: String, pluginId: String) = kotlinx.atomicfu.locks.synchronized(lock) {
        choices[trackId] = pluginId
        pinned -= trackId
        refused -= trackId
        used -= trackId
        writeChoices()
    }

    private fun writeChoices() = write(choicesFile, choices.entries.toList().takeLast(1_000).map { "${it.key} ${it.value}" })

    private val copiesFile = dir?.let { it / "copies" }

    /** Track id to the copy last supplied for it, kept so a replay from the cache can still say. */
    val copies: MutableStateFlow<Map<String, SpottyFlyCopy>> by lazy { MutableStateFlow(readCopies(copiesFile)) }

    /** Songs whose sound is being read from the phone's own download. */
    val fromDownload = MutableStateFlow<Set<String>>(emptySet())

    fun supplying(trackId: String, copy: SpottyFlyCopy) {
        fromDownload.update { it - trackId }
        note(copies, copiesFile, trackId, copy, 1_000)
    }

    /** Leaves [copies] alone, so that which source last supplied the song isn't forgotten. */
    fun playingDownload(trackId: String) = fromDownload.update { it + trackId }

    private val keptFile = dir?.let { it / "download_copies" }

    /** Track id to what its download was fetched from. */
    val kept: MutableStateFlow<Map<String, SpottyFlyCopy>> by lazy { MutableStateFlow(readCopies(keptFile)) }

    fun keeping(trackId: String, copy: SpottyFlyCopy) = note(kept, keptFile, trackId, copy, 20_000)

    /** The download of [trackId] is now an AAC file at [bitrate], still from the same source. */
    fun converted(trackId: String, bitrate: Int?) {
        val copy = kept.value[trackId] ?: return
        keeping(trackId, copy.copy(codec = "aac", kbps = bitrate?.div(1_000)))
    }

    private fun readCopies(file: Path?): Map<String, SpottyFlyCopy> = lines(file).mapNotNull { line ->
        val parts = line.split(' ')
        if (parts.size !in 3..4) null
        else parts[0] to SpottyFlyCopy(parts[1].takeIf { it != "-" }, parts[2].toIntOrNull(), parts.getOrNull(3))
    }.toMap()

    private fun note(
        held: MutableStateFlow<Map<String, SpottyFlyCopy>>,
        file: Path?,
        trackId: String,
        copy: SpottyFlyCopy,
        most: Int,
    ) = kotlinx.atomicfu.locks.synchronized(lock) {
        if (held.value[trackId] == copy) return@synchronized
        held.value = (held.value - trackId + (trackId to copy)).entries.toList().takeLast(most)
            .associate { it.key to it.value }
        write(file, held.value.map { (id, one) ->
            listOfNotNull(id, one.pluginId ?: "-", one.kbps?.toString() ?: "-", one.codec?.replace(" ", ""))
                .joinToString(" ")
        })
    }

    private fun lines(file: Path?): List<String> =
        if (file == null || !fileSystem.exists(file)) emptyList() else fileSystem.read(file) { readUtf8() }.lines()

    private fun write(file: Path?, lines: List<String>) {
        if (file == null) return
        fileSystem.createDirectories(file.parent!!)
        fileSystem.write(file) { writeUtf8(lines.joinToString("\n")) }
    }

    /** A song has just been stored in the cache. */
    fun stored(trackId: String) = kotlinx.atomicfu.locks.synchronized(lock) {
        val level = resolved[trackId] ?: return@synchronized
        cached[trackId] = level
        val file = levelsFile ?: return@synchronized
        fileSystem.createDirectories(file.parent!!)
        fileSystem.write(file) { writeUtf8(cached.entries.joinToString("\n") { "${it.key} ${it.value.name}" }) }
    }

    /** Whether a cached copy from elsewhere may be dropped for [owned], the listener's own file. */
    fun mayReplace(trackId: String, owned: SpottyFlyCopy): Boolean = mayRefetch() &&
        kotlinx.atomicfu.locks.synchronized(lock) { choices[trackId] }.let { it == null || it == HOLYARRS_ID } &&
        // With Data saver a large file waits for the others, so it is no reason to drop theirs.
        spottyFlyOwnRank(owned, levelFor(false)).tier == 0

    /** True if the cached copy of this song was fetched at a lower level than now wanted. */
    fun isCachedBelow(trackId: String): Boolean {
        if (!mayRefetch()) return false
        // Chosen by hand: fetching again would only bring the same one.
        if (kotlinx.atomicfu.locks.synchronized(lock) { trackId in choices }) return false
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
