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

package org.spotube.spotube.modules.artist

import org.spotube.spotube.spottyfly.library.overviewOf
import org.spotube.spotube.spottyfly.library.pageOf
import org.spotube.spotube.spottyfly.library.orLocal
import org.spotube.spotube.spottyfly.library.SpottyFlyCollection
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import org.spotube.spotube.core.offline.OfflineSnapshots
import org.spotube.plugin_interfaces.plugin_apis.metadata.album.MetadataAlbum
import org.spotube.plugin_interfaces.plugin_apis.metadata.artist.MetadataArtist
import org.spotube.plugin_interfaces.plugin_apis.metadata.artist.MetadataArtistOverview
import org.spotube.plugin_interfaces.plugin_apis.metadata.common.PaginationResult
import org.spotube.plugin_interfaces.plugin_apis.metadata.common.PaginationStrategy
import org.spotube.plugin_interfaces.plugin_apis.metadata.playlist.MetadataPlaylist
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.modules.plugin.PluginManager
import io.github.reactivecircus.cache4k.Cache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch
import org.spotube.spotube.spottyfly.ofHolyArrs

@OptIn(ExperimentalCoroutinesApi::class)
class ArtistRepository(
    private val pluginManager: PluginManager,
    private val snapshots: OfflineSnapshots,
    private val collection: SpottyFlyCollection? = null,
    private val foreign: org.spotube.spotube.spottyfly.SpottyFlyForeign? = null,
) {
    val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    val plugin
        get() = pluginManager.selectedMetadataPlugin.value

    private val overviewCache = Cache.Builder<String, MetadataArtistOverview>().maximumCacheSize(64).build()
    private val albumsCache =
        Cache.Builder<Pair<String, PaginationStrategy>, PaginationResult<MetadataAlbum.Detailed>>()
            .maximumCacheSize(64).build()
    private val relatedArtistsCache =
        Cache.Builder<Pair<String, PaginationStrategy>, PaginationResult<MetadataArtist.Basic>>()
            .maximumCacheSize(64).build()
    private val featuredPlaylistsCache =
        Cache.Builder<Pair<String, PaginationStrategy>, PaginationResult<MetadataPlaylist>>()
            .maximumCacheSize(64).build()
    private val topTracksCache = Cache.Builder<String, List<MetadataTrack>>().maximumCacheSize(64).build()

    init {
        scope.launch {
            pluginManager.selectedMetadataPlugin
                .filterNotNull()
                .flatMapLatest { plugin -> plugin.loggedInFlow.map { plugin to it } }
                .distinctUntilChanged()
                .collect {
                    invalidateCaches()
                }
        }
    }

    fun invalidateCaches() {
        overviewCache.invalidateAll()
        albumsCache.invalidateAll()
        relatedArtistsCache.invalidateAll()
        featuredPlaylistsCache.invalidateAll()
        topTracksCache.invalidateAll()
    }

    suspend fun artistOverview(artistId: String) = orLocal(
        local = collection?.holding(artistId)?.let { library -> library.artist(artistId)?.let { overviewOf(library, it) } },
    ) {
        (foreign?.service(artistId) ?: plugin)?.takeUnless { ofHolyArrs(artistId) }?.let { plugin ->
            snapshots.fetch(
                plugin.pluginId, "artist/$artistId",
                MetadataArtistOverview.serializer()
            ) {
            overviewCache.get(artistId) {
                pluginManager.withScope {
                    plugin.use {
                        metadataArtistAPI.artistOverview(artistId).also { found ->
                            foreign?.noteTracks(artistId, found.top10Tracks)
                            foreign?.noteFrom(artistId, found.albums.items.map { it.id } + found.relatedArtists.items.map { it.id } + found.featuredPlaylists.items.map { it.id })
                        }
                    }
                }
            }
            }
        }
    }

    suspend fun topTracks(artistId: String) = orLocal(
        local = collection?.holding(artistId)?.let { library ->
            library.artist(artistId)?.let { library.tracksByArtist(artistId).take(10) }
        },
    ) {
        (foreign?.service(artistId) ?: plugin)?.takeUnless { ofHolyArrs(artistId) }?.let { plugin ->
        snapshots.fetch(
                plugin.pluginId, "artist-top/$artistId",
                ListSerializer(MetadataTrack.serializer())
            ) {
            topTracksCache.get(artistId) {
            pluginManager.withScope {
                plugin.use {
                    metadataArtistAPI.getArtistTop10Tracks(artistId).also { foreign?.noteTracks(artistId, it) }
                }
            }
        }
            }
    }
    }

    suspend fun albums(
        artistId: String,
        paginationStrategy: PaginationStrategy? = null
    ) = orLocal(
        local = collection?.holding(artistId)?.let { library ->
            library.artist(artistId)?.let { pageOf(library.albumsByArtist(artistId), paginationStrategy, 20) }
        },
    ) {
        (foreign?.service(artistId) ?: plugin)?.takeUnless { ofHolyArrs(artistId) }?.let { plugin ->
        snapshots.fetch(
                plugin.pluginId, "artist-albums/$artistId/$paginationStrategy",
                PaginationResult.serializer(MetadataAlbum.Detailed.serializer())
            ) {
            albumsCache.get(
            artistId to (paginationStrategy ?: PaginationStrategy.Offset(0, 20))
        ) {
            pluginManager.withScope {
                plugin.use {
                    metadataArtistAPI.getArtistAlbums(artistId, paginationStrategy)
                        .also { page -> foreign?.noteFrom(artistId, page.items.map { it.id }) }
                }
            }
        }
            }
    }
    }

    suspend fun relatedArtists(
        artistId: String,
        paginationStrategy: PaginationStrategy? = null
    ) = (foreign?.service(artistId) ?: plugin)?.takeUnless { ofHolyArrs(artistId) }?.let { plugin ->
        snapshots.fetch(
                plugin.pluginId, "artist-related/$artistId/$paginationStrategy",
                PaginationResult.serializer(MetadataArtist.Basic.serializer())
            ) {
            relatedArtistsCache.get(
            artistId to (paginationStrategy ?: PaginationStrategy.Offset(0, 20))
        ) {
            pluginManager.withScope {
                plugin.use {
                    metadataArtistAPI.relatedArtists(artistId, paginationStrategy)
                        .also { page -> foreign?.noteFrom(artistId, page.items.map { it.id }) }
                }
            }
        }
            }
    }

    suspend fun featuredPlaylists(
        artistId: String,
        paginationStrategy: PaginationStrategy? = null
    ) = (foreign?.service(artistId) ?: plugin)?.takeUnless { ofHolyArrs(artistId) }?.let { plugin ->
        snapshots.fetch(
                plugin.pluginId, "artist-playlists/$artistId/$paginationStrategy",
                PaginationResult.serializer(MetadataPlaylist.serializer())
            ) {
            featuredPlaylistsCache.get(
            artistId to (paginationStrategy ?: PaginationStrategy.Offset(0, 20))
        ) {
            pluginManager.withScope {
                plugin.use {
                    metadataArtistAPI.featuredPlaylists(artistId, paginationStrategy)
                        .also { page -> foreign?.noteFrom(artistId, page.items.map { it.id }) }
                }
            }
        }
            }
    }
}
