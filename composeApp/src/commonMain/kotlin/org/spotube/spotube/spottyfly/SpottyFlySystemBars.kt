/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.runtime.Composable

/** Makes the clock and battery dark on a light app and light on a dark one, whatever the phone's own setting is. */
@Composable
internal expect fun SystemBarIcons(lightBackground: Boolean)
