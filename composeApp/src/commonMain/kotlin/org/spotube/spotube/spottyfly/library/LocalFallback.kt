/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly.library

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import org.spotube.plugin_interfaces.plugin_apis.metadata.artist.MetadataArtist
import org.spotube.plugin_interfaces.plugin_apis.metadata.artist.MetadataArtistOverview
import kotlin.time.Duration.Companion.seconds

private val PATIENCE = 4.seconds

/**
 * Asks the service, but never keeps the listener waiting when the phone has an answer of its own:
 * [local] is used if the service fails or is slow. With nothing local it behaves as [ask] does.
 */
internal suspend fun <T> orLocal(local: T?, ask: suspend () -> T): T {
    if (local == null) return ask()
    return try {
        withTimeoutOrNull(PATIENCE) { ask() } ?: local
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        local
    }
}

/** An artist's page made from what is in the library. */
internal fun overviewOf(library: CombinedLibrary, artist: MetadataArtist.Detailed) = MetadataArtistOverview(
    artist = artist,
    top10Tracks = library.tracksByArtist(artist.id).take(10),
    albums = pageOf(library.albumsByArtist(artist.id), null, 20),
    relatedArtists = pageOf(emptyList(), null, 20),
    featuredPlaylists = pageOf(emptyList(), null, 20),
)
