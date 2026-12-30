package org.spotube.spotube.spottyfly

import kotlin.test.Test
import kotlin.test.assertEquals

class SpottyFlyBundledTest {
    @Test
    fun addedOnceAndNeverAfterRemoval() {
        assertEquals(Bundled.ADD, bundledStep(null, addedBefore = false))
        assertEquals(Bundled.LEAVE, bundledStep(null, addedBefore = true))
    }

    @Test
    fun onlyAnOlderCopyIsReplaced() {
        assertEquals(Bundled.UPDATE, bundledStep("1.1.0", addedBefore = false, bundled = "1.1.1"))
        assertEquals(Bundled.LEAVE, bundledStep("1.1.1", addedBefore = true, bundled = "1.1.1"))
        assertEquals(Bundled.LEAVE, bundledStep("1.2.0", addedBefore = true, bundled = "1.1.1"))
        assertEquals(Bundled.LEAVE, bundledStep("odd", addedBefore = true, bundled = "1.1.1"))
    }
}
