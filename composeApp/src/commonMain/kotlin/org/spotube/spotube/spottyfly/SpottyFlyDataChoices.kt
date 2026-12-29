/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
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
import org.spotube.spotube.modules.settings.components.SelectionSettingCard
import spotube.composeapp.generated.resources.*

private val SPACE_CHOICES = listOf(0L, 2L, 5L, 10L, 20L, 50L).map { it shl 30 }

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
        SelectionSettingCard(
            title = stringResource(Res.string.spottyfly_space_title),
            selectedOption = limit,
            options = SPACE_CHOICES,
            optionLabel = { names[it] ?: sizeText(it) },
            onOptionSelected = prefs::setDownloadSpace,
            menuTitle = stringResource(Res.string.spottyfly_space_title),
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
    var confirming by remember { mutableStateOf<SpottyFlyConvertible?>(null) }
    val converting by upgrader.converting.collectAsState()
    val running = converting?.running == true
    // Counted again when the quality changes, and once converting is over.
    val convertible by produceState<SpottyFlyConvertible?>(null, level, running) {
        value = if (running) null else upgrader.convertible()
    }
    Column {
        QualityChoice(2, stringResource(Res.string.spottyfly_quality))
        if (kbps != null) {
            val names = mapOf(
                SpottyFlyLossless.Convert to Triple(
                    Res.string.spottyfly_lossless_convert_short,
                    stringResource(Res.string.spottyfly_lossless_convert_to, kbps),
                    Res.string.spottyfly_lossless_convert_help,
                ),
                SpottyFlyLossless.Keep to Triple(
                    Res.string.spottyfly_lossless_keep_short,
                    stringResource(Res.string.spottyfly_lossless_keep),
                    Res.string.spottyfly_lossless_keep_help,
                ),
                SpottyFlyLossless.Skip to Triple(
                    Res.string.spottyfly_lossless_skip_short,
                    stringResource(Res.string.spottyfly_lossless_skip),
                    Res.string.spottyfly_lossless_skip_help,
                ),
            )
            SelectionSettingCard(
                title = stringResource(Res.string.spottyfly_lossless_title),
                selectedOption = choice,
                options = SpottyFlyLossless.entries,
                optionLabel = { names.getValue(it).second },
                optionHelp = { stringResource(names.getValue(it).third) },
                buttonLabel = { stringResource(names.getValue(it).first) },
                onOptionSelected = prefs::setLossless,
                menuTitle = stringResource(Res.string.spottyfly_lossless_title),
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
