/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class SpottyFlyBounceTest {
    @Test
    fun aRoundingRemainderDoesNotStopAFlick() = runBlocking {
        val bounce = Bounce()
        // A list in its middle that takes all but a hair of the drag.
        bounce.applyToScroll(Offset(0f, -80f), NestedScrollSource.UserInput) { Offset(0f, it.y + 0.01f) }
        assertFalse(bounce.isInProgress)
        var flung = Velocity.Zero
        bounce.applyToFling(Velocity(0f, -4000f)) { flung = it; it }
        assertEquals(Velocity(0f, -4000f), flung)
    }

    @Test
    fun aFlickBackIntoTheListScrollsIt() = runBlocking {
        val bounce = Bounce()
        // Pulled down at the top, then flicked the other way.
        bounce.applyToScroll(Offset(0f, 100f), NestedScrollSource.UserInput) { Offset.Zero }
        var flung = Velocity.Zero
        bounce.applyToFling(Velocity(0f, -4000f)) { flung = it; it }
        assertEquals(Velocity(0f, -4000f), flung)
        assertFalse(bounce.isInProgress)
    }
}
