package org.spotube.spotube.spottyfly

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toPath
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.network.connectivity.NetworkStatus
import org.spotube.spotube.core.ui.component.previewTracks
import org.spotube.spotube.modules.downloads.DownloadItem
import org.spotube.spotube.modules.downloads.DownloadStatus
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

class SpottyFlyDownloaderTest {
    private val tracks = List(4) { previewTracks().first().copy(id = "song$it", title = "Song $it") }
    private val first = SpottyFlyListId(SpottyFlyListKind.Playlist, "one")
    private val second = SpottyFlyListId(SpottyFlyListKind.Album, "two")

    private class Phone : SpottyFlyDownloadPorts {
        override val downloads = MutableStateFlow<List<DownloadItem>>(emptyList())
        override val network = MutableStateFlow(NetworkStatus.Online)
        override val allowMobileData = MutableStateFlow(false)
        var metered = false
        val files = mutableMapOf<String, String>()
        val remote = mutableMapOf<SpottyFlyListId, List<MetadataTrack>>()
        val asked = mutableListOf<String>()
        private var next = 0

        override fun isMetered() = metered
        override fun enqueue(track: MetadataTrack) {
            asked += track.id
            downloads.value += DownloadItem(
                id = "${next++}", title = track.title, artists = "", album = null,
                status = DownloadStatus.Downloading, track = track,
            )
        }
        override fun cancel(downloadId: String) {
            downloads.value = downloads.value.filter { it.id != downloadId }
        }
        override suspend fun locate(track: MetadataTrack) = files[track.id]
        override suspend fun delete(location: String) {
            files.values.removeAll { it == location }
        }
        override fun forget(trackIds: Set<String>) = Unit
        override fun sourceFailed(trackId: String) = Unit
        override suspend fun fetch(list: SpottyFlyListId) = remote[list].orEmpty()
        override fun showWork(done: Int, total: Int?) = Unit

        fun finish() {
            downloads.value = downloads.value.map {
                if (it.status != DownloadStatus.Downloading) return@map it
                files[it.track!!.id] = "/music/${it.track!!.id}"
                it.copy(status = DownloadStatus.Completed)
            }
        }
        fun fail() {
            downloads.value = downloads.value.map { it.copy(status = DownloadStatus.Failed("no")) }
        }
    }

    private val phone = Phone()
    private val dir = Files.createTempDirectory("spottyfly").toString().toPath()
    private var time = 1_000_000L
    private fun downloader() =
        SpottyFlyDownloader(dir, phone, CoroutineScope(Dispatchers.Unconfined), now = { time })

    private suspend fun SpottyFlyDownloader.tick() {
        observe(phone.downloads.value)
        step()
        observe(phone.downloads.value)
    }

    private suspend fun SpottyFlyDownloader.runToEnd() = repeat(8) { tick(); phone.finish(); tick() }

    @Test
    fun downloadsTheWholeListTwoAtATime() = runBlocking {
        val downloader = downloader()
        phone.remote[first] = tracks
        downloader.turnOn(first, tracks.take(1))
        downloader.tick()
        assertEquals(tracks.take(2).map { it.id }, phone.asked)
        downloader.runToEnd()
        assertEquals(tracks.map { it.id }, phone.asked)
        assertEquals(SpottyFlyListProgress(done = 4, total = 4), downloader.progress.value[first])
    }

    @Test
    fun waitsForWifiUnlessMobileDataIsAllowed() = runBlocking {
        val downloader = downloader()
        phone.metered = true
        downloader.turnOn(first, tracks)
        downloader.tick()
        assertEquals(emptyList(), phone.asked)
        assertEquals(SpottyFlyWait.Wifi, downloader.progress.value[first]?.waiting)
        phone.allowMobileData.value = true
        downloader.tick()
        assertEquals(2, phone.asked.size)
        // Turning it off again stops what is running.
        phone.allowMobileData.value = false
        downloader.tick()
        assertEquals(emptyList(), phone.downloads.value)
    }

    @Test
    fun triesAgainLaterAndGivesUpInTheEnd() = runBlocking {
        val downloader = downloader()
        downloader.turnOn(first, tracks.take(1))
        downloader.tick()
        repeat(SpottyFlyDownloader.MAX_ATTEMPTS) {
            phone.fail()
            downloader.tick()
            downloader.tick()
            time += 60 * 60_000L
            downloader.tick()
        }
        assertEquals(SpottyFlyDownloader.MAX_ATTEMPTS, phone.asked.size)
        assertEquals(1, downloader.progress.value[first]?.failed)
        downloader.retryFailed()
        downloader.tick()
        assertEquals(SpottyFlyDownloader.MAX_ATTEMPTS + 1, phone.asked.size)
    }

    @Test
    fun picksUpNewSongsAndCarriesOnAfterARestart() = runBlocking {
        downloader().run {
            turnOn(first, tracks.take(1))
            runToEnd()
        }
        phone.downloads.value = emptyList()
        phone.asked.clear()
        phone.remote[first] = tracks.take(3)
        val restarted = downloader()
        restarted.runToEnd()
        assertEquals(tracks.subList(1, 3).map { it.id }, phone.asked)
    }

    @Test
    fun switchingOffKeepsSongsAnotherListUses() = runBlocking {
        val downloader = downloader()
        downloader.turnOn(first, tracks.take(3))
        downloader.turnOn(second, tracks.subList(2, 4))
        downloader.runToEnd()
        assertEquals(2, downloader.removable(first))
        downloader.turnOff(first)
        assertEquals(tracks.subList(2, 4).map { it.id }.toSet(), phone.files.keys)
        assertEquals(listOf(second), downloader.lists.value.map { it.list })

        // Switching it on again really does fetch the deleted songs.
        phone.asked.clear()
        downloader.turnOn(first, tracks.take(3))
        downloader.runToEnd()
        assertEquals(tracks.take(2).map { it.id }, phone.asked)
    }
}
