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

package org.spotube.spotube.modules.search

import org.spotube.spotube.spottyfly.library.pageOf
import org.spotube.spotube.spottyfly.library.orLocal
import org.spotube.spotube.spottyfly.library.SpottyFlyCollection
import org.spotube.plugin_interfaces.plugin_apis.metadata.album.MetadataAlbum
import org.spotube.plugin_interfaces.plugin_apis.metadata.artist.MetadataArtist
import org.spotube.plugin_interfaces.plugin_apis.metadata.common.PaginationResult
import org.spotube.plugin_interfaces.plugin_apis.metadata.common.PaginationStrategy
import org.spotube.plugin_interfaces.plugin_apis.metadata.playlist.MetadataPlaylist
import org.spotube.plugin_interfaces.plugin_apis.metadata.search.MetadataSearchResult
import org.spotube.plugin_interfaces.plugin_apis.metadata.search.MetadataSupportedSearchType
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.plugin_interfaces.plugin_apis.metadata.user.MetadataUser
import org.spotube.spotube.modules.plugin.PluginManager
import io.github.reactivecircus.cache4k.Cache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.spotube.spotube.core.i18n.getString
import spotube.composeapp.generated.resources.Res
import spotube.composeapp.generated.resources.search_error_no_metadata_plugin

private const val RECENT_SEARCH_PAGES = 32L

class SearchRepository(
    private val pluginManager: PluginManager,
    private val collection: SpottyFlyCollection? = null,
    /** SpottyFly: the songs that are the listener's own (liked and downloaded). */
    private val own: () -> List<MetadataTrack> = { emptyList() },
) {
    /** SpottyFly: which catalogue is in use, or null when there is none to search. */
    val catalogue = pluginManager.selectedMetadataPlugin.map { it?.pluginId }.distinctUntilChanged()

    /** SpottyFly: with no music service, what is in the library and on the phone can still be found. */
    private suspend fun onPhone(query: String): List<MetadataSearchResult.Track> =
        matching(collection?.current()?.searchTracks(query).orEmpty() + own(), query)
            .map { MetadataSearchResult.Track(it) }

    /** SpottyFly: songs in the library on the phone, for when the search itself can't be made. */
    private suspend fun inLibrary(query: String) =
        collection?.current()?.searchTracks(query)?.map { MetadataSearchResult.Track(it) }?.ifEmpty { null }

    /**
     * SpottyFly: songs that only the other sources have, which the catalogue's own search can't find.
     */
    private suspend fun elsewhere(query: String, limit: Int): List<MetadataSearchResult.Track> {
        val library = collection?.current() ?: return emptyList()
        val catalogue = pluginManager.selectedMetadataPlugin.value?.pluginId
        return library.searchTracks(query)
            .filter { catalogue !in library.sourcesOf(it.id) }
            .take(limit)
            .map { MetadataSearchResult.Track(it) }
    }

    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    private val supportedTypesCache = Cache.Builder<Unit, List<MetadataSupportedSearchType>>().build()
    private val allSearchCache = Cache.Builder<String, List<MetadataSearchResult>>()
        .maximumCacheSize(RECENT_SEARCH_PAGES).build()
    private val trackSearchCache = Cache.Builder<Pair<String, PaginationStrategy?>, PaginationResult<MetadataSearchResult.Track>>()
        .maximumCacheSize(RECENT_SEARCH_PAGES).build()
    private val albumSearchCache = Cache.Builder<Pair<String, PaginationStrategy?>, PaginationResult<MetadataSearchResult.Album>>()
        .maximumCacheSize(RECENT_SEARCH_PAGES).build()
    private val artistSearchCache = Cache.Builder<Pair<String, PaginationStrategy?>, PaginationResult<MetadataSearchResult.Artist>>()
        .maximumCacheSize(RECENT_SEARCH_PAGES).build()
    private val playlistSearchCache = Cache.Builder<Pair<String, PaginationStrategy?>, PaginationResult<MetadataSearchResult.Playlist>>()
        .maximumCacheSize(RECENT_SEARCH_PAGES).build()
    private val userSearchCache = Cache.Builder<Pair<String, PaginationStrategy?>, PaginationResult<MetadataSearchResult.User>>()
        .maximumCacheSize(RECENT_SEARCH_PAGES).build()

    init {
        scope.launch {
            catalogue.collect { invalidateCaches() }
        }
    }

    fun invalidateCaches() {
        supportedTypesCache.invalidateAll()
        allSearchCache.invalidateAll()
        trackSearchCache.invalidateAll()
        albumSearchCache.invalidateAll()
        artistSearchCache.invalidateAll()
        playlistSearchCache.invalidateAll()
        userSearchCache.invalidateAll()
    }

    suspend fun loadSupportedSearchTypes(): List<MetadataSupportedSearchType> {
        // SpottyFly: songs only, from the phone, with no catalogue to ask.
        if (pluginManager.selectedMetadataPlugin.value == null) return listOf(MetadataSupportedSearchType.TRACK)
        return supportedTypesCache.get(Unit) {
            val plugin = pluginManager.selectedMetadataPlugin.value
                ?: throw IllegalStateException(getString(Res.string.search_error_no_metadata_plugin))
            pluginManager.withScope {
                plugin.use { metadataSearchAPI.supportedSearchTypes }
            }
        }
    }

    suspend fun searchAll(query: String): List<MetadataSearchResult> = orLocal(local = inLibrary(query)) {
        val others = elsewhere(query, 5)
        val found: List<MetadataSearchResult> = allSearchCache.get(query) {
            val plugin = pluginManager.selectedMetadataPlugin.value
                ?: throw IllegalStateException(getString(Res.string.search_error_no_metadata_plugin))
            pluginManager.withScope {
                plugin.use { metadataSearchAPI.search(query) }
            }
        }
        val added = others.mapTo(HashSet()) { it.data.id }
        others + found.filterNot { it is MetadataSearchResult.Track && it.data.id in added }
    }

    suspend fun searchTracks(
        query: String,
        pagination: PaginationStrategy? = null
    ): PaginationResult<MetadataSearchResult.Track> {
        if (pluginManager.selectedMetadataPlugin.value == null) return pageOf(onPhone(query), pagination, 50)
        val key = query to pagination
        return orLocal(local = inLibrary(query)?.let { pageOf(it, pagination, 50) }) {
            // Put ahead of the first page only, so later pages don't repeat them.
            val others = if (pagination == null) elsewhere(query, 20) else emptyList()
            val page = trackSearchCache.get(key) {
            val plugin = pluginManager.selectedMetadataPlugin.value
                ?: throw IllegalStateException(getString(Res.string.search_error_no_metadata_plugin))
            pluginManager.withScope {
                plugin.use { metadataSearchAPI.searchTracks(query, pagination) }
            }
        }
            val added = others.mapTo(HashSet()) { it.data.id }
            if (others.isEmpty()) page
            else page.copy(items = others + page.items.filterNot { it.data.id in added })
        }
    }

    suspend fun searchAlbums(
        query: String,
        pagination: PaginationStrategy? = null
    ): PaginationResult<MetadataSearchResult.Album> {
        val key = query to pagination
        return albumSearchCache.get(key) {
            val plugin = pluginManager.selectedMetadataPlugin.value
                ?: throw IllegalStateException(getString(Res.string.search_error_no_metadata_plugin))
            pluginManager.withScope {
                plugin.use { metadataSearchAPI.searchAlbums(query, pagination) }
            }
        }
    }

    suspend fun searchArtists(
        query: String,
        pagination: PaginationStrategy? = null
    ): PaginationResult<MetadataSearchResult.Artist> {
        val key = query to pagination
        return artistSearchCache.get(key) {
            val plugin = pluginManager.selectedMetadataPlugin.value
                ?: throw IllegalStateException(getString(Res.string.search_error_no_metadata_plugin))
            pluginManager.withScope {
                plugin.use { metadataSearchAPI.searchArtists(query, pagination) }
            }
        }
    }

    suspend fun searchPlaylists(
        query: String,
        pagination: PaginationStrategy? = null
    ): PaginationResult<MetadataSearchResult.Playlist> {
        val key = query to pagination
        return playlistSearchCache.get(key) {
            val plugin = pluginManager.selectedMetadataPlugin.value
                ?: throw IllegalStateException(getString(Res.string.search_error_no_metadata_plugin))
            pluginManager.withScope {
                plugin.use { metadataSearchAPI.searchPlaylists(query, pagination) }
            }
        }
    }

    suspend fun searchUsers(
        query: String,
        pagination: PaginationStrategy? = null
    ): PaginationResult<MetadataSearchResult.User> {
        val key = query to pagination
        return userSearchCache.get(key) {
            val plugin = pluginManager.selectedMetadataPlugin.value
                ?: throw IllegalStateException(getString(Res.string.search_error_no_metadata_plugin))
            pluginManager.withScope {
                plugin.use { metadataSearchAPI.searchUsers(query, pagination) }
            }
        }
    }
}

/** SpottyFly: those of [tracks] with every word of [query] in the title or an artist, each once. */
internal fun matching(tracks: List<MetadataTrack>, query: String): List<MetadataTrack> {
    val words = query.lowercase().split(' ').filter { it.isNotBlank() }
    if (words.isEmpty()) return emptyList()
    return tracks.distinctBy { it.id }.filter { track ->
        val text = "${track.title} ${track.artists.joinToString(" ") { it.name }}".lowercase()
        words.all { it in text }
    }
}
