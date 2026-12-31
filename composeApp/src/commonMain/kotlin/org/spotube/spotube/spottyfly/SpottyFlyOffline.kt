/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.audioplayer.AudioPlayerQueue
import org.spotube.spotube.core.audioplayer.QueueCollectionEntry
import org.spotube.spotube.core.audioplayer.QueueEntry
import org.spotube.spotube.core.network.connectivity.NetworkMonitor
import org.spotube.spotube.core.network.connectivity.NetworkStatus
import org.spotube.spotube.core.playback.LazyQueuePager

/** The phone's connection, reported as missing while offline mode is on. */
class SpottyFlyNetworkMonitor(
    private val phone: NetworkMonitor,
    private val offlineMode: StateFlow<Boolean>,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : NetworkMonitor {
    private fun combined(status: NetworkStatus, forced: Boolean) = if (forced) NetworkStatus.Offline else status

    override val status: StateFlow<NetworkStatus> = combine(phone.status, offlineMode, ::combined)
        .stateIn(scope, SharingStarted.Eagerly, combined(phone.status.value, offlineMode.value))
    override val isOnline: Boolean get() = !offlineMode.value && phone.isOnline
    override val networkChanges: Flow<Unit> get() = phone.networkChanges
    override fun refresh() = phone.refresh()
    override fun dispose() = phone.dispose()
}

/** With no connection, only songs that are on the phone are put in the queue. */
class SpottyFlyOfflineQueue(
    private val queue: AudioPlayerQueue,
    private val online: () -> Boolean,
    /** Told of each new queue, which is how Home knows what was chosen. */
    private val chosen: (List<QueueEntry>, Int, QueueCollectionEntry?) -> Unit = { _, _, _ -> },
    private val onPhone: suspend (MetadataTrack) -> Boolean,
) : AudioPlayerQueue by queue {

    private suspend fun playable(entry: QueueEntry) = entry !is QueueEntry.StreamingTrack || onPhone(entry.track)

    /** Everything the list holds, as far as saved copies of its pages go. */
    private suspend fun whole(entries: List<QueueEntry>, pager: LazyQueuePager?): List<QueueEntry> {
        val all = entries.toMutableList()
        try {
            while (pager != null && pager.hasMore && all.size < MOST) {
                val batch = pager.nextBatch()
                if (batch.isEmpty()) break
                all += batch
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A page never seen while connected.
        }
        return all
    }

    override suspend fun load(
        entries: List<QueueEntry>,
        autoPlay: Boolean,
        startPosition: Int,
        collectionEntry: QueueCollectionEntry?,
    ) {
        if (online()) {
            chosen(entries, startPosition, collectionEntry)
            return queue.load(entries, autoPlay, startPosition, collectionEntry)
        }
        val kept = entries.withIndex().filter { playable(it.value) }
        // Leave what is playing alone if nothing here can be.
        if (kept.isEmpty()) return
        val from = kept.indexOfFirst { it.index >= startPosition }.coerceAtLeast(0)
        chosen(kept.map { it.value }, from, collectionEntry)
        queue.load(kept.map { it.value }, autoPlay, from, collectionEntry)
    }

    override suspend fun loadLazy(
        entries: List<QueueEntry>,
        autoPlay: Boolean,
        startPosition: Int,
        collectionEntry: QueueCollectionEntry?,
        pager: LazyQueuePager?,
    ) {
        if (online()) {
            chosen(entries, startPosition, collectionEntry)
            return queue.loadLazy(entries, autoPlay, startPosition, collectionEntry, pager)
        }
        load(whole(entries, pager), autoPlay, startPosition, collectionEntry)
    }

    override suspend fun addToQueue(entry: QueueEntry) {
        if (online() || playable(entry)) queue.addToQueue(entry)
    }

    override suspend fun addAllToQueue(entries: List<QueueEntry>, collectionEntry: QueueCollectionEntry?) {
        queue.addAllToQueue(if (online()) entries else entries.filter { playable(it) }, collectionEntry)
    }

    override suspend fun addAllToQueueLazy(
        entries: List<QueueEntry>,
        collectionEntry: QueueCollectionEntry?,
        pager: LazyQueuePager?,
    ) {
        if (online()) return queue.addAllToQueueLazy(entries, collectionEntry, pager)
        addAllToQueue(whole(entries, pager), collectionEntry)
    }

    override suspend fun addAllAfterCurrent(entries: List<QueueEntry>) {
        queue.addAllAfterCurrent(if (online()) entries else entries.filter { playable(it) })
    }

    private companion object {
        const val MOST = 5_000
    }
}

/** True for a song that can't be played right now. */
@Composable
internal fun spottyFlyUnavailable(track: MetadataTrack): Boolean =
    LocalSpottyFly.current != null && spottyFlyOffline() && !rememberDownloaded(track)

internal fun Modifier.spottyFlyDimmed(dimmed: Boolean): Modifier = if (dimmed) alpha(0.4f) else this
