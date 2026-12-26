/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.plugin_interfaces.plugin_apis.metadata.album.MetadataAlbum
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.modules.library.local.LocalMediaAlbum
import org.spotube.spotube.modules.library.local_tracks.media.LocalMediaTrack

/*
 * What counts as an album in the library. A song downloaded on its own, or as part of a playlist,
 * is a song: it doesn't make a mostly empty album appear.
 */

/** The albums whose download switch is on, and playlists that hold the whole of one album. */
internal fun spottyFlyDownloadedAlbums(lists: List<SpottyFlyMarkedList>): List<SpottyFlyDownloadedAlbum> =
    lists.mapNotNull { list ->
        val album = list.tracks.firstOrNull()?.album
        when (list.list.kind) {
            SpottyFlyListKind.Album -> SpottyFlyDownloadedAlbum(
                list.list.id,
                list.title.ifBlank { album?.title.orEmpty() },
                list.image.ifBlank { album?.thumbnails?.firstOrNull()?.url.orEmpty() },
                album?.artists?.map { it.name }.orEmpty(),
            )
            SpottyFlyListKind.Playlist -> spottyFlyWholeAlbum(list.tracks)?.let {
                SpottyFlyDownloadedAlbum(
                    it.id, it.title, it.thumbnails.firstOrNull()?.url.orEmpty(), it.artists.map { one -> one.name },
                )
            }
            SpottyFlyListKind.LikedSongs -> null
        }
    }.filter { it.title.isNotBlank() }.distinctBy { it.id }

internal data class SpottyFlyDownloadedAlbum(
    val id: String,
    val title: String,
    val image: String,
    val artists: List<String>,
)

/** The album [tracks] make up, when they are every song of one album and nothing else. */
internal fun spottyFlyWholeAlbum(tracks: List<MetadataTrack>): MetadataAlbum.Detailed? {
    val album = tracks.firstOrNull()?.album ?: return null
    if (album.id.isBlank() || album.trackCount < 2) return null
    if (tracks.any { it.album?.id != album.id }) return null
    return album.takeIf { tracks.distinctBy { it.id }.size == album.trackCount }
}

/**
 * Albums among the listener's own files on the phone. The app's downloads are left out, as they
 * show as what they were downloaded as, and so is an album with only one song to it.
 */
internal fun spottyFlyPhoneAlbums(
    albums: List<LocalMediaAlbum>,
    downloaded: List<MetadataTrack>,
): List<LocalMediaAlbum> {
    val others = spottyFlyNotDownloads(albums.flatMap { it.tracks }, downloaded).toHashSet()
    return albums.filter { album -> album.tracks.count { it in others } >= 2 }
}

/** Those of [files] that aren't the app's own downloads, going by title and artist. */
internal fun spottyFlyNotDownloads(files: List<LocalMediaTrack>, downloaded: List<MetadataTrack>): List<LocalMediaTrack> {
    val ours = downloaded.groupBy({ it.title.trim().lowercase() }) { track ->
        track.artists.map { it.name.trim().lowercase() }
    }
    return files.filter { file ->
        val artists = file.artists.flatMap { it.split(';', ',') }.map { it.trim().lowercase() }
        ours[file.name.trim().lowercase()].orEmpty().none { names -> names.any { it in artists } }
    }
}
