/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toPath
import okio.FileSystem
import java.nio.file.Files
import org.spotube.plugin_interfaces.plugin_apis.metadata.album.MetadataAlbum
import org.spotube.plugin_interfaces.plugin_apis.metadata.artist.MetadataArtist
import org.spotube.plugin_interfaces.plugin_apis.metadata.common.PaginationResult
import org.spotube.plugin_interfaces.plugin_apis.metadata.common.PaginationStrategy
import org.spotube.plugin_interfaces.plugin_apis.metadata.playlist.MetadataPlaylist
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.spottyfly.library.CombinedLibrary
import org.spotube.spotube.spottyfly.library.LibrarySource
import org.spotube.spotube.spottyfly.library.SourceLibrary
import org.spotube.spotube.spottyfly.library.SourcePlaylist
import org.spotube.spotube.spottyfly.library.SpottyFlyCollection
import org.spotube.spotube.spottyfly.library.libraryOrder
import org.spotube.spotube.spottyfly.library.pageOf
import org.spotube.spotube.spottyfly.library.readAll
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun song(id: String, title: String = id, artist: String = "Band", ms: Long = 200_000, isrc: String? = null) =
    MetadataTrack(
        id = id, title = title, durationMs = ms, trackNumber = null, discNumber = null,
        artists = listOf(MetadataArtist.Basic("a-$artist", artist, emptyList(), null)), album = null,
        thumbnails = null, explicit = null, popularity = null, isrcCode = isrc, externalUri = null,
    )

private fun playlist(id: String, vararg tracks: MetadataTrack) = SourcePlaylist(
    MetadataPlaylist(id, "Mix", null, emptyList(), tracks.size, null, null), tracks.toList(),
)

private class FakeSource(
    var liked: List<MetadataTrack> = emptyList(),
    var playlists: List<SourcePlaylist> = emptyList(),
) : LibrarySource {
    var down = false
    var playlistsBroken = false

    private fun <T> page(items: List<T>, page: PaginationStrategy?): PaginationResult<T> {
        check(!down) { "no connection" }
        return pageOf(items, page, 2)
    }

    override suspend fun savedTracks(page: PaginationStrategy?) = page(liked, page)
    override suspend fun savedPlaylists(page: PaginationStrategy?) = page(playlists.map { it.playlist }, page)
    override suspend fun playlistTracks(id: String, page: PaginationStrategy?): PaginationResult<MetadataTrack> {
        check(!playlistsBroken) { "dropped" }
        return page(playlists.first { it.playlist.id == id }.tracks, page)
    }

    override suspend fun savedAlbums(page: PaginationStrategy?) = page(emptyList<MetadataAlbum.Detailed>(), page)
    override suspend fun albumTracks(id: String, page: PaginationStrategy?) = page(emptyList<MetadataTrack>(), page)
    override suspend fun savedArtists(page: PaginationStrategy?) = page(emptyList<MetadataArtist.Detailed>(), page)
}

class SpottyFlyCollectionTest {
    private fun library(source: String, vararg liked: MetadataTrack) = SourceLibrary(source, 0, liked.toList())

    @Test
    fun `the same recording on two services appears once, as the first service's copy`() {
        val combined = CombinedLibrary(
            listOf(
                library("jelly", song("j1", "Harbour Lights", isrc = "GB-AAA-11-00001")),
                library("tube", song("t1", "Harbour Lights (2011 Remaster)", isrc = "GBAAA1100001")),
            ),
        )
        assertEquals(listOf("j1"), combined.liked.map { it.id })
        assertEquals("t1", combined.copyFrom("j1", "tube")?.id)
        assertEquals("j1", combined.track("t1")?.id)
        assertTrue(combined.isLiked("t1"))
    }

    @Test
    fun `without codes, title, artist and length have to agree`() {
        val combined = CombinedLibrary(
            listOf(
                library("jelly", song("j1", "Harbour Lights")),
                library(
                    "tube",
                    song("t1", "harbour lights (feat. Someone)", ms = 201_500),
                    song("t2", "Harbour Lights (Live)"),
                    song("t3", "Harbour Lights", ms = 260_000),
                    song("t4", "Harbour Lights", artist = "Other"),
                ),
            ),
        )
        assertEquals(listOf("j1", "t2", "t3", "t4"), combined.liked.map { it.id })
    }

    @Test
    fun `different codes and two entries from one service are never merged`() {
        val combined = CombinedLibrary(
            listOf(
                library("jelly", song("j1", "One", isrc = "AAA"), song("j2", "Two"), song("j3", "Two")),
                library("tube", song("t1", "One", isrc = "BBB")),
            ),
        )
        assertEquals(listOf("j1", "j2", "j3", "t1"), combined.liked.map { it.id })
    }

    @Test
    fun `a playlist with no name and no songs is left out`() {
        fun nameless(id: String, vararg tracks: MetadataTrack) =
            playlist(id, *tracks).let { it.copy(playlist = it.playlist.copy(title = "")) }
        val lists = listOf(nameless("blank"), nameless("unnamed", song("j1")), playlist("new"))
        val combined = CombinedLibrary(listOf(library("jelly").copy(playlists = lists)))
        assertEquals(listOf("unnamed", "new"), combined.playlists.map { it.playlist.id })
    }

    @Test
    fun `a downloaded copy stays the shown one`() {
        val sources = listOf(library("jelly", song("j1", "One")), library("tube", song("t1", "One")))
        assertEquals(listOf("t1"), CombinedLibrary(sources, keepIds = setOf("t1")).liked.map { it.id })
    }

    @Test
    fun `playlists stay separate and are sent only ids their own service knows`() {
        val combined = CombinedLibrary(
            listOf(
                SourceLibrary("jelly", 0, playlists = listOf(playlist("jp", song("j1", "One")))),
                SourceLibrary("tube", 0, playlists = listOf(playlist("tp", song("t1", "One"), song("t2", "Two")))),
            ),
        )
        assertEquals(listOf("jp", "tp"), combined.playlists.map { it.playlist.id })
        assertEquals(listOf("j1", "t2"), combined.playlist("tp")!!.tracks.map { it.id })
        assertEquals(listOf("j1", "new"), combined.idsFor("jelly", listOf("t1", "t2", "tp", "new")))
    }

    @Test
    fun `the selected library leads and unknown ones are left out`() {
        val saved = listOf(SpottyFlySource("b", true), SpottyFlySource("a", true), SpottyFlySource("c", false))
        assertEquals(listOf("a", "b"), libraryOrder("a", saved, setOf("a", "b", "c")))
        assertEquals(listOf("a"), libraryOrder("a", null, setOf("a", "b")))
    }

    @Test
    fun `every page is read, even when no next page is given`() = runBlocking {
        val all = (1..5).toList()
        assertEquals(all, readAll { pageOf(all, it, 2) })
        assertEquals(all, readAll { pageOf(all, it, 2).copy(nextPagination = null) })
    }

    @Test
    fun `a failed or empty read removes nothing and the copy survives a restart`() = runBlocking {
        val dir = Files.createTempDirectory("library").toString().toPath()
        val source = FakeSource(
            liked = listOf(song("1"), song("2"), song("3")),
            playlists = listOf(playlist("p", song("4"))),
        )
        var time = 1L
        fun collection() = SpottyFlyCollection(
            dir, { listOf("jelly") }, { source }, CoroutineScope(coroutineContext),
            fileSystem = FileSystem.SYSTEM, now = { time },
        )
        val first = collection()
        assertNull(first.current())
        first.sync()
        assertEquals(3, first.current()!!.liked.size)

        source.down = true
        first.sync(force = true)
        assertEquals(3, first.current()!!.liked.size)
        assertTrue(first.status.value.sources.getValue("jelly").failed)

        source.down = false
        source.liked = emptyList()
        source.playlists = emptyList()
        first.sync(force = true)
        assertEquals(3, first.current()!!.liked.size)

        source.liked = listOf(song("1"))
        source.playlists = listOf(playlist("p", song("4")))
        source.playlistsBroken = true
        first.sync(force = true)
        assertEquals(1, first.current()!!.liked.size)
        assertEquals(listOf("4"), first.current()!!.playlist("p")!!.tracks.map { it.id })

        source.down = true
        assertEquals(1, collection().current()!!.liked.size)
    }
}
