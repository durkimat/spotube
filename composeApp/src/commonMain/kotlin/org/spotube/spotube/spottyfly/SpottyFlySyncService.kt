/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.plugin_interfaces.plugin_apis.metadata.common.PaginationResult
import org.spotube.plugin_interfaces.plugin_apis.metadata.common.PaginationStrategy
import org.spotube.plugin_interfaces.plugin_apis.metadata.playlist.MetadataPlaylist
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.network.connectivity.NetworkMonitor
import org.spotube.spotube.core.network.connectivity.NetworkStatus
import org.spotube.spotube.core.zipline.PluginService
import org.spotube.spotube.core.zipline.PluginServiceScope
import org.spotube.spotube.modules.library.LibraryRepository
import org.spotube.spotube.modules.plugin.PluginManager
import org.spotube.spotube.spottyfly.library.SpottyFlyCollection

/**
 * Syncing through the selected plugin. It asks the plugin itself every time, as the app's own reads
 * may come from a copy of the library hours old.
 */
class PluginSyncService(
    private val plugins: PluginManager,
    private val collection: SpottyFlyCollection,
    private val library: () -> LibraryRepository,
    private val network: NetworkMonitor,
) : SyncService {
    private fun signedIn(): PluginService? =
        plugins.selectedMetadataPlugin.value?.takeIf { it.loggedInFlow.value }

    override fun current(): String? = signedIn()?.pluginId

    private suspend fun <T> ask(block: suspend PluginServiceScope.() -> T): T {
        check(network.status.value == NetworkStatus.Online) { "No connection" }
        val plugin = checkNotNull(signedIn()) { "Not signed in" }
        return plugins.withScope { plugin.use { block() } }
    }

    /**
     * Every page, by position: a plugin may stop early, or a page be short of what it leaves out,
     * and a list read in part would look as if the rest had been removed.
     */
    private suspend fun <T> everything(page: suspend (PaginationStrategy) -> PaginationResult<T>): List<T> {
        val all = mutableListOf<T>()
        var offset = 0
        var total: Int? = null
        do {
            val got = page(PaginationStrategy.Offset(offset, PAGE))
            val expected = total ?: got.totalCount.also { total = it }
            // A page that couldn't be read says there is nothing at all.
            check(got.totalCount > 0 || expected == 0) { "The list could not be read to its end" }
            all += got.items
            offset += PAGE
        } while (offset < expected)
        return all
    }

    override suspend fun owned(): List<MetadataPlaylist> = ask {
        val me = checkNotNull(metadataUserAPI.getUser("")?.id) { "Not signed in" }
        everything { metadataPlaylistAPI.savedPlaylists(it) }.filter { it.owner?.id == me }
    }

    override suspend fun tracks(playlistId: String): List<MetadataTrack> = ask {
        everything { metadataPlaylistAPI.getPlaylistTracks(playlistId, it) }
    }

    override suspend fun create(name: String, description: String): String = ask {
        metadataPlaylistAPI.createPlaylist(
            name = name,
            description = description.ifBlank { null },
            isPublic = false,
            isCollaborating = false,
            imageBase64 = "",
            trackIds = emptyList(),
        ).id
    }

    override suspend fun rename(playlistId: String, name: String) {
        ask { metadataPlaylistAPI.updatePlaylist(playlistId, name, null, null, null, null, null) }
    }

    override suspend fun add(playlistId: String, trackIds: List<String>) =
        ask { metadataPlaylistAPI.addTracksToPlaylist(playlistId, trackIds) }

    override suspend fun remove(playlistId: String, trackIds: List<String>) =
        ask { metadataPlaylistAPI.removeTracksFromPlaylist(playlistId, trackIds) }

    override suspend fun idFor(song: OwnSong): String? {
        val pluginId = current() ?: return null
        return collection.current()?.idOn(pluginId, song.track.id)?.takeUnless(::ofHolyArrs)
    }

    override fun changed() {
        library().invalidateCaches()
        current()?.let(collection::refresh)
    }

    private companion object {
        const val PAGE = 50
    }
}
