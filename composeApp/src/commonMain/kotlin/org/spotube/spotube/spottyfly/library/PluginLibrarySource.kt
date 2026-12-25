/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly.library

import org.spotube.plugin_interfaces.plugin_apis.metadata.common.PaginationStrategy
import org.spotube.spotube.core.zipline.PluginService
import org.spotube.spotube.modules.plugin.PluginManager

/** A metadata plugin, asked only to read. */
internal class PluginLibrarySource(
    private val plugins: PluginManager,
    private val service: PluginService,
) : LibrarySource {
    private suspend fun <T> ask(block: suspend org.spotube.spotube.core.zipline.PluginServiceScope.() -> T): T =
        plugins.withScope { service.use { block() } }

    override suspend fun savedTracks(page: PaginationStrategy?) = ask { metadataTrackAPI.savedTracks(page) }
    override suspend fun savedPlaylists(page: PaginationStrategy?) =
        ask { metadataPlaylistAPI.savedPlaylists(page) }
    override suspend fun playlistTracks(id: String, page: PaginationStrategy?) =
        ask { metadataPlaylistAPI.getPlaylistTracks(id, page) }
    override suspend fun savedAlbums(page: PaginationStrategy?) = ask { metadataAlbumAPI.savedAlbums(page) }
    override suspend fun albumTracks(id: String, page: PaginationStrategy?) =
        ask { metadataAlbumAPI.getAlbumTracks(id, page) }
    override suspend fun savedArtists(page: PaginationStrategy?) = ask { metadataArtistAPI.savedArtists(page) }
}
