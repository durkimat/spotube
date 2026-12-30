/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly.library

import kotlinx.serialization.Serializable
import org.spotube.plugin_interfaces.plugin_apis.metadata.album.MetadataAlbum
import org.spotube.plugin_interfaces.plugin_apis.metadata.artist.MetadataArtist
import org.spotube.plugin_interfaces.plugin_apis.metadata.playlist.MetadataPlaylist
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.spottyfly.ofHolyArrs
import kotlin.math.abs

@Serializable
data class SourcePlaylist(val playlist: MetadataPlaylist, val tracks: List<MetadataTrack>)

@Serializable
data class SourceAlbum(val album: MetadataAlbum.Detailed, val tracks: List<MetadataTrack>)

/** One service's library as it was at the last successful sync. */
@Serializable
data class SourceLibrary(
    val sourceId: String,
    val syncedAt: Long,
    val liked: List<MetadataTrack> = emptyList(),
    val playlists: List<SourcePlaylist> = emptyList(),
    val albums: List<SourceAlbum> = emptyList(),
    val artists: List<MetadataArtist.Detailed> = emptyList(),
) {
    val isEmpty get() = liked.isEmpty() && playlists.isEmpty() && albums.isEmpty() && artists.isEmpty()
}

/**
 * Every source's library seen as one. A song, album or artist held by several sources appears once,
 * under the id of its copy from the source ranked highest. Playlists are never merged.
 *
 * [sources] are in order of preference. An id in [keepIds] stays the shown one even if a higher
 * source gains a copy, so that what is already downloaded is still recognised.
 */
class CombinedLibrary(val sources: List<SourceLibrary>, keepIds: Set<String> = emptySet()) {

    private class Copy(val sourceId: String, val track: MetadataTrack)

    private class Group {
        val copies = mutableListOf<Copy>()
        lateinit var shown: MetadataTrack
    }

    private val groupById = HashMap<String, Group>()

    val playlists: List<SourcePlaylist>
    val liked: List<MetadataTrack>
    val albums: List<SourceAlbum>
    val artists: List<MetadataArtist.Detailed>

    private val playlistById: Map<String, SourcePlaylist>
    private val albumById: Map<String, SourceAlbum>
    private val artistById: Map<String, MetadataArtist.Detailed>
    private val likedIds: Set<String>

    init {
        matchTracks(keepIds)
        liked = shown(sources.flatMap { it.liked })
        likedIds = liked.mapTo(HashSet()) { it.id }

        playlists = sources.flatMap { it.playlists }
            .distinctBy { it.playlist.id }
            // A service can list a playlist with no name and no songs. It would show as a blank row
            // under nothing but "Cloud".
            .filterNot { it.playlist.title.isBlank() && it.tracks.isEmpty() }
            .map { SourcePlaylist(it.playlist, it.tracks.map(::shownFor)) }
        playlistById = playlists.associateBy { it.playlist.id }

        val albumCopies = merge(sources.flatMap { it.albums }, { it.album.id }) { albumKey(it.album) }
        albums = albumCopies.map { copies ->
            SourceAlbum(
                copies.first().album,
                shown(copies.flatMap { it.tracks })
                    .sortedWith(compareBy({ it.discNumber ?: 1 }, { it.trackNumber ?: Int.MAX_VALUE })),
            )
        }
        albumById = buildMap {
            albumCopies.zip(albums).forEach { (copies, merged) -> copies.forEach { put(it.album.id, merged) } }
        }

        val artistCopies = merge(sources.flatMap { it.artists }, { it.id }) { normalise(it.name) }
        artists = artistCopies.map { it.first() }
        artistById = buildMap {
            artistCopies.forEach { copies -> copies.forEach { put(it.id, copies.first()) } }
        }
    }

    private fun matchTracks(keepIds: Set<String>) {
        val byIsrc = HashMap<String, MutableList<Group>>()
        val byName = HashMap<String, MutableList<Group>>()
        val groups = mutableListOf<Group>()
        for (source in sources) {
            val tracks = source.liked.asSequence() +
                source.playlists.asSequence().flatMap { it.tracks } +
                source.albums.asSequence().flatMap { it.tracks }
            for (track in tracks) {
                if (track.id in groupById) continue
                val isrc = track.isrcCode?.filter { it.isLetterOrDigit() }?.uppercase()?.ifEmpty { null }
                val name = nameKey(track)
                // Two entries in one source are two different things, however alike they look.
                fun Group.free() = copies.none { it.sourceId == source.sourceId }
                val group = isrc?.let { byIsrc[it] }?.firstOrNull { it.free() }
                    ?: name?.let { byName[it] }?.firstOrNull { candidate ->
                        candidate.free() && candidate.copies.any { sameRecording(it.track, track, isrc) }
                    }
                    ?: Group().also { groups += it }
                group.copies += Copy(source.sourceId, track)
                groupById[track.id] = group
                if (isrc != null) byIsrc.getOrPut(isrc) { mutableListOf() }.let { if (group !in it) it += group }
                if (name != null) byName.getOrPut(name) { mutableListOf() }.let { if (group !in it) it += group }
            }
        }
        groups.forEach { group ->
            group.shown = (group.copies.firstOrNull { it.track.id in keepIds } ?: group.copies.first()).track
        }
    }

    private fun sameRecording(other: MetadataTrack, track: MetadataTrack, isrc: String?): Boolean {
        val theirs = other.isrcCode?.filter { it.isLetterOrDigit() }?.uppercase()?.ifEmpty { null }
        // Two different recording codes mean two recordings.
        if (isrc != null && theirs != null && isrc != theirs) return false
        return other.durationMs > 0 && track.durationMs > 0 &&
            abs(other.durationMs - track.durationMs) <= DURATION_SLACK_MS
    }

    private fun <T> merge(items: List<T>, id: (T) -> String, key: (T) -> String?): List<List<T>> {
        val merged = mutableListOf<MutableList<T>>()
        val byKey = HashMap<String, MutableList<MutableList<T>>>()
        items.distinctBy(id).forEach { item ->
            val alike = byKey.getOrPut(key(item) ?: "id:${id(item)}") { mutableListOf() }
            // HolyArrs knows its albums apart, even those of one artist with one name.
            val own = ofHolyArrs(id(item))
            val into = alike.firstOrNull { copies -> !own || copies.none { ofHolyArrs(id(it)) } }
                ?: mutableListOf<T>().also { alike += it; merged += it }
            into += item
        }
        return merged
    }

    private fun shownFor(track: MetadataTrack) = groupById[track.id]?.shown ?: track

    private fun shown(tracks: List<MetadataTrack>) = tracks.map(::shownFor).distinctBy { it.id }

    fun playlist(id: String): SourcePlaylist? = playlistById[id]
    fun album(id: String): SourceAlbum? = albumById[id]
    fun artist(id: String): MetadataArtist.Detailed? = artistById[id]
    fun track(id: String): MetadataTrack? = groupById[id]?.shown
    fun isLiked(trackId: String): Boolean = track(trackId)?.id in likedIds

    /** The copy of a song that [sourceId] itself holds, which its own audio can play directly. */
    fun copyFrom(trackId: String, sourceId: String): MetadataTrack? =
        groupById[trackId]?.copies?.firstOrNull { it.sourceId == sourceId }?.track

    /** The source holding this very copy of a song, if any does. */
    fun ownerOf(trackId: String): String? =
        groupById[trackId]?.copies?.firstOrNull { it.track.id == trackId }?.sourceId

    private val listHolders: Map<String, String> by lazy {
        buildMap {
            sources.forEach { source ->
                source.albums.forEach { put(it.album.id, source.sourceId) }
                source.artists.forEach { put(it.id, source.sourceId) }
            }
        }
    }

    /** The source an album or artist shown under this id is from. */
    fun holderOfList(id: String): String? = listHolders[id]

    fun knows(id: String): Boolean = id in groupById || id in albumById || id in artistById

    /** The sources holding a song, best first. */
    fun sourcesOf(trackId: String): List<String> = groupById[trackId]?.copies?.map { it.sourceId }.orEmpty()

    private fun holds(library: SourceLibrary, id: String) =
        library.playlists.any { it.playlist.id == id } || library.albums.any { it.album.id == id } ||
            library.artists.any { it.id == id }

    /** What [sourceId] calls the song [id], if it has it. */
    fun idOn(sourceId: String, id: String): String? = copyFrom(id, sourceId)?.id

    /**
     * [ids] as [sourceId] knows them, leaving out what only other services have: an id means
     * nothing to a service it did not come from.
     */
    fun idsFor(sourceId: String, ids: List<String>): List<String> = ids.mapNotNull { id ->
        copyFrom(id, sourceId)?.id ?: id.takeIf {
            (id !in groupById && sources.none { holds(it, id) }) ||
                sources.any { it.sourceId == sourceId && holds(it, id) }
        }
    }

    fun tracksByArtist(artistId: String): List<MetadataTrack> {
        val name = artist(artistId)?.name?.let(::normalise) ?: return emptyList()
        return groupById.values.map { it.shown }.distinctBy { it.id }
            .filter { track -> track.artists.any { normalise(it.name) == name } }
    }

    fun albumsByArtist(artistId: String): List<MetadataAlbum.Detailed> {
        val name = artist(artistId)?.name?.let(::normalise) ?: return emptyList()
        return albums.map { it.album }.filter { album -> album.artists.any { normalise(it.name) == name } }
    }

    fun searchTracks(query: String, limit: Int = 50): List<MetadataTrack> {
        val words = normalise(query)?.split(' ') ?: return emptyList()
        return groupById.values.asSequence().map { it.shown }.distinctBy { it.id }
            .filter { track ->
                val text = normalise("${track.title} ${track.artists.joinToString(" ") { it.name }}").orEmpty()
                words.all { it in text }
            }
            .take(limit).toList()
    }

    private companion object {
        const val DURATION_SLACK_MS = 3_000L

        /** "(feat. X)" and "- Remastered 2011" name the same song; "(Live)" and "(Remix)" do not. */
        val NOISE = Regex(
            """[(\[]\s*(feat\.?|ft\.?|featuring)\s[^)\]]*[)\]]|\s-\s(\d{4}\s)?remaster(ed)?(\s\d{4})?$|[(\[]\s*(\d{4}\s)?remaster(ed)?(\s\d{4})?\s*[)\]]""",
            RegexOption.IGNORE_CASE,
        )

        fun normalise(text: String): String? = text.lowercase()
            .replace("&", " and ")
            .map { if (it.isLetterOrDigit()) it else ' ' }
            .joinToString("")
            .split(' ').filter { it.isNotEmpty() }.joinToString(" ")
            .ifEmpty { null }

        fun nameKey(track: MetadataTrack): String? {
            val title = normalise(track.title.replace(NOISE, "")) ?: return null
            val artist = track.artists.firstOrNull()?.name?.let(::normalise) ?: return null
            return "$title|$artist"
        }

        fun albumKey(album: MetadataAlbum.Detailed): String? {
            val title = normalise(album.title.replace(NOISE, "")) ?: return null
            val artist = album.artists.firstOrNull()?.name?.let(::normalise) ?: return null
            return "$title|$artist"
        }
    }
}
