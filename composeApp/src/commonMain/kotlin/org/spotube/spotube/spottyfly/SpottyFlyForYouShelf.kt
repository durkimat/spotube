/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.jetbrains.compose.resources.pluralStringResource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.spotube.millennium.composables.MillenniumDialog
import org.spotube.millennium.composables.MillenniumDialogBody
import org.spotube.millennium.composables.MillenniumDialogClose
import org.spotube.millennium.composables.MillenniumDialogHeader
import org.spotube.millennium.composables.MillenniumDialogTitle
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.spotube.modules.settings.components.SwitchSettingCard
import org.spotube.spotube.modules.settings.components.TextInputSettingCard
import spotube.composeapp.generated.resources.*

/** The listener's own mixes on Home, or how to get them. */
@Composable
internal fun SpottyFlyForYouShelf(forYou: SpottyFlyForYou) {
    val state by forYou.state.collectAsState()
    var settings by remember { mutableStateOf(false) }
    val saved = state.saved
    val colors = MillenniumTheme.colors

    if (settings) {
        val dialogGlass = spottyFlyDialogGlass()
        MillenniumDialog(modifier = dialogGlass ?: Modifier, panelBackground = dialogGlass?.let { SolidColor(Color.Transparent) }, visible = true, onDismissRequest = { settings = false }) {
            MillenniumDialogHeader(background = spottyFlyDialogBar()) {
                MillenniumDialogTitle(text = stringResource(Res.string.spottyfly_for_you))
                MillenniumDialogClose()
            }
            MillenniumDialogBody(scrollable = false) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextInputSettingCard(
                        title = stringResource(Res.string.spottyfly_for_you_name),
                        subtitle = saved.typed.ifBlank {
                            saved.listener?.name ?: stringResource(Res.string.spottyfly_for_you_name_help)
                        },
                        value = saved.typed,
                        onValueSaved = forYou::setName,
                    )
                    SwitchSettingCard(
                        title = stringResource(Res.string.spottyfly_for_you_only),
                        subtitle = stringResource(Res.string.spottyfly_for_you_only_help),
                        checked = saved.hideShared,
                        onCheckedChange = forYou::setHideShared,
                    )
                }
            }
        }
    }

    if (saved.listener == null && saved.dismissed) return
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Words(stringResource(Res.string.spottyfly_for_you), 18, Modifier.weight(1f), FontWeight.ExtraBold)
            Pill(stringResource(Res.string.spottyfly_for_you_options)) { settings = true }
        }
        val note = when {
            saved.listener == null -> stringResource(Res.string.spottyfly_for_you_connect)
            saved.mixes.isNotEmpty() -> null
            state.loading -> stringResource(Res.string.spottyfly_for_you_looking)
            state.failed -> stringResource(Res.string.spottyfly_for_you_failed)
            else -> stringResource(Res.string.spottyfly_for_you_nothing)
        }
        if (note != null) {
            Words(note, 13, Modifier.padding(horizontal = 16.dp), color = colors.muted, lines = 4)
            if (saved.listener == null) Box(Modifier.padding(horizontal = 16.dp)) {
                Pill(stringResource(Res.string.spottyfly_for_you_not_now), forYou::dismiss)
            }
        }
        if (saved.mixes.isNotEmpty()) LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(saved.mixes, key = { it.name }) { mix ->
                Column(Modifier.width(148.dp).clickable { forYou.play(mix) }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        Modifier.size(148.dp).clip(RoundedCornerShape(4.dp))
                            .background(Brush.linearGradient(listOf(colors.accent.copy(alpha = 0.75f), colors.raised)))
                            .padding(12.dp),
                        contentAlignment = Alignment.BottomStart,
                    ) {
                        Words(mix.name, 20, weight = FontWeight.ExtraBold, lines = 3)
                    }
                    Words(
                        when (mix.name) {
                            state.starting -> stringResource(Res.string.spottyfly_for_you_finding)
                            state.empty -> stringResource(Res.string.spottyfly_for_you_none_found)
                            else -> pluralStringResource(Res.plurals.spottyfly_for_you_songs, mix.songs.size, mix.songs.size)
                        },
                        12, color = colors.muted, lines = 2,
                    )
                }
            }
        }
    }
}

@Composable
private fun Pill(label: String, onClick: () -> Unit) {
    Box(
        Modifier.clip(CircleShape).background(MillenniumTheme.colors.raised).clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
    ) {
        Words(label, 12, weight = FontWeight.Bold)
    }
}
