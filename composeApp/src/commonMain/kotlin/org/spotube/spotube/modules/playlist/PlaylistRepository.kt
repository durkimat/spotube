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

package org.spotube.spotube.modules.playlist

import org.spotube.spotube.spottyfly.library.pageOf
import org.spotube.spotube.spottyfly.library.SpottyFlyCollection
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.builtins.PairSerializer
import org.spotube.spotube.core.offline.OfflineSnapshots
import org.spotube.plugin_interfaces.plugin_apis.metadata.common.PaginationResult
import org.spotube.plugin_interfaces.plugin_apis.metadata.common.PaginationStrategy
import org.spotube.plugin_interfaces.plugin_apis.metadata.playlist.MetadataPlaylist
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.modules.library.LibraryRepository
import org.spotube.spotube.modules.plugin.PluginManager
import org.spotube.spotube.spottyfly.asPlaylist
import io.github.reactivecircus.cache4k.Cache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class PlaylistRepository(
    val pluginManager: PluginManager,
    private val libraryRepository: LibraryRepository,
    private val snapshots: OfflineSnapshots,
    private val collection: SpottyFlyCollection? = null,
    private val own: org.spotube.spotube.spottyfly.SpottyFlyPlaylists? = null,
    private val foreign: org.spotube.spotube.spottyfly.SpottyFlyForeign? = null) {
    val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    val plugin
        get() = pluginManager.selectedMetadataPlugin.value

    private val playlistInfoCache = Cache.Builder<String, Pair<MetadataPlaylist, Boolean>>()
        .maximumCacheSize(64).build()
    private val playlistTracksCache = Cache.Builder<Pair<String, PaginationStrategy>, PaginationResult<MetadataTrack>>()
        .maximumCacheSize(64).build()

    init {
        scope.launch {
            pluginManager.selectedMetadataPlugin
                .filterNotNull()
                .flatMapLatest { plugin -> plugin.loggedInFlow.map { plugin to it } }
                .distinctUntilChanged()
                .collect { (_, loggedIn) ->
                    isLoggedIn = loggedIn
                    invalidateCaches()
                }
        }
    }

    private var isLoggedIn: Boolean = false

    fun invalidateCaches() {
        playlistInfoCache.invalidateAll()
        playlistTracksCache.invalidateAll()
    }

    suspend fun getPlaylistInfo(playlistId: String) =
        own?.find(playlistId)?.let { it.asPlaylist(own, null) to true } ?: collection?.current()?.playlist(playlistId)?.let { it.playlist to true } ?: (foreign?.service(playlistId) ?: plugin)?.let { plugin ->
        val elsewhere = plugin !== this.plugin
        snapshots.fetch(
            plugin.pluginId, "playlist/$playlistId",
            PairSerializer(MetadataPlaylist.serializer(), Boolean.serializer())
        ) {
            playlistInfoCache.get(playlistId) {
                pluginManager.withScope {
                    plugin.use {
                        val playlist = metadataPlaylistAPI.getPlaylist(playlistId)
                        // Only the selected service's account is asked: saving goes there.
                        val isSaved = !elsewhere && (libraryRepository.isSavedPlaylists(listOf(playlistId)).firstOrNull() ?: false)
                        playlist to isSaved
                    }
                }
            }
        }
    }

    suspend fun getPlaylistTracks(playlistId: String, paginationStrategy: PaginationStrategy? = null) =
        own?.find(playlistId)?.let { playlist -> pageOf(playlist.songs.map { it.track }, paginationStrategy, 20) }
            ?: collection?.current()?.playlist(playlistId)?.let { pageOf(it.tracks, paginationStrategy, 20) } ?: (foreign?.service(playlistId) ?: plugin)?.let { plugin ->
            snapshots.fetch(
                plugin.pluginId, "playlist-tracks/$playlistId/$paginationStrategy",
                PaginationResult.serializer(MetadataTrack.serializer())
            ) {
                playlistTracksCache.get(playlistId to (paginationStrategy ?: PaginationStrategy.Offset(0, 20))) {
                    pluginManager.withScope {
                        plugin.use {
                            metadataPlaylistAPI.getPlaylistTracks(
                                id = playlistId,
                                pagination = paginationStrategy
                            ).also { foreign?.noteTracks(playlistId, it.items) }
                        }
                    }
                }
            }
        }

    suspend fun toggleSavedPlaylist(playlistId: String, currentIsSaved: Boolean) = plugin?.let { plugin ->
        if (currentIsSaved) {
            libraryRepository.removeSavedPlaylists(listOf(playlistId))
        } else {
            libraryRepository.savePlaylists(listOf(playlistId))
        }
        !currentIsSaved
    }
}
