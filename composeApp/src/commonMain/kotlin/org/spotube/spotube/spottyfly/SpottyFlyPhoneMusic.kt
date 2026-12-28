/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.vinceglb.filekit.dialogs.compose.rememberDirectoryPickerLauncher
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.spotube.modules.library.LibraryState
import org.spotube.spotube.modules.library.LibraryTab
import org.spotube.spotube.modules.library.local_tracks.LibraryLocalTracksViewModel
import org.spotube.spotube.modules.library.local_tracks.media.rememberLocalMediaPermissionState
import org.spotube.spotube.modules.library.playlist.LibraryPlaylistsScreen
import org.spotube.spotube.resources.iconsax.ArrowLeft3
import org.spotube.spotube.resources.iconsax.Iconsax
import spotube.composeapp.generated.resources.*

/** The way, from where the files are wanted, to the settings for them. */
@Composable
internal fun SpottyFlyPhoneMusicRow() {
    var open by remember { mutableStateOf(false) }
    DeviceRow(
        stringResource(Res.string.spottyfly_phone_music),
        stringResource(Res.string.spottyfly_phone_music_about),
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    ) { open = true }
    if (open) SpottyFlyPhoneMusicSheet { open = false }
}

/** The settings for music files of the listener's own: permission to read them, and where they are. */
@Composable
internal fun SpottyFlyPhoneMusicSheet(viewModel: LibraryLocalTracksViewModel = koinViewModel(), onDismiss: () -> Unit) {
    val permission = rememberLocalMediaPermissionState()
    val picker = rememberDirectoryPickerLauncher { folder -> folder?.let(viewModel::addFolder) }
    LaunchedEffect(permission.isGranted) { viewModel.onPermissionChanged(permission.isGranted) }
    SpottyFlySheet(stringResource(Res.string.spottyfly_phone_music), onDismiss) {
        Words(
            stringResource(
                if (permission.isGranted) Res.string.spottyfly_phone_allowed else Res.string.spottyfly_phone_not_allowed
            ),
            13, color = MillenniumTheme.colors.muted, lines = 4,
        )
        Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp)) {
            if (!permission.isGranted) FilterChip(
                stringResource(Res.string.library_local_grant_access), true, permission.requestPermission,
            )
            SpottyFlyAction(stringResource(Res.string.library_local_add_folder), SpottyFlyIcons.Add) { picker.launch() }
        }
    }
}

/**
 * Bringing playlists in from files and saving them out. The pickers and dialogs are Spotube's;
 * the page is our own, so that it doesn't look like a second library.
 */
@Composable
internal fun SpottyFlyTransferPage(libraryState: LibraryState = koinInject()) {
    val ui = LocalSpottyFly.current
    val close = { ui?.standardLibrary = false }
    LaunchedEffect(Unit) { libraryState.onTabSelected(LibraryTab.Playlists) }
    SpottyFlyBack(true, close)
    Column(Modifier.fillMaxSize().background(MillenniumTheme.colors.background).statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
            Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
        ) {
            RoundButton(Iconsax.ArrowLeft3, stringResource(Res.string.spottyfly_back), onClick = close)
            Words(stringResource(Res.string.spottyfly_import_export), 20, weight = FontWeight.ExtraBold)
        }
        Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), Arrangement.spacedBy(8.dp)) {
            SpottyFlyAction(stringResource(Res.string.spottyfly_import), SpottyFlyIcons.Add, onClick = libraryState::requestImportPlaylist)
            SpottyFlyAction(stringResource(Res.string.spottyfly_export), SpottyFlyIcons.Share, onClick = libraryState::requestBulkExportPlaylists)
        }
        Words(
            stringResource(Res.string.spottyfly_import_export_about), 14, Modifier.padding(16.dp),
            color = MillenniumTheme.colors.muted, lines = 6,
        )
        LibraryPlaylistsScreen(listed = false)
    }
}
