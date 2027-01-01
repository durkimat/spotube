/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import kotlin.time.Duration.Companion.days
import kotlinx.coroutines.flow.StateFlow

// A DJ can speak with a voice of its own, downloaded when it is wanted. One download holds many speakers, so that
// other DJs can be given theirs without another.

/** How one DJ sounds in the downloaded voice: which speaker, how slow, and how steady. */
data class OwnVoice(val speaker: Int, val lengthScale: Float, val noise: Float, val noiseWidth: Float)

/** [fraction] is how far a download has got, and null when none is going on. */
data class PackState(val ready: Boolean = false, val fraction: Float? = null, val failed: Boolean = false)

interface SpottyFlyVoicePacks {
    val megabytes: Int
    val state: StateFlow<PackState>
    fun download()
    /** Notes that the voice is in use, which puts off its being cleared away. */
    fun touch()
    /** Clears away a voice that has gone unused for a while. Never when [wanted]: the DJ now chosen speaks with it. */
    fun tidy(wanted: Boolean)
}

private val UNUSED_FOR = 2.days

internal fun isStaleVoice(lastUsed: Long, now: Long, wanted: Boolean) =
    !wanted && now - lastUsed >= UNUSED_FOR.inWholeMilliseconds
