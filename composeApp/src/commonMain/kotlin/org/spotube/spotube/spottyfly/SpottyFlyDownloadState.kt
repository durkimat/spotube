/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.spotube.modules.downloads.DownloadItem
import org.spotube.spotube.modules.downloads.DownloadStatus

/** Where one song has got to, for the little ring beside it. */
sealed interface SpottyFlyTrackState {
    data object None : SpottyFlyTrackState
    data object Waiting : SpottyFlyTrackState
    /** [fraction] runs from 0 to 1. */
    data class Active(val fraction: Float) : SpottyFlyTrackState
    data object Done : SpottyFlyTrackState
    data object Failed : SpottyFlyTrackState
}

/** 256 kbps, the usual size of a copy a server or service makes while sending it. */
private const val BYTES_PER_MS = 32f
private const val ESTIMATE_LIMIT = 0.95f

/**
 * How much of a song has arrived. Some servers don't say how big it will be, so then it is judged
 * from the song's length and never shown as finished before it is.
 */
fun spottyFlyFraction(item: DownloadItem): Float {
    if (item.totalBytes > 0) return item.progress.coerceIn(0f, 1f)
    val expected = (item.track?.durationMs ?: 0) * BYTES_PER_MS
    return if (expected > 0) (item.downloadedBytes / expected).coerceIn(0f, ESTIMATE_LIMIT) else 0f
}

/**
 * [onDevice] is whether the file is here; [pending] and [failed] are what the downloader for
 * switched-on lists says about the song.
 */
fun spottyFlyTrackState(
    trackId: String,
    downloads: List<DownloadItem>,
    onDevice: Boolean,
    pending: Boolean = false,
    failed: Boolean = false,
): SpottyFlyTrackState {
    val mine = downloads.filter { it.track?.id == trackId }
    mine.firstOrNull { it.status == DownloadStatus.Downloading }
        ?.let { return SpottyFlyTrackState.Active(spottyFlyFraction(it)) }
    return when {
        mine.any { it.status == DownloadStatus.Queued } -> SpottyFlyTrackState.Waiting
        onDevice -> SpottyFlyTrackState.Done
        failed -> SpottyFlyTrackState.Failed
        pending -> SpottyFlyTrackState.Waiting
        mine.any { it.status is DownloadStatus.Failed } -> SpottyFlyTrackState.Failed
        else -> SpottyFlyTrackState.None
    }
}
