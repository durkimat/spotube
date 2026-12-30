/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.unit.dp
import org.spotube.millennium.composables.MillenniumTextField
import androidx.compose.foundation.text.input.rememberTextFieldState
import org.spotube.spotube.modules.saved_tracks.SAVED_TRACKS_COLLECTION_ID
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import org.jetbrains.compose.resources.stringResource
import spotube.composeapp.generated.resources.*
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.ui.Modifier
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import org.spotube.spotube.core.navigation.Routes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import org.koin.compose.koinInject

/**
 * Lets SpottyFly decorate or replace screens without editing upstream's navigation module.
 * Screens it doesn't list, and everything while the standard interface is on, pass through.
 */
fun spottyFlyEntries(base: (NavKey) -> NavEntry<NavKey>): (NavKey) -> NavEntry<NavKey> = { key ->
    val entry = base(key)
    when (key) {
        Routes.Home -> replacing(key, entry) { SpottyFlyHome() }
        Routes.Search -> replacing(key, entry) {
            val offline = spottyFlyOffline()
            Column {
                SpottyFlyHeader(stringResource(Res.string.spottyfly_tab_search))
                if (offline) DownloadSearch() else BelowHeader(entry)
            }
        }
        Routes.Library -> replacing(key, entry) { LibraryRoute() }
        is Routes.Playlist -> if (isOwnPlaylist(key.playlistId)) {
            replacing(key, entry) { SpottyFlyOwnPlaylistPage(key.playlistId) }
        } else syncedOr(key.playlistId, knowingList(key, entry, SpottyFlyListId(SpottyFlyListKind.Playlist, key.playlistId)))
        is Routes.Album -> knowingList(key, entry, SpottyFlyListId(SpottyFlyListKind.Album, key.albumId))
        Routes.SavedTracks ->
            knowingList(key, entry, SpottyFlyListId(SpottyFlyListKind.LikedSongs, SAVED_TRACKS_COLLECTION_ID))
        else -> entry
    }
}

/** A playlist on a service that one of ours is synced with is shown as ours, not twice. */
private fun syncedOr(remoteId: String, entry: NavEntry<NavKey>) =
    NavEntry<NavKey>(Routes.Playlist(remoteId), contentKey = entry.contentKey, metadata = entry.metadata) {
        val store: SpottyFlyPlaylists = koinInject()
        val all by store.playlists.collectAsState()
        val twin = all.firstOrNull { it.link?.remoteId == remoteId }
        if (twin != null && LocalSpottyFly.current != null) SpottyFlyOwnPlaylistPage(twin.id) else entry.Content()
    }

/** Tells the page's header which list it is showing, for its download switch. */
private fun knowingList(key: NavKey, entry: NavEntry<NavKey>, list: SpottyFlyListId) =
    NavEntry(key, contentKey = entry.contentKey, metadata = entry.metadata) {
        CompositionLocalProvider(LocalSpottyFlyList provides list) { entry.Content() }
    }

private fun replacing(key: NavKey, entry: NavEntry<NavKey>, content: @Composable () -> Unit) =
    NavEntry(key, contentKey = entry.contentKey, metadata = entry.metadata) {
        if (LocalSpottyFly.current != null) content() else entry.Content()
    }

/** SpottyFly's library, or its page for importing and exporting. */
@Composable
private fun LibraryRoute() {
    val standard = LocalSpottyFly.current?.standardLibrary == true
    if (standard) SpottyFlyTransferPage() else SpottyFlyLibrary()
}

/** The header has already taken the status bar, so the screen below mustn't again. */
@Composable
private fun ColumnScope.BelowHeader(entry: NavEntry<NavKey>) {
    Box(Modifier.weight(1f).consumeWindowInsets(WindowInsets.statusBars)) { entry.Content() }
}

/** With no connection, search looks through the downloads. */
@Composable
private fun ColumnScope.DownloadSearch() {
    val query = rememberTextFieldState()
    val text = query.text.toString()
    ClearableField(query, Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { fieldModifier ->
        MillenniumTextField(
            state = query,
            placeholder = stringResource(Res.string.spottyfly_search_downloads),
            modifier = fieldModifier,
            contentPadding = ClearableFieldPadding,
        )
    }
    SpottyFlyOfflineNotice(Modifier.padding(vertical = 8.dp))
    Box(Modifier.weight(1f)) {
        Downloaded(matching = { track ->
            text.isBlank() || track.title.contains(text, true) || track.album?.title?.contains(text, true) == true ||
                track.artists.any { it.name.contains(text, true) }
        })
    }
}
