/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.spotube.modules.downloads.DownloadItem
import org.spotube.spotube.modules.downloads.DownloadStatus
import kotlin.test.Test
import kotlin.test.assertEquals

class SpottyFlyDownloadStateTest {
    private fun item(status: DownloadStatus, progress: Float = 0f, total: Long = 0, downloaded: Long = 0) = DownloadItem(
        id = "d", title = "t", artists = "a", album = null, status = status, progress = progress,
        totalBytes = total, downloadedBytes = downloaded,
    )

    @Test
    fun knownSizeUsesTheRealProgress() =
        assertEquals(0.4f, spottyFlyFraction(item(DownloadStatus.Downloading, progress = 0.4f, total = 100)))

    @Test
    fun nothingToJudgeByShowsNothingArrived() =
        assertEquals(0f, spottyFlyFraction(item(DownloadStatus.Downloading, downloaded = 5_000)))

    @Test
    fun aSongNobodyAskedForHasNoMark() =
        assertEquals(SpottyFlyTrackState.None, spottyFlyTrackState("x", emptyList(), onDevice = false))

    @Test
    fun waitingThenFailedThenDone() {
        assertEquals(SpottyFlyTrackState.Waiting, spottyFlyTrackState("x", emptyList(), false, pending = true))
        assertEquals(SpottyFlyTrackState.Failed, spottyFlyTrackState("x", emptyList(), false, failed = true))
        assertEquals(SpottyFlyTrackState.Done, spottyFlyTrackState("x", emptyList(), true, failed = true))
    }
}
