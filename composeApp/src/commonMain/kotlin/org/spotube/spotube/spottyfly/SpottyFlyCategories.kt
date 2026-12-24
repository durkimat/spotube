/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

/** Catalogues offer spoken-word categories too, which nothing here can play. */
private val SPOKEN_WORD = Regex("podcast|audio ?book", RegexOption.IGNORE_CASE)

internal fun spottyFlyPlayable(categoryName: String): Boolean = !SPOKEN_WORD.containsMatchIn(categoryName)
