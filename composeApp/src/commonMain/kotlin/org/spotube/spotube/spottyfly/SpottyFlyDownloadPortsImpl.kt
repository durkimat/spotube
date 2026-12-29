/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.spotube.core.audioplayer.QueueEntry
import org.spotube.spotube.core.audioplayer.AudioPlayerQueue
import org.spotube.spotube.modules.downloads.DownloadedTrack
import org.spotube.spotube.modules.downloads.addToMediaLibrary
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
    /** Room left where [location] is kept, if it can be told. */
    fun freeBytes(location: String): Long? = null
    /** Deletes a file known only by a `content:` address. False where that is done the usual way. */
    suspend fun deleteContent(location: String): Boolean = false
    /** Hands a downloaded app file to Android's installer, which asks before using it. */
    fun install(file: String)
    /** Switches the home screen icon to the one in the named theme colour. */
    fun wearIcon(colour: String)
}

internal class AppUpgradePorts(private val koin: Scope) : SpottyFlyUpgradePorts {
    private val index = koin.get<SpottyFlyDownloadIndex>()
    private val files = koin.get<DownloadedTracks>()
    private val sources = koin.get<SpottyFlySources>()
    private val holyArrs = koin.get<SpottyFlyHolyArrs>()
    private val device = koin.getOrNull<SpottyFlyDevice>()

    override fun downloads() = index.tracks.value
    override suspend fun have(track: MetadataTrack) = files.find(track.id, track)
    override fun source(trackId: String) = sources.kept.value[trackId]?.pluginId
    override suspend fun owned(track: MetadataTrack) = holyArrs.find(track, patient = true)
    override fun holyReady() = holyArrs.account.value.ready && holyArrs.reachable.value
    override fun mayRun() = koin.get<NetworkMonitor>().isOnline && device?.isMetered() != true
    override fun freeBytes(location: String) = device?.freeBytes(location)
    override suspend fun wish(track: MetadataTrack) = holyArrs.wish(track)
    override fun level() = sources.level(download = true)
    override fun lossless() = sources.lossless()
    override suspend fun full() = koin.get<SpottyFlySpace>().check() != null

    // Looked up when first needed: the download manager isn't built until something downloads.
    private val converter = koin.getOrNull<SpottyFlyConverter>()

    override fun isLossless(have: DownloadedTrack, durationMs: Long): Boolean {
        val converter = converter ?: return false
        val copy = spottyFlyFileCopy(have.contentType, have.sizeBytes, durationMs)
        // An M4A may hold Apple's lossless form, which only the file itself can say.
        return copy.isLossless || (copy.codec != "mp3" && (copy.kbps ?: Int.MAX_VALUE) > 500 && converter.isLossless(have.location))
    }

    override suspend fun convert(
        track: MetadataTrack, have: DownloadedTrack, bitrate: Int, mayPlace: () -> Boolean,
    ): Boolean {
        val made = koin.get<DownloadManager>()
            .shrinkDownload(track, have, bitrate, converter ?: return false, mayPlace) ?: return false
        made.ids.forEach { sources.converted(it, made.bitrate) }
        retire(have)
        return true
    }

    // The player opens the next song early, and a speaker may be reading it.
    override fun inUse(): Set<String> {
        val queue = koin.get<AudioPlayerQueue>()
        val entries = queue.queueFlow.value
        val at = entries.indexOf(queue.currentQueueEntryFlow.value)
        return listOfNotNull(queue.currentQueueEntryFlow.value, entries.getOrNull(at + 1))
            .mapNotNull { (it as? QueueEntry.StreamingTrack)?.track?.id }.toSet()
    }

    override suspend fun replace(
        track: MetadataTrack, have: DownloadedTrack, owned: SpottyFlyOwnedSong, mayPlace: () -> Boolean,
    ): Long? {
        val made = koin.get<DownloadManager>()
            .replaceDownload(track, owned.url, owned.container, owned.bytes, have, mayPlace) ?: return null
        made.ids.forEach {
            sources.keeping(it, owned.copy)
            if (made.converted) sources.converted(it, made.bitrate)
        }
        retire(have)
        return made.bytes
    }

    /** Removes the file that has been replaced. */
    private suspend fun retire(have: DownloadedTrack) {
        deleteDownload(have.location, device)
        if (!have.location.startsWith("content:")) {
            val old = have.location.toPath()
            runCatching {
                FileSystem.SYSTEM.delete(old.parent!! / ".${old.name}.spotube-tags.json", mustExist = false)
            }
            // So that the phone's own list of music drops it.
            addToMediaLibrary(have.location)
        }
    }
}

private suspend fun deleteDownload(location: String, device: SpottyFlyDevice?) {
    try {
        if (location.startsWith("content:") && device?.deleteContent(location) == true) return
        if (location.startsWith("content:")) PlatformFile(location).delete(mustExist = false)
        else FileSystem.SYSTEM.delete(location.toPath(), mustExist = false)
    } catch (e: Exception) {
        co.touchlab.kermit.Logger.withTag("SpottyFly").w(e) { "Couldn't delete a download" }
    }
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
    override suspend fun full() = koin.get<SpottyFlySpace>().check() != null
    override fun resume() = manager.resume()
    override fun enqueue(track: MetadataTrack) {
        manager.enqueue(track)
    }

    override fun cancel(downloadId: String) {
        manager.remove(downloadId)
    }
    override suspend fun locate(track: MetadataTrack): String? = files.find(track.id, track)?.location

    override suspend fun delete(location: String) = deleteDownload(location, device)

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
