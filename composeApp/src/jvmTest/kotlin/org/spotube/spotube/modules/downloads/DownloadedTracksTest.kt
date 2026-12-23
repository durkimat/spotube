/*
 * Copyright (C) 2026 Kingkor Roy Tirtho and Spotube Contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package org.spotube.spotube.modules.downloads

import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toPath
import org.spotube.plugin_interfaces.plugin_apis.metadata.artist.MetadataArtist
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DownloadedTracksTest {
    private val root: File = Files.createTempDirectory("downloads-test").toFile()
    private val folder = File(root, "Spotube").apply { mkdirs() }
    private val index = File(root, "data/index.json").absolutePath.toPath()

    private fun store() = DownloadedTracks(index, { folder.absolutePath }, FileSystem.SYSTEM)

    private fun file(name: String, content: String = "audio") =
        File(folder, name).apply { writeText(content) }

    private fun track(id: String, title: String = "Song", artist: String = "Artist") = MetadataTrack(
        id = id, title = title, durationMs = 1000, trackNumber = 1, discNumber = 1,
        artists = listOf(MetadataArtist.Basic("a", artist, emptyList(), null)),
        album = null, thumbnails = null, explicit = false, popularity = null,
        isrcCode = null, externalUri = null)

    @AfterTest
    fun cleanUp() {
        root.deleteRecursively()
    }

    @Test
    fun recordedDownloadIsFoundAfterRestart() = runBlocking<Unit> {
        val saved = file("Artist - Song.m4a")
        store().record("t1", saved.absolutePath, "audio/mp4")

        val found = store().find("t1")

        assertEquals(DownloadedTrack(saved.absolutePath, 5, "audio/mp4"), found)
    }

    @Test
    fun deletedOrTruncatedFileIsNotUsed() = runBlocking<Unit> {
        val saved = file("Artist - Song.m4a")
        val store = store()
        store.record("t1", saved.absolutePath, "audio/mp4")

        saved.writeText("au")
        assertNull(store.find("t1"))
        saved.delete()
        assertNull(store.find("t1"))
    }

    @Test
    fun downloadFromBeforeTheIndexIsFoundByName() = runBlocking<Unit> {
        val saved = file("Artist - What_.webm")

        val found = store().find("t1", track("t1", title = "What?"))

        assertEquals(saved.absolutePath, found?.location)
        assertEquals("audio/webm", found?.contentType)
        // Now indexed, so the id alone is enough.
        assertEquals(saved.absolutePath, store().find("t1")?.location)
    }

    @Test
    fun namesThatSanitisingBlanksOutAreNotGuessed() = runBlocking<Unit> {
        file("__ - __.m4a")

        assertNull(store().find("t1", track("t1", title = "残酷", artist = "高橋")))
    }

    @Test
    fun sameSongOnTwoReleasesKeepsBothRecords() = runBlocking<Unit> {
        val saved = file("Artist - Song.m4a")
        val store = store()
        store.record("t1", saved.absolutePath, "audio/mp4")
        store.record("t2", saved.absolutePath, "audio/mp4")

        assertEquals(saved.absolutePath, store.find("t1")?.location)
        assertEquals(saved.absolutePath, store.find("t2")?.location)
    }

    @Test
    fun fileOverwrittenByDifferentAudioNoLongerBelongsToTheEarlierTrack() = runBlocking<Unit> {
        val saved = file("Artist - Song.m4a")
        val store = store()
        store.record("t1", saved.absolutePath, "audio/mp4")
        saved.writeText("different audio")
        store.record("t2", saved.absolutePath, "audio/mp4")

        assertNull(store.find("t1"))
        assertEquals(saved.absolutePath, store.find("t2")?.location)
    }

    @Test
    fun damagedIndexIsIgnored() = runBlocking<Unit> {
        File(index.toString()).apply { parentFile.mkdirs() }.writeText("{not json")

        assertNull(store().find("t1"))
    }
}
