/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import io.ktor.client.HttpClient
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import okio.FileSystem
import okio.SYSTEM

class SpottyFlyListeningTest {
    @Test
    fun `the place in a book is kept, and only in things played from here`() {
        val file = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "spottyfly-places-${System.nanoTime()}.json"
        try {
            val broadcast = SpottyFlyBroadcast(HttpClient(), file)
            broadcast.playing(Origin(true, "ia:one", "A Book", "Someone", urls = listOf("u1", "u2")))
            broadcast.reached("u1", "Chapter 1", 40_000, 600_000)
            broadcast.reached("elsewhere", "A song", 10_000, 200_000)
            val again = SpottyFlyBroadcast(HttpClient(), file)
            assertEquals(40_000, again.place("u1")?.positionMs)
            assertNull(again.place("elsewhere"))
            again.reached("u1", "Chapter 1", 590_000, 600_000)
            assertTrue(again.place("u1")!!.finished)
        } finally {
            FileSystem.SYSTEM.delete(file, mustExist = false)
        }
    }

    @Test
    fun `the Archive's chapters come in order, at the better quality`() {
        val chapters = parseArchiveChapters(
            """{"files":[
                {"name":"b 2.mp3","format":"VBR MP3","title":"Two","track":"2/2","length":"3546.6"},
                {"name":"a_64kb.mp3","format":"64Kbps MP3","title":"One","length":"65:06"},
                {"name":"a.mp3","format":"VBR MP3","title":"One","track":"1/2","length":"3906.7"},
                {"name":"cover.png","format":"PNG"}]}""",
            "item",
        )
        assertEquals(listOf("One", "Two"), chapters.map { it.title })
        assertEquals("https://archive.org/download/item/b%202.mp3", chapters[1].url)
        assertEquals(3546, chapters[1].seconds)
    }

    @Test
    fun `a chart gives the podcasts' numbers and an Archive search gives books`() {
        assertEquals(listOf("12"), parseChart("""{"feed":{"entry":[{"id":{"attributes":{"im:id":"12"}}}]}}"""))
        val book = parseArchiveBooks("""{"response":{"docs":[{"identifier":"x","title":"T","creator":["A","B"]}]}}""").single()
        assertEquals("ia:x", book.id)
        assertEquals("A", book.author)
    }
}
