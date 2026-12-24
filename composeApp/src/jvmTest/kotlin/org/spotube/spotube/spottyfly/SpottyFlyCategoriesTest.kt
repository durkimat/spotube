package org.spotube.spotube.spottyfly

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SpottyFlyCategoriesTest {
    @Test
    fun `hides spoken word categories and keeps music`() {
        for (name in listOf("Podcasts", "Audiobooks", "Audio Books", "Best Podcasts of 2026", "Best audiobooks 2026")) {
            assertFalse(spottyFlyPlayable(name), name)
        }
        for (name in listOf("Pop", "Christmas", "Best of 2026", "Audio Visual")) {
            assertTrue(spottyFlyPlayable(name), name)
        }
    }
}
