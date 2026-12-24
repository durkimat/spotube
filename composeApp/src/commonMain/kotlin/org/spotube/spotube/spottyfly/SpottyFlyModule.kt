/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import org.spotube.spotube.core.network.HttpClientFactory
import org.spotube.spotube.core.network.connectivity.NetworkMonitor
import org.spotube.spotube.core.network.connectivity.NetworkStatus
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
        val dir = "${get<Paths>().getApplicationDataDirPath()}/spottyfly".toPath()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        SpottyFlyCovers.dir = dir / "covers"
        val index = SpottyFlyDownloadIndex(dir, get<DownloadManager>().downloadsFlow, scope)
        val network = get<NetworkMonitor>()
        val client = get<HttpClientFactory>().default
        // Also catches up on songs downloaded before covers were kept, once there's a connection.
        scope.launch {
            combine(index.tracks, network.status) { tracks, status -> tracks to status }.collect { (tracks, status) ->
                if (status == NetworkStatus.Online) SpottyFlyCovers.save(tracks, client)
            }
        }
        index
    }
    single {
        val backups = SpottyFlyBackupServices(get())
        SpottyFlyFallback(get<SpottyFlyPrefs>().backupSources, backups::get)
    }
    single {
        val prefs = get<SpottyFlyPrefs>()
        SpottyFlySpeakers(
            SpottyFlyMusicAssistant(get<HttpClientFactory>().default) { prefs.musicAssistant.value },
            AppPhonePlayer(get(), get()),
            CoroutineScope(SupervisorJob() + Dispatchers.Default),
        )
    }
    single {
        SpottyFlyUpdater(
            get<HttpClientFactory>().default,
            "${get<Paths>().getApplicationDataDirPath()}/spottyfly/update".toPath(),
        )
    }
    single(createdAtStart = true) {
        SpottyFlyDownloader(
            "${get<Paths>().getApplicationDataDirPath()}/spottyfly".toPath(),
            AppDownloadPorts(this),
            CoroutineScope(SupervisorJob() + Dispatchers.Default),
        ).also { it.start() }
    }
}
