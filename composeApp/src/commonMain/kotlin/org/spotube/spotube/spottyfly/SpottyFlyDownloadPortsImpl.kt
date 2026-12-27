/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.spotube.modules.plugin.PluginManager
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.delete
import kotlinx.coroutines.flow.StateFlow
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.SYSTEM
import org.koin.core.scope.Scope
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.network.connectivity.NetworkMonitor
import org.spotube.spotube.core.playback.CollectionPlaybackHelper
import org.spotube.spotube.core.remote.RemoteCollectionType
import org.spotube.spotube.modules.downloads.DownloadManager
import org.spotube.spotube.modules.downloads.DownloadedTracks

/** The parts of the downloader that only the platform can do. Absent on desktop. */
interface SpottyFlyDevice {
    fun isMetered(): Boolean
    fun showWork(done: Int, total: Int?)
    fun openBluetoothSettings()
    /** Hands a downloaded app file to Android's installer, which asks before using it. */
    fun install(file: String)
    /** Switches the home screen icon to the one in the named theme colour. */
    fun wearIcon(colour: String)
}

internal class AppDownloadPorts(private val koin: Scope) : SpottyFlyDownloadPorts {
    private val manager = koin.get<DownloadManager>()
    private val files = koin.get<DownloadedTracks>()
    private val index = koin.get<SpottyFlyDownloadIndex>()
    private val device = koin.getOrNull<SpottyFlyDevice>()

    override val downloads = manager.downloadsFlow
    override val network = koin.get<NetworkMonitor>().status
    override val allowMobileData: StateFlow<Boolean> = koin.get<SpottyFlyPrefs>().mobileDownloads

    override fun isMetered() = device?.isMetered() == true
    override fun enqueue(track: MetadataTrack) {
        manager.enqueue(track)
    }

    override fun cancel(downloadId: String) {
        manager.remove(downloadId)
    }
    override suspend fun locate(track: MetadataTrack): String? = files.find(track.id, track)?.location

    override suspend fun delete(location: String) {
        try {
            if (location.startsWith("content:")) PlatformFile(location).delete(mustExist = false)
            else FileSystem.SYSTEM.delete(location.toPath(), mustExist = false)
        } catch (e: Exception) {
            co.touchlab.kermit.Logger.withTag("SpottyFly").w(e) { "Couldn't delete a download" }
        }
    }

    override fun forget(trackIds: Set<String>) = index.remove(trackIds)

    override fun sourceFailed(trackId: String) = koin.get<SpottyFlySources>().failed(trackId)

    private val holyArrs = koin.get<SpottyFlyHolyArrs>()

    override fun awaited() = holyArrs.awaited()

    // A new build counts as a change too: it may be what fixes the song.
    override fun sourcesSignature(): String {
        val main = koin.get<PluginManager>().selectedAudioPlugin.value?.pluginId ?: return ""
        val prefs = koin.get<SpottyFlyPrefs>()
        val others = prefs.sources.value?.filter { it.on }?.map { it.id } ?: prefs.backupSources.value
        return "$SPOTTYFLY_BUILD $main ${others.joinToString(",")}"
    }

    // Looked up when first needed: it pulls in the player, which needn't start just for this.
    override suspend fun fetch(list: SpottyFlyListId): List<MetadataTrack> =
        if (list.id == ACCOUNT_LIKES_ID) {
            koin.get<org.spotube.spotube.modules.saved_tracks.SavedTracksRepository>().accountLikes()
        } else koin.get<CollectionPlaybackHelper>().resolveCollectionTracks(
            when (list.kind) {
                SpottyFlyListKind.Playlist -> RemoteCollectionType.Playlist
                SpottyFlyListKind.Album -> RemoteCollectionType.Album
                SpottyFlyListKind.LikedSongs -> RemoteCollectionType.SavedTracks
            },
            list.id,
        )

    override fun showWork(done: Int, total: Int?) {
        device?.showWork(done, total)
    }
}
