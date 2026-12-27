/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import org.spotube.spotube.core.network.connectivity.NetworkStatus
import org.spotube.spotube.modules.album.AlbumRepository
import org.spotube.spotube.modules.downloads.DownloadManager
import org.spotube.spotube.modules.downloads.DownloadStatus
import org.spotube.spotube.modules.library.LibraryRepository

/**
 * Tells HolyArrs what the listener shows they want to keep: songs they like, albums they save, and
 * downloads. Playing something is not enough. What was liked or saved before now is left alone.
 */
internal class SpottyFlyHolyArrsFeed(
    private val holyArrs: SpottyFlyHolyArrs,
    private val favourites: SpottyFlyFavourites,
    private val downloader: SpottyFlyDownloader,
    private val manager: DownloadManager,
    private val network: StateFlow<NetworkStatus>,
    // Looked up when first needed: they pull in the plugins, which needn't start just for this.
    private val library: () -> LibraryRepository,
    private val albums: () -> AlbumRepository,
    private val scope: CoroutineScope,
) {
    fun start() {
        holyArrs.onArrived = { songs, fetch ->
            val listed = downloader.lists.value.flatMapTo(HashSet()) { list -> list.tracks.map { it.id } }
            songs.forEach { song ->
                when (song.id) {
                    in listed -> downloader.retry(song.id)
                    in fetch -> {
                        manager.downloadsFlow.value
                            .filter { it.track?.id == song.id && it.status is DownloadStatus.Failed }
                            .forEach { manager.remove(it.id) }
                        manager.enqueue(song)
                    }
                }
            }
        }
        holyArrs.start()

        each { network.collect { holyArrs.nudge() } }
        each {
            var before = favourites.tracks.value.mapTo(HashSet()) { it.id }
            favourites.tracks.collect { liked ->
                liked.filter { it.id !in before }.forEach { holyArrs.wish(it) }
                before = liked.mapTo(HashSet()) { it.id }
            }
        }
        each {
            library().albumsSavedNow.collect { id ->
                try {
                    val album = albums().getAlbumInfo(id)?.first ?: return@collect
                    holyArrs.wishAlbum(
                        album.artists.firstOrNull()?.name.orEmpty(), album.title,
                        album.thumbnails.firstOrNull()?.url.orEmpty(), album.releaseDate,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.withTag("SpottyFly").w { "Couldn't read a saved album: ${e::class.simpleName}" }
                }
            }
        }
        each {
            var before = downloader.lists.value.mapTo(HashSet()) { it.list }
            downloader.lists.drop(1).collect { lists ->
                lists.filter { it.list !in before && it.list.kind == SpottyFlyListKind.Album }.forEach { album ->
                    val first = album.tracks.firstOrNull()
                    val artist = first?.album?.artists?.firstOrNull() ?: first?.artists?.firstOrNull()
                    holyArrs.wishAlbum(
                        artist?.name.orEmpty(), album.title.ifBlank { first?.album?.title.orEmpty() },
                        album.image, first?.album?.releaseDate,
                    )
                }
                before = lists.mapTo(HashSet()) { it.list }
            }
        }
        each {
            // Only what the usual sources couldn't supply: a long playlist would otherwise ask for every album on it.
            combine(downloader.lists, downloader.reasons, holyArrs.account) { lists, reasons, account ->
                if (!account.ready) emptyList()
                else lists.flatMap { list -> list.tracks.filter { it.id in reasons }.map { it to list } }
            }.collect { stuck ->
                stuck.forEach { (song, list) ->
                    val album = list.takeIf { it.list.kind == SpottyFlyListKind.Album }
                    holyArrs.wish(song, album?.title, album?.image.orEmpty())
                }
            }
        }
        each {
            // Songs downloaded by themselves.
            val seen = HashSet<Pair<String, Boolean>>()
            manager.downloadsFlow.collect { items ->
                val listed by lazy { downloader.lists.value.flatMapTo(HashSet()) { list -> list.tracks.map { it.id } } }
                for (item in items) {
                    val song = item.track ?: continue
                    val failed = item.status is DownloadStatus.Failed
                    if (item.id to failed in seen || song.id in listed) continue
                    seen += item.id to failed
                    holyArrs.wish(song, fetch = failed)
                }
            }
        }
    }

    private fun each(what: suspend () -> Unit) = scope.launch {
        try {
            what()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.withTag("SpottyFly").w(e) { "HolyArrs stopped hearing of something" }
        }
    }
}
