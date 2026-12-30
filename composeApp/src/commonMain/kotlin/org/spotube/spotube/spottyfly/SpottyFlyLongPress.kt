/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput

/**
 * Notices a finger held still before anything inside does. A song row's tile takes its own taps, which
 * made a long press on the song's name play it instead of selecting it.
 */
internal fun Modifier.spottyFlyLongPress(enabled: Boolean, onLongPress: () -> Unit): Modifier =
    if (!enabled) this else composed {
        val press by rememberUpdatedState(onLongPress)
        pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                // Null when the time ran out with the finger still down where it started.
                val lifted = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                    var moved = false
                    while (!moved) {
                        val change = awaitPointerEvent(PointerEventPass.Initial).changes
                            .firstOrNull { it.id == down.id } ?: break
                        moved = !change.pressed ||
                            (change.position - down.position).getDistance() > viewConfiguration.touchSlop
                    }
                    true
                }
                if (lifted == null) {
                    press()
                    // The rest of this touch is spent, so that lifting the finger isn't a tap as well.
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                }
            }
        }
    }
