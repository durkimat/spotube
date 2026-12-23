/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import okio.Path.Companion.toPath
import org.koin.dsl.module
import org.spotube.spotube.core.paths.Paths

val spottyFlyModule = module {
    single { SpottyFlyPrefs("${get<Paths>().getApplicationDataDirPath()}/spottyfly".toPath()) }
}
