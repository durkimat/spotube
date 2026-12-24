package org.spotube.spotube.spottyfly

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.spotube.spotube.core.audioplayer.AudioPlayerQueue
import org.spotube.spotube.core.audioplayer.QueueCollectionEntry
import org.spotube.spotube.core.audioplayer.QueueEntry
import org.spotube.spotube.core.network.connectivity.NetworkMonitor
import org.spotube.spotube.core.network.connectivity.NetworkStatus
import org.spotube.spotube.core.server.FakeStreamingAudioPlayerQueue
import org.spotube.spotube.core.ui.component.previewTracks
import kotlin.test.Test
import kotlin.test.assertEquals

class SpottyFlyOfflineTest {
    private val tracks = previewTracks().take(3)
    private val entries = tracks.map { QueueEntry.StreamingTrack(track = it, url = "") }

    private class Recording : AudioPlayerQueue by FakeStreamingAudioPlayerQueue() {
        var loaded: List<QueueEntry>? = null
        var from = -1
        override suspend fun load(
            entries: List<QueueEntry>,
            autoPlay: Boolean,
            startPosition: Int,
            collectionEntry: QueueCollectionEntry?,
        ) {
            loaded = entries
            from = startPosition
        }
    }

    private fun queue(inner: Recording, online: Boolean, vararg onPhone: Int) =
        SpottyFlyOfflineQueue(inner, { online }) { track -> onPhone.any { tracks[it].id == track.id } }

    @Test
    fun withAConnectionEverythingIsQueued() = runTest {
        val inner = Recording()
        queue(inner, online = true).load(entries, startPosition = 1)
        assertEquals(entries, inner.loaded)
        assertEquals(1, inner.from)
    }

    @Test
    fun withoutOneOnlyDownloadsAreQueuedStartingAtTheNextOneAlong() = runTest {
        val inner = Recording()
        queue(inner, online = false, 0, 2).load(entries, startPosition = 1)
        assertEquals(listOf(entries[0], entries[2]), inner.loaded)
        assertEquals(1, inner.from)
    }

    @Test
    fun withNothingDownloadedWhatIsPlayingIsLeftAlone() = runTest {
        val inner = Recording()
        queue(inner, online = false).load(entries)
        assertEquals(null, inner.loaded)
    }

    @Test
    fun offlineModeHidesTheConnection() = runTest {
        val phone = object : NetworkMonitor {
            override val status: StateFlow<NetworkStatus> = MutableStateFlow(NetworkStatus.Online)
        }
        val chosen = MutableStateFlow(false)
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val monitor = SpottyFlyNetworkMonitor(phone, chosen, scope)
        assertEquals(true, monitor.isOnline)
        chosen.value = true
        assertEquals(false, monitor.isOnline)
        assertEquals(NetworkStatus.Offline, monitor.status.first { it == NetworkStatus.Offline })
        scope.cancel()
    }
}
