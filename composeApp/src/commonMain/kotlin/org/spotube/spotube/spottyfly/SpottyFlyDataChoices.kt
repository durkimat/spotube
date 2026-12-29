/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.text.font.FontWeight
import compose.icons.FeatherIcons
import compose.icons.feathericons.ChevronDown
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.spotube.core.ui.theming.AppIcon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.spotube.modules.settings.components.SettingCardItem
import spotube.composeapp.generated.resources.*

private val SPACE_CHOICES = listOf(0L, 2L, 5L, 10L, 20L, 50L).map { it shl 30 }

@Composable
private fun Chevron() = AppIcon(FeatherIcons.ChevronDown, null, Modifier.size(20.dp))

/** A setting that shows what is chosen and opens the app's own sheet to change it. */
@Composable
private fun <T> ChoiceRow(title: String, chosen: T, options: List<T>, name: (T) -> String, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    SettingCardItem(title = title, subtitle = name(chosen), trailingContent = { Chevron() }, onClick = { open = true })
    if (open) SpottyFlySheet(title, { open = false }) {
        options.forEach { option ->
            Words(
                name(option), 16,
                Modifier.fillMaxWidth().clickable {
                    onPick(option)
                    open = false
                }.padding(vertical = 12.dp),
                color = if (option == chosen) MillenniumTheme.colors.accent else MillenniumTheme.colors.text,
                weight = FontWeight.Medium,
            )
        }
    }
}

/** The most downloads may take, and whether that has been reached. */
@Composable
internal fun SpottyFlySpaceRow(
    prefs: SpottyFlyPrefs = koinInject(),
    space: SpottyFlySpace = koinInject(),
) {
    val limit by prefs.downloadSpace.collectAsState()
    val full by space.full.collectAsState()
    LaunchedEffect(limit) { space.check() }
    val none = stringResource(Res.string.spottyfly_space_none)
    val names = SPACE_CHOICES.associateWith {
        if (it == 0L) none else stringResource(Res.string.spottyfly_space_gb, (it shr 30).toInt())
    }
    Column {
        ChoiceRow(
            stringResource(Res.string.spottyfly_space_title), limit, SPACE_CHOICES,
            { names[it] ?: sizeText(it) }, prefs::setDownloadSpace,
        )
        full?.let {
            Words(
                stringResource(
                    if (it == SpottyFlyFull.Limit) Res.string.spottyfly_space_limit else Res.string.spottyfly_space_phone
                ),
                13, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp), lines = 3,
            )
        }
    }
}

/** Download quality, what to do about lossless files, and making the ones already here smaller. */
@Composable
internal fun SpottyFlyQualityRows(
    prefs: SpottyFlyPrefs = koinInject(),
    upgrader: SpottyFlyUpgrader = koinInject(),
) {
    val levels by prefs.levels.collectAsState()
    val choice by prefs.lossless.collectAsState()
    val level = levels[2]
    val kbps = level.bitrate?.div(1_000)
    var choosing by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf<SpottyFlyConvertible?>(null) }
    val converting by upgrader.converting.collectAsState()
    val running = converting?.running == true
    // Counted again when the quality changes, and once converting is over.
    val convertible by produceState<SpottyFlyConvertible?>(null, level, running) {
        value = if (running) null else upgrader.convertible()
    }
    val names = mapOf(
        SpottyFlyLossless.Convert to
            (stringResource(Res.string.spottyfly_lossless_convert) to stringResource(Res.string.spottyfly_lossless_convert_help)),
        SpottyFlyLossless.Keep to
            (stringResource(Res.string.spottyfly_lossless_keep) to stringResource(Res.string.spottyfly_lossless_keep_help)),
        SpottyFlyLossless.Skip to
            (stringResource(Res.string.spottyfly_lossless_skip) to stringResource(Res.string.spottyfly_lossless_skip_help)),
    )

    Column {
        val levelNames = spottyFlyLevelNames()
        ChoiceRow(
            stringResource(Res.string.spottyfly_quality), level, SpottyFlyLevel.entries,
            { levelNames.getValue(it) }, { prefs.setLevel(2, it) },
        )
        if (kbps != null) {
            SettingCardItem(
                title = stringResource(Res.string.spottyfly_lossless_title),
                subtitle = if (choice == SpottyFlyLossless.Convert) {
                    stringResource(Res.string.spottyfly_lossless_convert_to, kbps)
                } else names.getValue(choice).first,
                trailingContent = { Chevron() },
                onClick = { choosing = true },
            )
        }
        val found = convertible?.takeIf { it.tracks.isNotEmpty() }
        val now = converting
        val under = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp)
        if (now != null && now.running) {
            Words(stringResource(Res.string.spottyfly_convert_running, now.done + 1, now.total), 14, under)
        } else {
            if (found != null) {
                SpottyFlyActions(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 6.dp)) {
                    SpottyFlyAction(
                        pluralStringResource(Res.plurals.spottyfly_convert_button, found.tracks.size, found.tracks.size),
                        SpottyFlyIcons.Download, onCard = true,
                    ) { confirming = found }
                }
                Words(stringResource(Res.string.spottyfly_convert_frees, sizeText(found.frees)), 13, under)
            }
            val left = now?.left ?: 0
            if (left > 0) Words(pluralStringResource(Res.plurals.spottyfly_convert_left, left, left), 13, under, lines = 3)
        }
    }

    if (choosing) SpottyFlySheet(stringResource(Res.string.spottyfly_lossless_title), { choosing = false }) {
        SpottyFlyLossless.entries.forEach { option ->
            val (name, help) = names.getValue(option)
            Column(
                Modifier.fillMaxWidth().clickable {
                    prefs.setLossless(option)
                    choosing = false
                }.padding(vertical = 10.dp)
            ) {
                Words(
                    name, 16, color = if (option == choice) MillenniumTheme.colors.accent else MillenniumTheme.colors.text,
                    weight = FontWeight.Medium, lines = 2,
                )
                Words(help, 13, Modifier.padding(top = 2.dp), lines = 3)
            }
        }
    }

    confirming?.let { songs ->
        val count = songs.tracks.size
        SpottyFlySheet(pluralStringResource(Res.plurals.spottyfly_convert_title, count, count), { confirming = null }) {
            Words(
                pluralStringResource(
                    Res.plurals.spottyfly_convert_body, count, count, songs.bitrate / 1_000, sizeText(songs.frees)
                ),
                14, Modifier.padding(vertical = 6.dp), lines = 6,
            )
            Words(stringResource(Res.string.spottyfly_convert_note), 14, Modifier.padding(vertical = 6.dp), lines = 6)
            SpottyFlyActions(Modifier.padding(top = 8.dp)) {
                SpottyFlyAction(stringResource(Res.string.spottyfly_convert_go), SpottyFlyIcons.Download) {
                    upgrader.launchConvert(songs)
                    confirming = null
                }
                SpottyFlyAction(stringResource(Res.string.spottyfly_cancel), SpottyFlyIcons.Close) { confirming = null }
            }
        }
    }
}
