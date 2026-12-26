/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly.cast

/** The most a speaker is left at on connecting, out of 100, until it has been set from here. */
internal const val FIRST_VOLUME = 15

/**
 * The levels, out of 100, that the volume buttons move between on a speaker whose own scale ends at
 * [top]. Rooms are mostly listened to quietly, so the quiet end has single steps and they widen higher
 * up. A held button runs through them, gathering pace as it climbs.
 */
internal fun volumeLadder(top: Int = 100): List<Int> {
    val wanted = (0..20) + (22..40 step 2) + (43..70 step 3) + (74..98 step 4) + 100
    val scale = top.coerceAtLeast(1)
    // Only levels the speaker can tell apart, so every press does something.
    return wanted.map { (it * scale + 50) / 100 }.distinct().map { (it * 100 + scale / 2) / scale }
}

/** The level one press up ([direction] above 0) or down from [level]. */
internal fun volumeStepped(level: Int, direction: Int, top: Int = 100): Int {
    val ladder = volumeLadder(top)
    return if (direction > 0) ladder.firstOrNull { it > level } ?: ladder.last()
    else ladder.lastOrNull { it < level } ?: ladder.first()
}
