package org.spotube.spotube.spottyfly

import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpottyFlyPlaylistsTest {
    private fun song(id: String, source: String = "a") =
        OwnSong(MetadataTrack(id, "Song $id", 1000, 1, 1, emptyList(), null, null, false, null, null, null), source)

    private suspend fun inFolder(test: suspend (Path) -> Unit) {
        val dir = Files.createTempDirectory("own").toString().toPath()
        try {
            test(dir)
        } finally {
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun keepsSongsFromSeveralSourcesInTheOrderAdded() = runTest {
        inFolder { dir ->
            var clock = 5L
            val store = SpottyFlyPlaylists(dir, now = { clock })
            val first = store.create("  Mix ", songs = listOf(song("1", "a")))
            val second = store.create("Other")
            // Two made in the same millisecond are still two.
            assertNotEquals(first.id, second.id)
            assertTrue(isOwnPlaylist(first.id))
            store.add(first.id, listOf(song("2", "b"), song("1", "c"), song("2", "b")))

            val again = SpottyFlyPlaylists(dir).find(first.id)!!
            assertEquals("Mix", again.name)
            assertEquals(listOf("1" to "a", "2" to "b"), again.songs.map { it.track.id to it.source })

            store.remove(first.id, listOf("1"))
            store.edit(first.id, name = "", description = "about")
            val changed = SpottyFlyPlaylists(dir).find(first.id)!!
            assertEquals("Mix", changed.name)
            assertEquals("about", changed.description)
            assertEquals(listOf("2"), changed.songs.map { it.track.id })

            store.delete(first.id)
            assertNull(SpottyFlyPlaylists(dir).find(first.id))
            assertEquals(listOf("Other"), store.playlists.value.map { it.name })
        }
    }

    @Test
    fun aDeletedPlaylistTakesItsPictureWithIt() = runTest {
        inFolder { dir ->
            val store = SpottyFlyPlaylists(dir)
            val made = store.create("Mix", picture = byteArrayOf(1, 2))
            val path = store.picturePath(made)!!.toPath()
            assertTrue(FileSystem.SYSTEM.exists(path))
            store.delete(made.id)
            assertFalse(FileSystem.SYSTEM.exists(path))
        }
    }

    @Test
    fun theProfileIsKeptAndItsPictureReplaced() = runTest {
        inFolder { dir ->
            var clock = 1L
            val store = SpottyFlyProfile(dir, now = { clock++ })
            assertEquals(OwnProfile(), store.profile.value)
            store.setName(" Sam ")
            store.setPicture(byteArrayOf(1))
            val old = store.picturePath(store.profile.value)!!.toPath()
            store.setPicture(byteArrayOf(2))
            assertFalse(FileSystem.SYSTEM.exists(old))
            val again = SpottyFlyProfile(dir)
            assertEquals("Sam", again.profile.value.name)
            again.setPicture(null)
            assertNull(again.picturePath(again.profile.value))
        }
    }

    @Test
    fun onlyASmallPngCanMarkASource() = runTest {
        inFolder { dir ->
            var clock = 1L
            val store = SpottyFlySourcePictures(dir, now = { clock++ })
            val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0)
            assertFalse(store.set("id/1", "not a picture".encodeToByteArray()))
            assertFalse(store.set("id/1", png.copyOf(3 * 1024 * 1024)))
            assertTrue(store.set("id/1", png))
            val first = store.pathFor(store.paths.value, "id/1")!!
            assertTrue(store.set("id/1", png))
            assertNotEquals(first, store.pathFor(store.paths.value, "id/1"))
            assertEquals(1, SpottyFlySourcePictures(dir).paths.value.size)
            store.reset("id/1")
            assertNull(store.pathFor(store.paths.value, "id/1"))
        }
    }
}
