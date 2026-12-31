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

package org.spotube.spotube.modules.library

import co.touchlab.kermit.Logger
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.CancellationException
import org.spotube.spotube.spottyfly.ofHolyArrs
import org.spotube.spotube.spottyfly.holderOf
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.modules.library.local.decodeLocalCoverBase64
import org.spotube.spotube.spottyfly.OwnSong
import org.spotube.spotube.spottyfly.SpottyFlyPlaylists
import org.spotube.spotube.spottyfly.asPlaylist
import org.spotube.spotube.spottyfly.isOwnPlaylist
import org.spotube.spotube.spottyfly.library.pageOf
import org.spotube.spotube.spottyfly.library.SpottyFlyCollection
import kotlinx.coroutines.flow.map
import org.spotube.spotube.core.offline.OfflineSnapshots
import org.spotube.plugin_interfaces.plugin_apis.metadata.album.MetadataAlbum
import org.spotube.plugin_interfaces.plugin_apis.metadata.artist.MetadataArtist
import org.spotube.plugin_interfaces.plugin_apis.metadata.common.PaginationResult
import org.spotube.plugin_interfaces.plugin_apis.metadata.common.PaginationStrategy
import org.spotube.plugin_interfaces.plugin_apis.metadata.playlist.MetadataPlaylist
import org.spotube.plugin_interfaces.plugin_apis.metadata.user.MetadataUser
import org.spotube.spotube.modules.plugin.PluginManager
import io.github.reactivecircus.cache4k.Cache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryRepository(
    val pluginManager: PluginManager,
    private val snapshots: OfflineSnapshots,
    private val collection: SpottyFlyCollection? = null,
    /** SpottyFly: when given, new playlists are the listener's own, kept on this phone. */
    private val own: SpottyFlyPlaylists? = null,
    private val queued: (String) -> MetadataTrack? = { null },
    /** SpottyFly: the service that sent a song, where it isn't the one being browsed. */
    private val sentBy: (String) -> String? = { null },
) {
    val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    val plugin
        get() = pluginManager.selectedMetadataPlugin.value

    private val playlistCache =
        Cache.Builder<PaginationStrategy, PaginationResult<MetadataPlaylist>>().maximumCacheSize(64).build()
    private val albumCache =
        Cache.Builder<PaginationStrategy, PaginationResult<MetadataAlbum.Detailed>>().maximumCacheSize(64).build()
    private val artistCache =
        Cache.Builder<PaginationStrategy, PaginationResult<MetadataArtist.Detailed>>().maximumCacheSize(64).build()

    private val savedPlaylistIds = MutableStateFlow<Set<String>>(emptySet())
    val savedPlaylistIdsFlow: StateFlow<Set<String>> = savedPlaylistIds.asStateFlow()

    private val savedAlbumIds = MutableStateFlow<Set<String>>(emptySet())
    val savedAlbumIdsFlow: StateFlow<Set<String>> = savedAlbumIds.asStateFlow()

    /** SpottyFly: albums the listener has just saved, as it happens. */
    val albumsSavedNow = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 64)

    private val savedArtistIds = MutableStateFlow<Set<String>>(emptySet())
    val savedArtistIdsFlow: StateFlow<Set<String>> = savedArtistIds.asStateFlow()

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
        // SpottyFly: a change to the library on the phone reloads whatever is showing it.
        scope.launch { collection?.library?.collect { showSaved() } }
    }

    /** SpottyFly: there is a library to show whether or not anything is signed in just now. */
    val hasLocalLibrary get() = collection?.library?.value != null

    /** SpottyFly: the playlists' names, as a renamed one has the same id as before. */
    val playlistNamesFlow: Flow<List<String>> =
        collection?.library?.map { library -> library?.playlists.orEmpty().map { it.playlist.title } }
            ?.distinctUntilChanged() ?: flowOf(emptyList())

    private fun showSaved() {
        val library = collection?.library?.value ?: return
        savedPlaylistIds.value = library.playlists.map { it.playlist.id }.toSet()
        savedAlbumIds.value = library.albums.map { it.album.id }.toSet()
        savedArtistIds.value = library.artists.map { it.id }.toSet()
    }

    /** SpottyFly: the ids to send to the selected service, which may not have all of them. */
    private suspend fun sendable(ids: List<String>): List<String> {
        // Something shown as HolyArrs' copy may be on the selected service too, under an id of its own.
        val selected = plugin?.pluginId
        val known = if (selected == null) ids else collection?.current()?.idsFor(selected, ids) ?: ids
        return known.filterNot(::ofHolyArrs)
    }

    /** SpottyFly: the selected account's own playlists, which songs can be added to and taken from. */
    suspend fun editablePlaylists(): List<MetadataPlaylist> {
        val selected = plugin ?: return emptyList()
        val held = collection?.current()?.sources?.firstOrNull { it.sourceId == selected.pluginId } ?: return emptyList()
        val me = try {
            currentUser()?.id
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } ?: return emptyList()
        return held.playlists.map { it.playlist }.filter { it.owner?.id == me }
    }

    /** SpottyFly: what became of a change to an account's playlist, to be said on screen. */
    val playlistNotes = MutableSharedFlow<PlaylistNote>(extraBufferCapacity = 4)

    private suspend fun <T> saying(failure: PlaylistNote, block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        playlistNotes.tryEmit(failure)
        throw e
    }

    private fun changedOnService() {
        plugin?.pluginId?.let { collection?.refresh(it) }
    }

    private var isLoggedIn: Boolean = false

    private val authPlugin get() = if (isLoggedIn) plugin else null

    fun invalidateCaches() {
        playlistCache.invalidateAll()
        albumCache.invalidateAll()
        artistCache.invalidateAll()
        savedPlaylistIds.value = emptySet()
        savedAlbumIds.value = emptySet()
        savedArtistIds.value = emptySet()
        showSaved()
    }

    suspend fun savedPlaylists(paginationStrategy: PaginationStrategy? = null) =
        collection?.current()?.let { pageOf(it.playlists.map { saved -> saved.playlist }, paginationStrategy, 20) } ?: authPlugin?.let { plugin ->
            snapshots.fetch(
                plugin.pluginId, "saved-playlists/$paginationStrategy",
                PaginationResult.serializer(MetadataPlaylist.serializer())
            ) {
                playlistCache.get(
                    key = paginationStrategy ?: PaginationStrategy.Offset(0, 20)
                ) {
                    pluginManager.withScope {
                        plugin.use {
                            val result = metadataPlaylistAPI.savedPlaylists(paginationStrategy)
                            result
                        }
                    }
                }
            }.also { page -> savedPlaylistIds.value += page.items.map { item -> item.id }.toSet() }
        }

    suspend fun savedAlbums(paginationStrategy: PaginationStrategy? = null) =
        collection?.current()?.let { pageOf(it.albums.map { saved -> saved.album }, paginationStrategy, 20) } ?: authPlugin?.let { plugin ->
            snapshots.fetch(
                plugin.pluginId, "saved-albums/$paginationStrategy",
                PaginationResult.serializer(MetadataAlbum.Detailed.serializer())
            ) {
                albumCache.get(
                    key = paginationStrategy ?: PaginationStrategy.Offset(0, 20)
                ) {
                    pluginManager.withScope {
                        plugin.use {
                            val result = metadataAlbumAPI.savedAlbums(paginationStrategy)
                            result
                        }
                    }
                }
            }.also { page -> savedAlbumIds.value += page.items.map { item -> item.id }.toSet() }
        }

    suspend fun savedArtists(paginationStrategy: PaginationStrategy? = null) =
        collection?.current()?.let { pageOf(it.artists, paginationStrategy, 20) } ?: authPlugin?.let { plugin ->
            snapshots.fetch(
                plugin.pluginId, "saved-artists/$paginationStrategy",
                PaginationResult.serializer(MetadataArtist.Detailed.serializer())
            ) {
                artistCache.get(
                    key = paginationStrategy ?: PaginationStrategy.Offset(0, 20)
                ) {
                    pluginManager.withScope {
                        plugin.use {
                            val result = metadataArtistAPI.savedArtists(paginationStrategy)
                            result
                        }
                    }
                }
            }.also { page -> savedArtistIds.value += page.items.map { item -> item.id }.toSet() }
        }

    suspend fun isSavedPlaylists(ids: List<String>): List<Boolean> {
        collection?.current()?.let { library -> if (ids.all { library.playlist(it) != null }) return ids.map { true } }
        val unknownIds = ids.filterNot { savedPlaylistIds.value.contains(it) }

        if (unknownIds.isEmpty()) {
            return ids.map { true }
        }

        val unknownStates = authPlugin?.let { plugin ->
            val savedStates = pluginManager.withScope {
                plugin.use {
                    metadataPlaylistAPI.isSavedPlaylists(unknownIds)
                }
            }
            val savedIds = unknownIds.filterIndexed { index, id ->
                savedStates.getOrNull(index) == true
            }.toSet()
            savedPlaylistIds.value += savedIds
            savedStates
        } ?: unknownIds.map { false }

        return ids.map { id ->
            savedPlaylistIds.value.contains(id) ||
                    unknownStates.getOrNull(unknownIds.indexOf(id)) ?: false
        }
    }

    suspend fun savePlaylists(ids: List<String>) {
        authPlugin?.let { plugin ->
            val sent = sendable(ids).ifEmpty { return }
            pluginManager.withScope {
                plugin.use {
                    metadataPlaylistAPI.savePlaylists(sent)
                }
            }
            playlistCache.invalidateAll()
            savedPlaylistIds.value += ids.toSet()
            changedOnService()
        }
    }

    suspend fun removeSavedPlaylists(ids: List<String>) {
        authPlugin?.let { plugin ->
            val sent = sendable(ids).ifEmpty { return }
            saying(PlaylistNote.ChangeFailed) {
                pluginManager.withScope {
                    plugin.use {
                        metadataPlaylistAPI.removeSavedPlaylists(sent)
                    }
                }
            }
            playlistCache.invalidateAll()
            savedPlaylistIds.value -= ids.toSet()
            changedOnService()
        }
    }

    /**
     * SpottyFly: deletes one of the account's own playlists. Not the same as taking it out of the library,
     * which some services (Jellyfin) do nothing about for a playlist of one's own.
     */
    suspend fun deletePlaylist(id: String) {
        authPlugin?.let { plugin ->
            saying(PlaylistNote.ChangeFailed) {
                pluginManager.withScope {
                    plugin.use {
                        metadataPlaylistAPI.deletePlaylist(id)
                    }
                }
            }
            playlistCache.invalidateAll()
            savedPlaylistIds.value -= id
            changedOnService()
        }
    }

    suspend fun isSavedAlbums(ids: List<String>): List<Boolean> {
        if (ids.all(::ofHolyArrs)) return ids.map { true }
        collection?.current()?.let { library -> if (ids.all { library.album(it) != null }) return ids.map { true } }
        val unknownIds = ids.filterNot { savedAlbumIds.value.contains(it) }

        if (unknownIds.isEmpty()) {
            return ids.map { true }
        }

        val unknownStates = authPlugin?.let { plugin ->
            val savedStates = pluginManager.withScope {
                plugin.use {
                    metadataAlbumAPI.isSavedAlbums(unknownIds)
                }
            }
            val savedIds = unknownIds.filterIndexed { index, id ->
                savedStates.getOrNull(index) == true
            }.toSet()
            savedAlbumIds.value += savedIds
            savedStates
        } ?: unknownIds.map { false }

        return ids.map { id ->
            savedAlbumIds.value.contains(id) ||
                    unknownStates.getOrNull(unknownIds.indexOf(id)) ?: false
        }
    }

    suspend fun saveAlbums(ids: List<String>) {
        authPlugin?.let { plugin ->
            val sent = sendable(ids).ifEmpty { return }
            pluginManager.withScope {
                plugin.use {
                    metadataAlbumAPI.saveAlbums(sent)
                }
            }
            albumCache.invalidateAll()
            savedAlbumIds.value += ids.toSet()
            ids.forEach { albumsSavedNow.tryEmit(it) }
            changedOnService()
        }
    }

    suspend fun removeSavedAlbums(ids: List<String>) {
        authPlugin?.let { plugin ->
            val sent = sendable(ids).ifEmpty { return }
            saying(PlaylistNote.ChangeFailed) {
                pluginManager.withScope {
                    plugin.use {
                        metadataAlbumAPI.removeSavedAlbums(sent)
                    }
                }
            }
            albumCache.invalidateAll()
            savedAlbumIds.value -= ids.toSet()
            changedOnService()
        }
    }

    suspend fun isSavedArtists(ids: List<String>): List<Boolean> {
        if (ids.all(::ofHolyArrs)) return ids.map { true }
        collection?.current()?.let { library -> if (ids.all { library.artist(it) != null }) return ids.map { true } }
        val unknownIds = ids.filterNot { savedArtistIds.value.contains(it) }

        if (unknownIds.isEmpty()) {
            return ids.map { true }
        }

        val unknownStates = authPlugin?.let { plugin ->
            val savedStates = pluginManager.withScope {
                plugin.use {
                    metadataArtistAPI.isSavedArtists(unknownIds)
                }
            }
            val savedIds = unknownIds.filterIndexed { index, id ->
                savedStates.getOrNull(index) == true
            }.toSet()
            savedArtistIds.value += savedIds
            savedStates
        } ?: unknownIds.map { false }

        return ids.map { id ->
            savedArtistIds.value.contains(id) ||
                    unknownStates.getOrNull(unknownIds.indexOf(id)) ?: false
        }
    }

    suspend fun saveArtists(ids: List<String>) {
        authPlugin?.let { plugin ->
            val sent = sendable(ids).ifEmpty { return }
            pluginManager.withScope {
                plugin.use {
                    metadataArtistAPI.saveArtists(sent)
                }
            }
            artistCache.invalidateAll()
            savedArtistIds.value += ids.toSet()
            changedOnService()
        }
    }

    suspend fun removeSavedArtists(ids: List<String>) {
        authPlugin?.let { plugin ->
            val sent = sendable(ids).ifEmpty { return }
            saying(PlaylistNote.ChangeFailed) {
                pluginManager.withScope {
                    plugin.use {
                        metadataArtistAPI.removeSavedArtists(sent)
                    }
                }
            }
            artistCache.invalidateAll()
            savedArtistIds.value -= ids.toSet()
            changedOnService()
        }
    }

    suspend fun currentUser(): MetadataUser? {
        return authPlugin?.let { plugin ->
            pluginManager.withScope {
                plugin.use {
                    metadataUserAPI.getUser("")
                }
            }
        }
    }

    suspend fun createPlaylist(
        name: String,
        description: String?,
        isPublic: Boolean,
        isCollaborating: Boolean,
        imageBase64: String,
        trackIds: List<String>): MetadataPlaylist? {
        own?.let { store ->
            val made = store.create(
                name, description.orEmpty(),
                picture = imageBase64.takeIf { it.isNotBlank() }?.let { decodeLocalCoverBase64(it) },
                songs = ownSongs(trackIds),
            )
            return made.asPlaylist(store, null)
        }
        return authPlugin?.let { plugin ->
            pluginManager.withScope {
                plugin.use {
                    val result = metadataPlaylistAPI.createPlaylist(
                        name = name,
                        description = description,
                        isPublic = isPublic,
                        isCollaborating = isCollaborating,
                        imageBase64 = imageBase64,
                        trackIds = trackIds)
                    playlistCache.invalidateAll()
                    changedOnService()
                    savedPlaylistIds.value += result.id
                    changedOnService()
                    result
                }
            }
        }
    }

    suspend fun updatePlaylist(
        id: String,
        name: String?,
        description: String?,
        isPublic: Boolean?,
        isCollaborating: Boolean?,
        imageBase64: String?,
        trackIds: List<String>?): MetadataPlaylist? {
        return authPlugin?.let { plugin ->
            saying(PlaylistNote.ChangeFailed) { pluginManager.withScope {
                plugin.use {
                    val result = metadataPlaylistAPI.updatePlaylist(
                        id = id,
                        name = name,
                        description = description,
                        isPublic = isPublic,
                        isCollaborating = isCollaborating,
                        imageBase64 = imageBase64,
                        trackIds = trackIds)
                    playlistCache.invalidateAll()
                    result
                }
            } }.also { changedOnService() }
        }
    }

    /** The songs behind [ids], as they are saved in one of the listener's playlists. */
    private suspend fun ownSongs(ids: List<String>): List<OwnSong> = ids.mapNotNull { id ->
        val track = collection?.holding(id)?.track(id) ?: queued(id) ?: plugin?.takeUnless { ofHolyArrs(id) }?.let { plugin ->
            // SpottyFly: a service asked for a song it hasn't got throws, which mustn't end the app.
            try {
                pluginManager.withScope { plugin.use { metadataTrackAPI.getTrack(id) } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.withTag("SpottyFly").w(e) { "Couldn't look a song up" }
                null
            }
        }
        track?.let { OwnSong(it, collection?.current().holderOf(it.id) ?: sentBy(it.id) ?: plugin?.pluginId.orEmpty()) }
    }

    suspend fun addTracksToPlaylist(playlistId: String, trackIds: List<String>) {
        if (own != null && isOwnPlaylist(playlistId)) {
            own.add(playlistId, ownSongs(trackIds))
            return
        }
        authPlugin?.let { plugin ->
            val sent = sendable(trackIds)
            if (sent.isNotEmpty()) saying(PlaylistNote.AddFailed) {
                pluginManager.withScope {
                    plugin.use {
                        metadataPlaylistAPI.addTracksToPlaylist(playlistId, sent)
                    }
                }
            }
            playlistCache.invalidateAll()
            changedOnService()
            playlistNotes.tryEmit(
                if (sent.size < trackIds.size) PlaylistNote.LeftOut(trackIds.size - sent.size) else PlaylistNote.Added
            )
        }
    }

    suspend fun removeTracksFromPlaylist(playlistId: String, trackIds: List<String>) {
        if (own != null && isOwnPlaylist(playlistId)) {
            own.remove(playlistId, trackIds)
            return
        }
        authPlugin?.let { plugin ->
            val sent = sendable(trackIds).ifEmpty { return }
            saying(PlaylistNote.ChangeFailed) {
                pluginManager.withScope {
                    plugin.use {
                        metadataPlaylistAPI.removeTracksFromPlaylist(playlistId, sent)
                    }
                }
            }
            playlistCache.invalidateAll()
            changedOnService()
        }
    }
}

/** SpottyFly: see [LibraryRepository.playlistNotes]. */
sealed interface PlaylistNote {
    data object Added : PlaylistNote
    data class LeftOut(val songs: Int) : PlaylistNote
    data object AddFailed : PlaylistNote
    data object ChangeFailed : PlaylistNote
}
