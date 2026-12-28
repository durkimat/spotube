/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import kotlin.test.Test
import kotlin.test.assertEquals

class SpottyFlyCollectionPlayTest {
    @Test
    fun theButtonPausesAndResumesTheListThatIsQueued() {
        assertEquals(CollectionPlayTap.Pause, collectionPlayTap(current = true, playing = true, controlling = false))
        assertEquals(CollectionPlayTap.Resume, collectionPlayTap(current = true, playing = false, controlling = false))
        assertEquals(CollectionPlayTap.Start, collectionPlayTap(current = false, playing = false, controlling = false))
    }

    @Test
    fun controllingAnotherDeviceStillAsksWhereToPlay() {
        assertEquals(CollectionPlayTap.Start, collectionPlayTap(current = true, playing = false, controlling = true))
        assertEquals(CollectionPlayTap.Pause, collectionPlayTap(current = true, playing = true, controlling = true))
    }
}
