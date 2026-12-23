/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.spotube.spotube.modules.downloads.DownloadManager
import okio.Path.Companion.toPath
import org.koin.dsl.module
import org.spotube.spotube.core.paths.Paths

val spottyFlyModule = module {
    single { SpottyFlyPrefs("${get<Paths>().getApplicationDataDirPath()}/spottyfly".toPath()) }
    single(createdAtStart = true) {
        SpottyFlyDownloadIndex(
            "${get<Paths>().getApplicationDataDirPath()}/spottyfly".toPath(),
            get<DownloadManager>().downloadsFlow,
            CoroutineScope(SupervisorJob() + Dispatchers.Default),
        )
    }
}
