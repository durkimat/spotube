/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly.library

import kotlinx.coroutines.CancellationException
import org.spotube.plugin_interfaces.plugin_apis.metadata.album.MetadataAlbum
import org.spotube.plugin_interfaces.plugin_apis.metadata.artist.MetadataArtist
import org.spotube.plugin_interfaces.plugin_apis.metadata.common.PaginationResult
import org.spotube.plugin_interfaces.plugin_apis.metadata.common.PaginationStrategy
import org.spotube.plugin_interfaces.plugin_apis.metadata.playlist.MetadataPlaylist
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack

/** The reading half of a metadata plugin. Nothing here changes anything on the service. */
interface LibrarySource {
    suspend fun savedTracks(page: PaginationStrategy?): PaginationResult<MetadataTrack>
    suspend fun savedPlaylists(page: PaginationStrategy?): PaginationResult<MetadataPlaylist>
    suspend fun playlistTracks(id: String, page: PaginationStrategy?): PaginationResult<MetadataTrack>
    suspend fun savedAlbums(page: PaginationStrategy?): PaginationResult<MetadataAlbum.Detailed>
    suspend fun albumTracks(id: String, page: PaginationStrategy?): PaginationResult<MetadataTrack>
    suspend fun savedArtists(page: PaginationStrategy?): PaginationResult<MetadataArtist.Detailed>
}

private const val MAX_PAGES = 1_000

/** A playlist is read no further than this: a service's endless mix never runs out of pages. */
internal const val MAX_PLAYLIST_TRACKS = 5_000

/** Every item of a paged list. Some plugins report a total but no next page, so offsets fill in. */
internal suspend fun <T> readAll(
    most: Int = Int.MAX_VALUE,
    load: suspend (PaginationStrategy?) -> PaginationResult<T>,
): List<T> {
    val items = mutableListOf<T>()
    val asked = HashSet<PaginationStrategy?>()
    var page: PaginationStrategy? = null
    while (items.size < most && asked.size < MAX_PAGES && asked.add(page)) {
        val result = load(page)
        items += result.items
        if (result.items.isEmpty()) break
        page = result.nextPagination
            ?: if (items.size < result.totalCount) PaginationStrategy.Offset(items.size, result.items.size) else break
    }
    return if (items.size > most) items.subList(0, most).toList() else items
}

private suspend fun <T> attempt(read: suspend () -> T): Result<T> = try {
    Result.success(read())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}

/**
 * Reads [source] afresh. Whatever can't be read keeps what [previous] had, so a bad connection
 * never removes anything. Throws if nothing at all could be read, or if a library that had things
 * in it now claims to be empty.
 */
internal suspend fun readLibrary(
    sourceId: String,
    source: LibrarySource,
    previous: SourceLibrary?,
    now: Long,
): SourceLibrary {
    val liked = attempt { readAll(load = source::savedTracks) }
    val playlists = attempt { readAll(load = source::savedPlaylists) }
    val albums = attempt { readAll(load = source::savedAlbums) }
    val artists = attempt { readAll(load = source::savedArtists) }
    if (listOf(liked, playlists, albums, artists).all { it.isFailure }) throw liked.exceptionOrNull()!!

    val oldPlaylists = previous?.playlists.orEmpty().associateBy { it.playlist.id }
    val oldAlbums = previous?.albums.orEmpty().associateBy { it.album.id }
    val library = SourceLibrary(
        sourceId = sourceId,
        syncedAt = now,
        liked = liked.getOrElse { previous?.liked.orEmpty() },
        playlists = playlists.map { list ->
            list.map { playlist ->
                val tracks = attempt { readAll(MAX_PLAYLIST_TRACKS) { source.playlistTracks(playlist.id, it) } }
                SourcePlaylist(playlist, tracks.getOrElse { oldPlaylists[playlist.id]?.tracks.orEmpty() })
            }
        }.getOrElse { previous?.playlists.orEmpty() },
        albums = albums.map { list ->
            list.map { album ->
                // An album's songs don't change, so they are only read once.
                oldAlbums[album.id]?.takeIf { it.album.trackCount == album.trackCount && it.tracks.isNotEmpty() }
                    ?.copy(album = album)
                    ?: SourceAlbum(
                        album,
                        attempt { readAll { source.albumTracks(album.id, it) } }
                            .getOrElse { oldAlbums[album.id]?.tracks.orEmpty() },
                    )
            }
        }.getOrElse { previous?.albums.orEmpty() },
        artists = artists.getOrElse { previous?.artists.orEmpty() },
    )
    check(!library.isEmpty || previous == null || previous.isEmpty) {
        "The library came back empty, so the saved copy is kept"
    }
    return library
}
