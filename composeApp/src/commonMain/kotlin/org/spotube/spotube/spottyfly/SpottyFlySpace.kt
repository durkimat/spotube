/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Why downloads have no more room: the listener's [Limit], or the [Phone] being nearly full. */
enum class SpottyFlyFull { Limit, Phone }

/** Room left on the phone below which nothing new is taken. */
internal const val SPARE_BYTES = 1_000_000_000L

/** Whether downloads may take any more space: up to the listener's limit, leaving the phone 1 GB. */
internal class SpottyFlySpace(
    private val limit: () -> Long,
    private val used: suspend () -> Long,
    private val free: () -> Long?,
) {
    private val _full = MutableStateFlow<SpottyFlyFull?>(null)

    /** As last found. */
    val full: StateFlow<SpottyFlyFull?> = _full.asStateFlow()

    suspend fun check(): SpottyFlyFull? {
        val most = limit()
        val found = when {
            most > 0 && used() >= most -> SpottyFlyFull.Limit
            (free() ?: Long.MAX_VALUE) < SPARE_BYTES -> SpottyFlyFull.Phone
            else -> null
        }
        _full.value = found
        return found
    }
}
