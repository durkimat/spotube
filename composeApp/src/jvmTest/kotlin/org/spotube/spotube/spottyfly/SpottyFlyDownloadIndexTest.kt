package org.spotube.spotube.spottyfly

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import okio.Path.Companion.toPath
import org.spotube.spotube.core.ui.component.previewTracks
import org.spotube.spotube.modules.downloads.DownloadItem
import org.spotube.spotube.modules.downloads.DownloadStatus
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

class SpottyFlyDownloadIndexTest {
    private val tracks = previewTracks()

    private fun item(index: Int, status: DownloadStatus) = DownloadItem(
        id = "$index", title = tracks[index].title, artists = "", album = null,
        status = status, track = tracks[index],
    )

    private fun index(dir: String, downloads: MutableStateFlow<List<DownloadItem>>) =
        SpottyFlyDownloadIndex(dir.toPath(), downloads, CoroutineScope(Dispatchers.Unconfined))

    @Test
    fun remembersFinishedDownloadsAcrossRestarts() {
        val dir = Files.createTempDirectory("spottyfly").toString()
        val downloads = MutableStateFlow(
            listOf(item(0, DownloadStatus.Completed), item(1, DownloadStatus.Failed("no")))
        )
        val first = index(dir, downloads)
        downloads.value = downloads.value + item(2, DownloadStatus.Completed)
        downloads.value = downloads.value + item(2, DownloadStatus.Completed)

        val expected = listOf(tracks[0].id, tracks[2].id)
        assertEquals(expected, first.tracks.value.map { it.id })
        assertEquals(expected, index(dir, MutableStateFlow(emptyList())).tracks.value.map { it.id })
    }

    @Test
    fun aDamagedListStartsEmpty() {
        val dir = Files.createTempDirectory("spottyfly")
        Files.writeString(dir.resolve("downloads.json"), "not json")
        assertEquals(emptyList(), index(dir.toString(), MutableStateFlow(emptyList())).tracks.value)
    }
}
