/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.runtime.rememberCoroutineScope
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.millennium.composables.MillenniumTextField
import org.spotube.spotube.modules.library.LibraryRepository
import spotube.composeapp.generated.resources.*

/** A change carries on after the menu that asked for it has closed. */
private val changes = CoroutineScope(SupervisorJob() + Dispatchers.Main)

internal fun spottyFlyChange(block: suspend () -> Unit) {
    changes.launch {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.withTag("SpottyFly").w(e) { "Couldn't change the library" }
        }
    }
}

/**
 * Adds songs to a playlist: the listener's own keeps the songs as they are, an account's is sent to
 * its service, which says on screen what became of them.
 */
@Composable
internal fun rememberAdder(): (String, List<OwnSong>, suspend () -> Unit) -> Unit {
    val store: SpottyFlyPlaylists = koinInject()
    val library: LibraryRepository = koinInject()
    return remember(store, library) {
        { id, songs, after ->
            spottyFlyChange {
                try {
                    if (isOwnPlaylist(id)) {
                        store.add(id, songs)
                        library.playlistNotes.tryEmit(org.spotube.spotube.modules.library.PlaylistNote.Added)
                    } else {
                        library.addTracksToPlaylist(id, songs.map { it.track.id })
                    }
                } finally {
                    after()
                }
            }
        }
    }
}

/** The sheet for adding [songs] to a playlist. */
@Composable
internal fun SpottyFlyAddSongs(songs: List<MetadataTrack>, onDismiss: () -> Unit) {
    val adder = rememberAdder()
    val sourceOf: SpottyFlySourceOf = koinInject()
    val scope = rememberCoroutineScope()
    SpottyFlyAddToPlaylist(onDismiss = onDismiss) { target ->
        scope.launch { adder(target, songs.map { OwnSong(it, sourceOf(it.id)) }) {} }
    }
}

/** Renaming or deleting one of the signed-in account's playlists. */
@Composable
internal fun SpottyFlyAccountPlaylistSheet(
    id: String,
    title: String,
    description: String,
    onDismiss: () -> Unit,
    onSaved: () -> Unit = {},
    onDeleted: () -> Unit = {},
) {
    val library: LibraryRepository = koinInject()
    val downloader: SpottyFlyDownloader = koinInject()
    val name = rememberTextFieldState(title)
    val about = rememberTextFieldState(description)
    var sure by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    SpottyFlySheet(stringResource(Res.string.spottyfly_edit), onDismiss, typing = true) {
        MillenniumTextField(state = name, placeholder = stringResource(Res.string.spottyfly_own_name), modifier = Modifier.fillMaxWidth())
        Box(Modifier.padding(top = 8.dp)) {
            MillenniumTextField(
                state = about,
                placeholder = stringResource(Res.string.spottyfly_own_description),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Row(Modifier.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(stringResource(Res.string.spottyfly_save_changes), true) {
                val typed = name.text.toString().trim()
                if (typed.isEmpty() || saving) return@FilterChip
                saving = true
                // Who can see it is left as it is.
                spottyFlyChange {
                    try {
                        library.updatePlaylist(id, typed, about.text.toString().ifBlank { null }, null, null, null, null)
                        onSaved()
                        onDismiss()
                    } finally {
                        saving = false
                    }
                }
            }
        }
        DeviceRow(
            stringResource(if (sure) Res.string.spottyfly_account_delete_confirm else Res.string.spottyfly_own_delete), null,
        ) {
            if (!sure) sure = true
            else {
                onDismiss()
                onDeleted()
                spottyFlyChange {
                    downloader.launchTurnOff(SpottyFlyListId(SpottyFlyListKind.Playlist, id))
                    library.deletePlaylist(id)
                }
            }
        }
    }
}
