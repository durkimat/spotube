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
        val coming = mutableSetOf<String>()
        override fun awaited() = coming
        var sources = "one"
        override fun sourcesSignature() = sources
        var unreadable = false
        var fetches = 0
        override suspend fun fetch(list: SpottyFlyListId): List<MetadataTrack> {
            fetches++
            if (unreadable) error("not this service's list")
            return remote[list].orEmpty()
        }
        var shown: Pair<Int, Int?>? = null
        override fun showWork(done: Int, total: Int?) { shown = done to total }

        fun finish() {
            downloads.value = downloads.value.map {
                if (it.status != DownloadStatus.Downloading) return@map it
                files[it.track!!.id] = "/music/${it.track!!.id}"
                it.copy(status = DownloadStatus.Completed)
            }
        }
        fun fail() {
            downloads.value = downloads.value.map { it.copy(status = DownloadStatus.Failed("no"), errorMessage = "no") }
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
    fun saysWhatIsStillToComeAndRetriesAGivenUpSong() = runBlocking {
        val downloader = downloader()
        downloader.turnOn(first, tracks.take(1))
        downloader.tick()
        assertEquals(setOf(tracks[0].id), downloader.pending.value)
        repeat(SpottyFlyDownloader.MAX_ATTEMPTS * 2) { phone.fail(); downloader.tick(); time += 3_600_000L; downloader.tick() }
        assertEquals(setOf(tracks[0].id), downloader.failed.value)
        assertEquals(emptySet(), downloader.pending.value)
        val before = phone.asked.size
        downloader.retry(tracks[0].id)
        downloader.tick()
        assertEquals(before + 1, phone.asked.size)
        assertEquals(emptySet(), downloader.failed.value)
    }

    @Test
    fun aSongComingFromHolyArrsIsHeldAndNotCalledFailedUntilItIsHere() = runBlocking {
        val downloader = downloader()
        phone.coming += tracks[0].id
        downloader.turnOn(first, tracks.take(1))
        downloader.tick()
        // The usual sources are tried first.
        assertEquals(listOf(tracks[0].id), phone.asked)
        phone.fail()
        repeat(3) { downloader.tick(); time += 8 * 24 * 3_600_000L }
        assertEquals(1, phone.asked.size)
        assertEquals(setOf(tracks[0].id), downloader.awaited.value)
        assertEquals(emptySet(), downloader.failed.value)
        assertEquals(1, downloader.progress.value.getValue(first).awaited)
        // Nothing is being done meanwhile, so nothing is shown as working.
        assertEquals(0 to null, phone.shown)
        phone.coming.clear()
        downloader.retry(tracks[0].id)
        downloader.runToEnd()
        assertEquals(2, phone.asked.size)
        assertEquals(1, downloader.progress.value.getValue(first).done)
        assertEquals(emptySet(), downloader.awaited.value)
    }

    @Test
    fun aListThatCantBeReadIsAskedForLessAndLessOften() = runBlocking {
        val downloader = downloader()
        phone.unreadable = true
        downloader.turnOn(first, tracks.take(1))
        // An hour, a second at a time.
        repeat(3_600) { downloader.tick(); time += 1_000L }
        assertEquals(8, phone.fetches)
    }

    /** Fails every round until the downloader stops asking. */
    private suspend fun SpottyFlyDownloader.giveUp() = repeat(SpottyFlyDownloader.MAX_ATTEMPTS * 2) {
        phone.fail()
        tick()
        time += 3_600_000L
        tick()
    }

    @Test
    fun aGivenUpSongStaysSoOverARestartUntilAWeekHasPassed() = runBlocking {
        val before = downloader()
        before.turnOn(first, tracks.take(1))
        before.tick()
        before.giveUp()
        assertEquals(SpottyFlyDownloader.MAX_ATTEMPTS, phone.asked.size)

        phone.downloads.value = emptyList()
        val after = downloader()
        after.tick()
        assertEquals(SpottyFlyDownloader.MAX_ATTEMPTS, phone.asked.size)
        assertEquals(setOf(tracks[0].id), after.failed.value)
        assertEquals("no", after.reasons.value[tracks[0].id])

        time += SpottyFlyDownloader.GIVEN_UP_RETRY_MILLIS
        after.tick()
        assertEquals(SpottyFlyDownloader.MAX_ATTEMPTS + 1, phone.asked.size)
        // One more failure puts it off for another week, not back to the quick tries.
        phone.fail()
        after.tick()
        time += 3_600_000L
        after.tick()
        assertEquals(SpottyFlyDownloader.MAX_ATTEMPTS + 1, phone.asked.size)
    }

    @Test
    fun aSongJustLeftOutIsListedOnce() {
        val ids = tracks.map { it.id }
        // For a moment it is both given up on and left out.
        val shown = spottyFlyMissingOrder(tracks, setOf(ids[1]), setOf(ids[0], ids[2]), setOf(ids[0]))
        assertEquals(listOf(ids[2], ids[1], ids[0]), shown.map { it.id })
    }

    @Test
    fun differentSourcesAreTriedStraightAway() = runBlocking {
        val downloader = downloader()
        downloader.turnOn(first, tracks.take(1))
        downloader.tick()
        downloader.giveUp()
        phone.sources = "one two"
        downloader.tick()
        assertEquals(SpottyFlyDownloader.MAX_ATTEMPTS + 1, phone.asked.size)
        assertEquals(emptySet(), downloader.failed.value)
    }

    @Test
    fun aSongLeftOutIsNotFetchedButStillCountsAsMissing() = runBlocking {
        val downloader = downloader()
        downloader.turnOn(first, tracks.take(2))
        downloader.tick()
        downloader.leaveOut(tracks[0].id)
        downloader.runToEnd()
        assertEquals(SpottyFlyListProgress(done = 1, total = 2, leftOut = 1), downloader.progress.value[first])
        assertEquals(emptySet(), downloader.pending.value)
        assertEquals(setOf(tracks[0].id), downloader.leftOut.value)

        phone.sources = "one two"
        downloader.tick()
        assertEquals(setOf(tracks[0].id), downloader.leftOut.value)

        downloader.retry(tracks[0].id)
        downloader.runToEnd()
        assertEquals(SpottyFlyListProgress(done = 2, total = 2), downloader.progress.value[first])
    }

    @Test
    fun checkingNowFindsNewSongsAndAFailureSaysWhy() = runBlocking {
        val downloader = downloader()
        phone.remote[first] = tracks.take(1)
        downloader.turnOn(first, tracks.take(1))
        downloader.tick()
        phone.fail()
        downloader.tick()
        assertEquals("no", downloader.reasons.value[tracks[0].id])

        assertEquals(0, downloader.checkNow())
        phone.remote[first] = tracks.take(3)
        assertEquals(2, downloader.checkNow())
        phone.network.value = NetworkStatus.Offline
        assertEquals(null, downloader.checkNow())
    }

    @Test
    fun songsPickedOneAtATimeAreCountedInTheNotification() = runBlocking {
        val downloader = downloader()
        phone.enqueue(tracks[0])
        phone.enqueue(tracks[1])
        downloader.tick()
        assertEquals(0 to 2, phone.shown)
        phone.downloads.value = phone.downloads.value.mapIndexed { index, item ->
            if (index == 0) item.copy(status = DownloadStatus.Completed) else item
        }
        downloader.tick()
        assertEquals(1 to 2, phone.shown)
        phone.finish()
        downloader.tick()
        assertEquals(0 to null, phone.shown)
    }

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
