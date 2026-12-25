/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.spotube.spottyfly.library.spottyFlyCollection
import org.spotube.spotube.core.audioplayer.AudioPlayerQueue
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import org.spotube.spotube.core.network.HttpClientFactory
import org.spotube.spotube.core.server.CacheManager
import org.spotube.spotube.core.network.connectivity.NetworkMonitor
import org.spotube.spotube.core.network.connectivity.NetworkStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.spotube.spotube.modules.downloads.DownloadManager
import okio.Path.Companion.toPath
import io.ktor.client.plugins.HttpTimeout
import co.touchlab.kermit.Logger
import org.koin.dsl.module
import org.spotube.spotube.spottyfly.cast.SpottyFlyCastPlatform
import org.spotube.spotube.spottyfly.cast.SpottyFlyCastRelay
import org.spotube.spotube.spottyfly.cast.SpottyFlyDirectSpeakers
import org.spotube.spotube.core.paths.Paths

val spottyFlyModule = module {
    single(createdAtStart = true) {
        SpottyFlyLog("${get<Paths>().getApplicationDataDirPath()}/spottyfly/log".toPath()).also { Logger.addLogWriter(it) }
    }
    single(createdAtStart = true) {
        val shelves = SpottyFlyShelves("${get<Paths>().getApplicationDataDirPath()}/spottyfly".toPath())
        val queue = get<AudioPlayerQueue>()
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            queue.currentCollectionEntryFlow.collect { entry -> if (entry != null) shelves.played(entry) }
        }
        shelves
    }
    single {
        SpottyFlyRadio(get(), get(), get(), get(), CoroutineScope(SupervisorJob() + Dispatchers.Default))
    }
    single { SpottyFlyAbout(get<HttpClientFactory>().default) }
    single {
        SpottyFlyBroadcast(get<HttpClientFactory>().default, "${get<Paths>().getApplicationDataDirPath()}/spottyfly/broadcast.json".toPath())
    }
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
    single { SpottyFlyBackupServices(get()) }
    single(createdAtStart = true) { spottyFlyCollection() }
    single { SpottyFlyLyrics(get(), get(), get()) }
    single {
        val prefs = get<SpottyFlyPrefs>()
        val extras = get<SpottyFlyBackupServices>()
        val network = get<NetworkMonitor>()
        val device = getOrNull<SpottyFlyDevice>()
        SpottyFlySources(
            saved = { prefs.sources.value },
            backups = { prefs.backupSources.value },
            services = extras::get,
            levelFor = { download ->
                val (wifi, mobile, downloads) = prefs.levels.value
                if (download) downloads else if (device?.isMetered() == true) mobile else wifi
            },
            mayRefetch = { network.status.value == NetworkStatus.Online && device?.isMetered() != true },
            dir = "${get<Paths>().getApplicationDataDirPath()}/spottyfly".toPath(),
            offline = { !network.isOnline },
        ).also { sources ->
            val cache = get<CacheManager>()
            CoroutineScope(SupervisorJob() + Dispatchers.Default).launch { cache.committed.collect(sources::stored) }
        }
    }
    single {
        val prefs = get<SpottyFlyPrefs>()
        SpottyFlySpeakers(
            SpottyFlyMusicAssistant(get<HttpClientFactory>().default) { prefs.musicAssistant.value },
            AppPhonePlayer(get(), get()),
            CoroutineScope(SupervisorJob() + Dispatchers.Default),
            direct = getOrNull<SpottyFlyCastPlatform>()?.let { platform ->
                // Songs are long, so only connecting is given a limit.
                val client = get<HttpClientFactory>().create { install(HttpTimeout) { connectTimeoutMillis = 10_000 } }
                SpottyFlyDirectSpeakers(
                    platform, SpottyFlyCastRelay(client), CoroutineScope(SupervisorJob() + Dispatchers.Default),
                )
            },
            assistantReady = { prefs.musicAssistant.value.let { it.first.isNotBlank() && it.second.isNotBlank() } },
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
