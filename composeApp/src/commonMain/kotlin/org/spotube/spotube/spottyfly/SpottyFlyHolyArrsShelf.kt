/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.spotube.plugin_interfaces.plugin_apis.metadata.album.MetadataAlbum
import org.spotube.plugin_interfaces.plugin_apis.metadata.album.MetadataAlbumType
import org.spotube.plugin_interfaces.plugin_apis.metadata.artist.MetadataArtist
import org.spotube.plugin_interfaces.plugin_apis.metadata.common.PaginationResult
import org.spotube.plugin_interfaces.plugin_apis.metadata.common.PaginationStrategy
import org.spotube.plugin_interfaces.plugin_apis.metadata.common.Thumbnail
import org.spotube.plugin_interfaces.plugin_apis.metadata.playlist.MetadataPlaylist
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.spottyfly.library.CombinedLibrary
import org.spotube.spotube.spottyfly.library.LibrarySource
import org.spotube.spotube.spottyfly.library.SpottyFlyCollection
import kotlin.time.Duration.Companion.minutes

private const val ALBUM = "$HOLYARRS_ID:album:"
private const val ARTIST = "$HOLYARRS_ID:artist:"
private const val SONG = "$HOLYARRS_ID:song:"

/** Whether an id is one this app gave to something in the HolyArrs library. It means nothing to any service. */
internal fun ofHolyArrs(id: String): Boolean = id.startsWith("$HOLYARRS_ID:")

/** Where in the library a song shown from it is. */
internal class HolyPlace(val artist: Int, val album: Int, val at: String)

internal fun holyPlace(id: String): HolyPlace? {
    if (!id.startsWith(SONG)) return null
    val parts = id.removePrefix(SONG).split(':', limit = 3)
    return HolyPlace(parts.getOrNull(0)?.toIntOrNull() ?: return null, parts.getOrNull(1)?.toIntOrNull() ?: return null, parts.getOrNull(2) ?: return null)
}

/** The source holding this very copy of a song, HolyArrs included. */
internal fun CombinedLibrary?.holderOf(trackId: String): String? =
    this?.ownerOf(trackId) ?: HOLYARRS_ID.takeIf { ofHolyArrs(trackId) }

/**
 * Lists what the HolyArrs library has files for. Albums it only wants are left out, and of an album
 * that is partly there, only the songs that are.
 *
 * [read] throws when there is no answer. [picture] makes an address for a cover this phone can open.
 */
internal class HolyLibrarySource(
    private val read: suspend (path: String, query: List<Pair<String, String>>) -> JsonElement,
    private val picture: (path: String) -> String,
) : LibrarySource {
    private class Listing(val artists: List<MetadataArtist.Detailed>, val albums: List<MetadataAlbum.Detailed>)

    private var listing: Result<Listing>? = null
    private val artistOf = HashMap<String, Int>()

    /** Read once, and everything asked of this source fails with it: half a library is no library. */
    private suspend fun listing(): Listing {
        listing?.let { return it.getOrThrow() }
        val made = try {
            Result.success(list())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        listing = made
        return made.getOrThrow()
    }

    private suspend fun list(): Listing {
        val titles = read("/api/v1/titles", listOf("kind" to "artist", "brief" to "1"))["titles"] as? JsonArray
            ?: error("No list of artists")
        val artists = mutableListOf<MetadataArtist.Detailed>()
        val albums = mutableListOf<MetadataAlbum.Detailed>()
        for (title in titles) {
            val number = title["id"].whole() ?: continue
            val held = ((read("/api/v1/titles/$number/albums", emptyList())["albums"] as? JsonArray) ?: error("No list of albums"))
                .filter { (it["in_library"].whole() ?: 0) > 0 && it["id"].whole() != null }
            if (held.isEmpty()) continue
            val name = title["name"].text()
            val image = ((title["artwork"] as? JsonArray)?.firstOrNull()).text()
                .removePrefix("/api/v1/artwork/").takeIf { it.isNotEmpty() && '/' !in it }
            val pictures = listOfNotNull(image?.let { Thumbnail(picture("art/$it"), 300, 300) })
            val artist = MetadataArtist.Basic("$ARTIST$number", name, pictures, null)
            artists += MetadataArtist.Detailed(emptyList(), null, null, artist.id, name, pictures, null)
            held.sortedByDescending { it["release_date"].text() }.forEach { album ->
                val id = album["id"].whole()!!
                artistOf["$ALBUM$id"] = number
                val kinds = (album["secondary_types"] as? JsonArray).orEmpty().map { it.text() }
                albums += MetadataAlbum.Detailed(
                    releaseDate = album["release_date"].text().take(10).ifEmpty { null },
                    genres = emptyList(),
                    // What is there, so that a song arriving has the album read again.
                    trackCount = album["in_library"].whole() ?: 0,
                    id = "$ALBUM$id",
                    title = album["name"].text(),
                    description = null,
                    thumbnails = listOf(Thumbnail(picture("cover/$id"), 300, 300)),
                    albumType = when {
                        "compilation" in kinds -> MetadataAlbumType.Collection
                        album["type"].text().lowercase() in setOf("single", "ep") -> MetadataAlbumType.Single
                        else -> MetadataAlbumType.Album
                    },
                    artists = listOf(artist),
                    externalUri = null,
                )
            }
        }
        return Listing(artists, albums)
    }

    private fun <T> all(items: List<T>) = PaginationResult(items, items.size, null)

    override suspend fun savedTracks(page: PaginationStrategy?): PaginationResult<MetadataTrack> {
        listing()
        return all(emptyList())
    }

    override suspend fun savedPlaylists(page: PaginationStrategy?): PaginationResult<MetadataPlaylist> {
        listing()
        return all(emptyList())
    }

    override suspend fun playlistTracks(id: String, page: PaginationStrategy?) = all(emptyList<MetadataTrack>())

    override suspend fun savedAlbums(page: PaginationStrategy?) = all(listing().albums)

    override suspend fun savedArtists(page: PaginationStrategy?) = all(listing().artists)

    override suspend fun albumTracks(id: String, page: PaginationStrategy?): PaginationResult<MetadataTrack> {
        val album = listing().albums.first { it.id == id }
        val number = id.removePrefix(ALBUM)
        val tracks = read("/api/v1/albums/$number/tracks", emptyList())["tracks"] as? JsonArray ?: error("No list of songs")
        return all(tracks.filter { holyFile(it) != null }.map { track ->
            MetadataTrack(
                id = "$SONG${artistOf[id]}:$number:${holyAt(track)}",
                title = track["name"].text(),
                durationMs = track["length_ms"].whole()?.toLong() ?: 0L,
                trackNumber = track["number"].whole(),
                discNumber = track["disc"].whole(),
                artists = album.artists,
                album = album,
                thumbnails = album.thumbnails,
                explicit = null, popularity = null, isrcCode = null, externalUri = null,
            )
        })
    }
}

/**
 * Keeps [shelf], the saved copy of the HolyArrs library, up to date: when HolyArrs comes within
 * reach, when something asked for arrives, and otherwise now and then.
 */
internal fun CoroutineScope.keepHolyArrsShelf(holyArrs: SpottyFlyHolyArrs, shelf: SpottyFlyCollection, metered: () -> Boolean) = launch {
    val clock = flow {
        while (true) {
            emit(Unit)
            delay(15.minutes)
        }
    }
    fun progress(wishes: List<HolyWish>) = wishes.sumOf { it.held + it.arrived.size }
    var account = holyArrs.account.value.let { it.server to it.ready }
    var arrived = progress(holyArrs.wishes.value)
    // Never more than one look at a time, and none cut short: the first can take a while.
    combine(
        holyArrs.account.map { it.server to it.ready }.distinctUntilChanged(), holyArrs.reachable,
        holyArrs.wishes.map(::progress).distinctUntilChanged(), clock,
    ) { now, reachable, progress, _ -> Triple(now, reachable, progress) }.conflate().collect { (now, reachable, progress) ->
        if (now != account) {
            shelf.remove(HOLYARRS_ID)
            account = now
        }
        if (!now.second || !reachable) return@collect
        val unfinished = shelf.current()?.albums.orEmpty().any { it.tracks.isEmpty() }
        shelf.sync(force = progress > arrived || (unfinished && !metered()), onlyNew = metered())
        arrived = progress
    }
}

private operator fun JsonElement?.get(name: String): JsonElement? = (this as? JsonObject)?.get(name)

private fun JsonElement?.text(): String = (this as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()

private fun JsonElement?.whole(): Int? = (this as? JsonPrimitive)?.content?.toIntOrNull()
