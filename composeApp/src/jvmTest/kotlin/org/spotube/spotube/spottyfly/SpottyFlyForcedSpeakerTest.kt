package org.spotube.spotube.spottyfly

import org.spotube.spotube.core.audioplayer.output.isForcedSpeaker
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SpottyFlyForcedSpeakerTest {
    @Test
    fun aSavedPickOfThePhonesSpeakerIsNotPickedAgain() {
        assertTrue(isForcedSpeaker("android:speaker:2:Phone"))
    }

    @Test
    fun otherPicksAre() {
        assertFalse(isForcedSpeaker("android:bluetooth:8:00:11:22:33:44:55"))
        assertFalse(isForcedSpeaker("android:wired:3:Headphones"))
        assertFalse(isForcedSpeaker("speakers"))
    }
}
