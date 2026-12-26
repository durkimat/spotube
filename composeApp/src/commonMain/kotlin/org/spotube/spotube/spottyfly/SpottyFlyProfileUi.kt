/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import io.github.vinceglb.filekit.dialogs.FileKitType
import io.github.vinceglb.filekit.dialogs.compose.rememberFilePickerLauncher
import io.github.vinceglb.filekit.readBytes
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.millennium.composables.MillenniumTextField
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.spotube.modules.library.local.encodeLocalCoverThumbnail
import spotube.composeapp.generated.resources.*

@Composable
internal fun profileName(): String {
    val store: SpottyFlyProfile = koinInject()
    val profile by store.profile.collectAsState()
    return profile.name.ifBlank { stringResource(Res.string.spottyfly_name) }
}

/** The listener's picture, or their initial. */
@Composable
internal fun ProfilePicture(size: Int, modifier: Modifier = Modifier) {
    val store: SpottyFlyProfile = koinInject()
    val profile by store.profile.collectAsState()
    val image = store.picturePath(profile)
    Box(
        modifier.size(size.dp).clip(CircleShape).background(MillenniumTheme.colors.accent),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            profileName().take(1).uppercase(),
            style = TextStyle(color = Color.Black, fontSize = (size / 2).sp, fontWeight = FontWeight.Bold),
        )
        if (image != null) AsyncImage(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

@Composable
internal fun SpottyFlyProfileSheet(onDismiss: () -> Unit) {
    val store: SpottyFlyProfile = koinInject()
    val profile by store.profile.collectAsState()
    val scope = rememberCoroutineScope()
    val name = rememberTextFieldState(profile.name)
    val picker = rememberFilePickerLauncher(type = FileKitType.Image) { file ->
        if (file != null) scope.launch { encodeLocalCoverThumbnail(file.readBytes())?.let(store::setPicture) }
    }
    SpottyFlySheet(stringResource(Res.string.spottyfly_profile_title), onDismiss, typing = true) {
        Words(
            stringResource(Res.string.spottyfly_profile_about), 13, Modifier.padding(bottom = 12.dp),
            color = MillenniumTheme.colors.muted, lines = 3,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ProfilePicture(64)
            FilterChip(stringResource(Res.string.spottyfly_choose_picture), false) { picker.launch() }
            if (profile.picture.isNotBlank()) {
                FilterChip(stringResource(Res.string.spottyfly_remove), false) { store.setPicture(null) }
            }
        }
        MillenniumTextField(
            state = name,
            placeholder = stringResource(Res.string.spottyfly_profile_name),
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
        )
        Row {
            FilterChip(stringResource(Res.string.spottyfly_save_changes), true) {
                store.setName(name.text.toString())
                onDismiss()
            }
        }
    }
}
