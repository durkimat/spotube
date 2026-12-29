/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock

/** Has the phone run [SpottyFlyAutoDownload] now and then while the app is closed. */
interface SpottyFlyBackground {
    /** [on] while any podcast wants it; [anyNetwork] when mobile data may be used. */
    fun schedule(on: Boolean, anyNetwork: Boolean)
}

/** How many of the newest can be asked for; none first. */
internal val AUTO_CHOICES = listOf(0, 1, 3, 5, 10, 20)

/** Coming back to the app looks again, but not more often than this. */
private const val AGAIN_AFTER_MS = 15 * 60_000L

/** Downloads the newest episodes of the followed podcasts that ask for it. */
internal class SpottyFlyAutoDownload(
    private val broadcast: SpottyFlyBroadcast,
    private val saving: SpottyFlyEpisodes,
    private val scope: CoroutineScope,
    /** False when the connection is one the listener doesn't want downloads on. */
    private val allowed: () -> Boolean = { true },
    private val playing: () -> String? = { null },
    private val full: suspend () -> Boolean = { false },
    private val background: SpottyFlyBackground? = null,
    private val anyNetwork: StateFlow<Boolean> = MutableStateFlow(false),
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val oneAtATime = Mutex()
    private var looked = 0L

    init {
        if (background != null) scope.launch {
            combine(broadcast.saved.map { it.auto.isNotEmpty() }.distinctUntilChanged(), anyNetwork, ::Pair)
                .distinctUntilChanged()
                .collect { (on, any) -> background.schedule(on, any) }
        }
    }

    /** The app has come to the front. */
    fun opened() {
        if (now() - looked >= AGAIN_AFTER_MS) scope.launch { run() }
    }

    /** What [feed] should do has been changed. */
    fun change(feed: String, latest: Int, tidy: Boolean) {
        broadcast.autoKeep(feed, latest, tidy)
        saving.stopByItself(feed)
        if (latest > 0) scope.launch { run() }
    }

    suspend fun run() = oneAtATime.withLock {
        if (broadcast.saved.value.auto.isEmpty() || !allowed()) return@withLock
        looked = now()
        for (show in broadcast.saved.value.shows) {
            val wish = broadcast.saved.value.auto[show.feed] ?: continue
            val episodes = broadcast.episodes(show) ?: continue
            // Where a feed gives no dates its own order is kept: newest first.
            val order = episodes.withIndex().sortedByDescending { dateKey(it.value.date) }.take(wish.latest)
            val places = broadcast.saved.value.places.associateBy { it.url }
            val missing = {
                val there = saving.kept.value.mapTo(HashSet()) { it.url }
                order.filter { (_, episode) ->
                    episode.url !in there && episode.url !in wish.skipped && places[episode.url]?.finished != true
                }
            }
            val origin = Origin(false, show.feed, show.title, show.author, show.art)
            suspend fun fetch() = saving.keepByItself(origin, missing().map { it.value to it.index })
            fetch()
            if (!wish.tidy) continue
            val wanted = order.mapTo(HashSet()) { it.value.url }
            // Older ones go only once the newer have arrived, or to make the room they need.
            val short = missing().isNotEmpty()
            if (short && !full()) continue
            val current = playing()
            val old = saving.kept.value.filter { kept ->
                val place = places[kept.url]
                kept.auto && kept.origin.id == show.feed && kept.url !in wanted && kept.url != current &&
                    (place == null || place.finished)
            }
            if (old.isEmpty()) continue
            saving.tidyAway(old.mapTo(HashSet()) { it.url })
            if (short) fetch()
        }
    }
}
