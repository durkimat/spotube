/*
 * Copyright (C) 2026 Kingkor Roy Tirtho and Spotube Contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package org.spotube.spotube.core.di

import android.content.Context
import org.koin.core.module.dsl.createdAtStart
import org.koin.core.module.dsl.onClose
import org.koin.core.module.dsl.withOptions
import org.spotube.spotube.core.audioplayer.AudioPlayer
import org.spotube.spotube.core.audioplayer.AudioPlayerInterface
import org.spotube.spotube.core.network.connectivity.AndroidNetworkMonitor
import org.spotube.spotube.core.network.connectivity.NetworkMonitor
import org.spotube.spotube.core.paths.Paths
import org.spotube.spotube.core.share.AndroidShareService
import org.spotube.spotube.core.share.ShareService
import org.spotube.spotube.media.MediaBrowseHelper
import org.spotube.spotube.modules.library.local_tracks.media.AndroidLocalMediaDiscoveryService
import org.spotube.spotube.modules.library.local_tracks.media.LocalMediaDiscoveryService
import org.koin.dsl.module

actual val platformModules = module {
    single { Paths() }
    single<org.spotube.spotube.spottyfly.SpottyFlyBackground> { org.spotube.spotube.spottyfly.AndroidSpottyFlyBackground(get()) }
    single<org.spotube.spotube.spottyfly.SpottyFlyDevice> { org.spotube.spotube.spottyfly.AndroidSpottyFlyDevice(get()) }
    single<org.spotube.spotube.spottyfly.SpottyFlyVoice> { org.spotube.spotube.spottyfly.AndroidSpottyFlyVoice(get(), get()) }
    single {
        val http = get<org.spotube.spotube.core.network.HttpClientFactory>().default
        org.spotube.spotube.spottyfly.FileVoicePacks(
            dir = java.io.File(get<Paths>().getApplicationDataDirPath(), "spottyfly/voices"),
            url = org.spotube.spotube.spottyfly.VOICE_URL,
            sha256 = org.spotube.spotube.spottyfly.VOICE_SHA256,
            megabytes = org.spotube.spotube.spottyfly.VOICE_MEGABYTES,
            fetch = { url, into, progress -> org.spotube.spotube.spottyfly.fetchVoice(http, url, into, progress) },
            scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob()),
        )
    }
    if (org.spotube.spotube.spottyfly.canRunOwnVoices) {
        single<org.spotube.spotube.spottyfly.SpottyFlyVoicePacks> { get<org.spotube.spotube.spottyfly.FileVoicePacks>() }
    }
    single<org.spotube.spotube.spottyfly.SpottyFlyConverter> { org.spotube.spotube.spottyfly.AndroidSpottyFlyConverter(get()) }
    single<org.spotube.spotube.spottyfly.SpottyFlyTailnetEngine> { org.spotube.spotube.spottyfly.AndroidSpottyFlyTailnet(get()) }
    single<org.spotube.spotube.spottyfly.SpottyFlyBackup> { org.spotube.spotube.spottyfly.AndroidSpottyFlyBackup(get()) }
    single<org.spotube.spotube.spottyfly.cast.SpottyFlyCastPlatform> {
        org.spotube.spotube.spottyfly.AndroidSpottyFlyCast(get(), get<org.spotube.spotube.core.network.HttpClientFactory>().default)
    }
    single<NetworkMonitor> {
        org.spotube.spotube.spottyfly.SpottyFlyNetworkMonitor(AndroidNetworkMonitor(get()), get<org.spotube.spotube.spottyfly.SpottyFlyPrefs>().offline)
    } withOptions {
        createdAtStart()
        onClose { it?.dispose() }
    }
    single(createdAtStart = true) {
        org.spotube.spotube.spottyfly.SpottyFlyWidgetUpdates(get<Context>(), get(), get()).also { it.start() }
    }
    single(createdAtStart = true) {
        org.spotube.spotube.spottyfly.SpottyFlyVolumeKeys(get<Context>(), get()).also { it.start() }
    }
    single<AudioPlayerInterface> { AudioPlayer(get<Context>()) }
    single<LocalMediaDiscoveryService> { AndroidLocalMediaDiscoveryService(get()) }
    single<ShareService> { AndroidShareService(get()) }
    single {
        MediaBrowseHelper(
            pluginManager = get(),
            homeScreenRepository = get(),
            libraryRepository = get(),
            playlistRepository = get(),
            albumRepository = get(),
            savedTracksRepository = get(),
            searchRepository = get(),
            collectionPlaybackHelper = get(),
            audioPlayerQueue = get(),
            settingsRepository = get(),
            blacklistRepository = get())
    }
}
