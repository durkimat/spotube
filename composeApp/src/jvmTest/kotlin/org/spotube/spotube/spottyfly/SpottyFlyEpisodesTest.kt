package org.spotube.spotube.spottyfly

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpottyFlyEpisodesTest {
    @Test
    fun filesAreNamedByAddressAndKeepTheirKind() {
        assertTrue(episodeFileName("https://example.org/a/show.m4a?token=1").endsWith(".m4a"))
        assertTrue(episodeFileName("https://example.org/listen?id=2").endsWith(".mp3"))
        assertEquals(episodeFileName("https://example.org/1.mp3"), episodeFileName("https://example.org/1.mp3"))
        assertTrue(episodeFileName("https://example.org/1.mp3") != episodeFileName("https://example.org/2.mp3"))
    }
}
