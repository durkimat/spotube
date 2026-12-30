/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The rules in DESIGN.md that the code itself can be held to. */
class SpottyFlyDesignRulesTest {
    private val ours = File("src/commonMain/kotlin/org/spotube/spotube/spottyfly").walk().filter { it.extension == "kt" }.toList()

    @Test
    fun `somewhere to type looks like a box before it is touched`() {
        assertTrue(ours.isNotEmpty())
        // That row only shows a box once tapped, on a phone.
        val rows = ours.filter { "TextInputSettingCard(" in it.readText() }.map { it.name }
        // This one is inside a pop-up of its own, opened to type the one thing.
        assertEquals(listOf("SpottyFlyForYouShelf.kt"), rows, "Use SpottyFlyEntry: see DESIGN.md")
    }
}
