package org.spotube.spotube.spottyfly

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toPath
import org.spotube.plugin_interfaces.plugin_apis.metadata.playlist.MetadataPlaylist
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun song(id: String, title: String = id) = MetadataTrack(
    id = id, title = title, durationMs = 1000, trackNumber = null, discNumber = null, artists = emptyList(),
    album = null, thumbnails = null, explicit = null, popularity = null, isrcCode = null, externalUri = null,
)

private class FakeService : SyncService {
    var signedIn: String? = "s"
    val names = mutableMapOf<String, String>()
    val songs = mutableMapOf<String, List<MetadataTrack>>()
    var refuses = setOf<String>()

    override fun current() = signedIn
    override suspend fun owned() = names.map { (id, name) ->
        MetadataPlaylist(id, name, "", emptyList(), songs[id].orEmpty().size, null, null)
    }
    override suspend fun tracks(playlistId: String) = songs[playlistId].orEmpty()
    override suspend fun create(name: String, description: String): String {
        val id = "p${names.size}"
        names[id] = name
        return id
    }
    override suspend fun rename(playlistId: String, name: String) {
        names[playlistId] = name
    }
    override suspend fun add(playlistId: String, trackIds: List<String>) {
        songs[playlistId] = songs[playlistId].orEmpty() + trackIds.filterNot { it in refuses }.map { song(it) }
    }
    override suspend fun remove(playlistId: String, trackIds: List<String>) {
        songs[playlistId] = songs[playlistId].orEmpty().filterNot { it.id in trackIds }
    }
    override suspend fun idFor(song: OwnSong): String? = null
    override fun changed() = Unit
}

class SpottyFlySyncTest {
    private val service = FakeService()
    private var time = 1L
    private val store = SpottyFlyPlaylists(createTempDirectory("sync").toString().toPath()) { time++ }
    private val sync = SpottyFlySync(store, service, CoroutineScope(Dispatchers.Unconfined)) { time++ }

    private fun mine(id: String) = store.find(id)!!.songs.map { it.track.id }
    private fun theirs(id: String) = service.songs[id].orEmpty().map { it.id }

    private fun own(vararg ids: String) = ids.map { OwnSong(song(it), "s") }

    @Test
    fun makesOneThereAndKeepsBothInStep() = runBlocking {
        val made = store.create("Mix", songs = own("a", "b") + OwnSong(song("radio"), "other"))
        assertTrue(sync.createFor(made.id))
        val remote = store.find(made.id)!!.link!!.remoteId
        assertEquals("Mix", service.names[remote])
        assertEquals(listOf("a", "b"), theirs(remote))
        assertEquals(listOf("radio"), store.find(made.id)!!.let { it.link!!.missingFrom(it.songs) }.map { it.track.id })

        service.songs[remote] = listOf(song("a"), song("c"))
        store.add(made.id, own("d"))
        assertTrue(sync.sync(made.id))
        assertEquals(listOf("a", "radio", "d", "c"), mine(made.id))
        assertEquals(listOf("a", "c", "d"), theirs(remote))
    }

    @Test
    fun joiningKeepsTheSongsOfBoth() = runBlocking {
        service.names["x"] = "Theirs"
        service.songs["x"] = listOf(song("b"), song("c"))
        val made = store.create("Mine", songs = own("a", "b"))
        assertTrue(sync.join(made.id, "x"))
        assertEquals("Theirs", store.find(made.id)!!.name)
        assertEquals(listOf("a", "b", "c"), mine(made.id))
        assertEquals(listOf("b", "c", "a"), theirs("x"))
    }

    @Test
    fun aRenameGoesEitherWay() = runBlocking {
        val made = store.create("One", songs = own("a"))
        sync.createFor(made.id)
        val remote = store.find(made.id)!!.link!!.remoteId
        service.names[remote] = "Two"
        sync.sync(made.id)
        assertEquals("Two", store.find(made.id)!!.name)
        store.edit(made.id, name = "Three")
        sync.sync(made.id)
        assertEquals("Three", service.names[remote])
    }

    @Test
    fun aPlaylistGoneThereStopsSyncingAndStaysHere() = runBlocking {
        service.names["other"] = "Another"
        val made = store.create("Mix", songs = own("a"))
        sync.createFor(made.id)
        service.names.remove(store.find(made.id)!!.link!!.remoteId)
        assertTrue(sync.sync(made.id))
        assertNull(store.find(made.id)!!.link)
        assertEquals(listOf("a"), mine(made.id))
    }

    @Test
    fun anEmptiedOrUnreachableServiceTakesNothingAway() = runBlocking {
        val made = store.create("Mix", songs = own("a", "b"))
        sync.createFor(made.id)
        val remote = store.find(made.id)!!.link!!.remoteId
        service.songs[remote] = emptyList()
        sync.sync(made.id)
        sync.sync(made.id)
        assertEquals(listOf("a", "b"), mine(made.id))
        service.signedIn = null
        assertFalse(sync.sync(made.id))
        assertEquals(listOf("a", "b"), mine(made.id))
    }

    @Test
    fun aSongTheServiceWontTakeStaysHere() = runBlocking {
        service.refuses = setOf("b")
        val made = store.create("Mix", songs = own("a", "b"))
        sync.createFor(made.id)
        sync.sync(made.id)
        assertEquals(listOf("a", "b"), mine(made.id))
        assertEquals(listOf("b"), store.find(made.id)!!.let { it.link!!.missingFrom(it.songs) }.map { it.track.id })
    }
}
