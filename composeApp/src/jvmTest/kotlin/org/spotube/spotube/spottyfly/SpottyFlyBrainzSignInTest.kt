package org.spotube.spotube.spottyfly

import kotlin.test.Test
import kotlin.test.assertEquals

class SpottyFlyBrainzSignInTest {
    @Test
    fun onlyATurnedDownTokenIsBlamedOnTheToken() {
        assertEquals(BrainzSignIn.REFUSED, brainzFailure("IllegalStateException: Token invalid."))
        assertEquals(BrainzSignIn.UNREACHABLE, brainzFailure("IOException: timeout"))
        assertEquals(BrainzSignIn.UNREACHABLE, brainzFailure(null))
    }
}
