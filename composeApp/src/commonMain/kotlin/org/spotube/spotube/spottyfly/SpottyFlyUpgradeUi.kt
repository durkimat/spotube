/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import spotube.composeapp.generated.resources.*

/** Whether any of [tracks] is a download that HolyArrs might have a better copy of. Asks nobody. */
@Composable
internal fun rememberHolyCopyOffered(tracks: List<MetadataTrack>): Boolean {
    val holyArrs: SpottyFlyHolyArrs = koinInject()
    val index: SpottyFlyDownloadIndex = koinInject()
    val sources: SpottyFlySources = koinInject()
    val account by holyArrs.account.collectAsState()
    val downloaded by index.tracks.collectAsState()
    val kept by sources.kept.collectAsState()
    return remember(account, downloaded, kept, tracks) {
        if (!account.ready) false else {
            val here = downloaded.mapTo(HashSet()) { it.id }
            tracks.any { it.id in here && kept[it.id]?.pluginId != HOLYARRS_ID }
        }
    }
}

/**
 * What [track]'s menu should offer: nothing unless HolyArrs has something clearly better than the
 * download, or could be asked for it.
 */
@Composable
internal fun rememberHolyCopyFor(track: MetadataTrack): Boolean {
    val upgrader: SpottyFlyUpgrader = koinInject()
    val possible = rememberHolyCopyOffered(remember(track.id) { listOf(track) })
    val worth by produceState(false, track.id, possible) {
        value = possible && upgrader.look(listOf(track)).let { it.better.isNotEmpty() || it.albums > 0 }
    }
    return worth
}

/**
 * Looks in HolyArrs for copies of [tracks], takes what is there, and says what is happening.
 * [askFirst]: for a playlist, nothing is asked of HolyArrs until the listener agrees to how much.
 */
@Composable
internal fun SpottyFlyHolyCopySheet(
    name: String,
    tracks: List<MetadataTrack>,
    askFirst: Boolean,
    onClose: () -> Unit,
    upgrader: SpottyFlyUpgrader = koinInject(),
    holyArrs: SpottyFlyHolyArrs = koinInject(),
    prefs: SpottyFlyPrefs = koinInject(),
) {
    val reachable by holyArrs.reachable.collectAsState()
    val switchedOn by prefs.holyUpgrades.collectAsState()
    val automatic = switchedOn && remember(switchedOn) { upgrader.byItself() }
    val scope = rememberCoroutineScope()
    val wifi = remember { upgrader.mayRunNow() }
    var look by remember { mutableStateOf<SpottyFlyUpgradeLook?>(null) }
    var agreed by remember { mutableStateOf(false) }
    // What has to be agreed to: albums asked of HolyArrs for a whole playlist, or space the switch doesn't cover.
    fun needsAsking(found: SpottyFlyUpgradeLook) =
        (askFirst && found.albums > 0) || (!automatic && found.better.isNotEmpty() && found.extraBytes > 0)

    LaunchedEffect(Unit) {
        val found = upgrader.look(tracks)
        // Not tied to the sheet: closing it mustn't stop what was chosen.
        if (!needsAsking(found)) {
            upgrader.launchTake(found)
            agreed = true
        }
        look = found
    }

    SpottyFlySheet(name, onClose) {
        val found = look
        @Composable
        fun say(text: String) = Words(text, 14, Modifier.padding(vertical = 6.dp), lines = 6)
        when {
            !reachable -> say(stringResource(Res.string.spottyfly_holy_copy_away))
            found == null -> say(stringResource(Res.string.spottyfly_holy_copy_looking))
            found.better.isEmpty() && found.albums == 0 -> say(stringResource(Res.string.spottyfly_holy_copy_none))
            else -> {
                val better = found.better.size
                val albums = found.albums
                if (!agreed && albums > 0) Words(
                    pluralStringResource(Res.plurals.spottyfly_holy_copy_ask_title, albums, albums), 16,
                    Modifier.padding(vertical = 4.dp), lines = 3,
                )
                if (better > 0) say(pluralStringResource(Res.plurals.spottyfly_holy_copy_replacing, better, better))
                if (better > 0 && !agreed && !automatic && found.extraBytes > 0) {
                    say(stringResource(Res.string.spottyfly_holy_copy_space, sizeText(found.extraBytes)))
                }
                if (albums > 0 && !agreed) {
                    val missing = found.missing.size
                    say(
                        pluralStringResource(Res.plurals.spottyfly_holy_copy_missing, missing, missing) + " " +
                            pluralStringResource(Res.plurals.spottyfly_holy_copy_on_albums, albums, albums)
                    )
                    say(stringResource(Res.string.spottyfly_holy_copy_ask_note))
                }
                if (albums > 0 && agreed) say(pluralStringResource(Res.plurals.spottyfly_holy_copy_asked, albums, albums))
                if (better > 0 && !wifi) say(stringResource(Res.string.spottyfly_holy_copy_wifi))
                if (!agreed) SpottyFlyActions(Modifier.padding(top = 8.dp)) {
                    SpottyFlyAction(
                        if (albums > 0) pluralStringResource(Res.plurals.spottyfly_holy_copy_ask, albums, albums)
                        else stringResource(Res.string.spottyfly_holy_copy_replace),
                        SpottyFlyIcons.Download,
                    ) {
                        upgrader.launchTake(found)
                        agreed = true
                    }
                    SpottyFlyAction(stringResource(Res.string.spottyfly_cancel), SpottyFlyIcons.Close, onClick = onClose)
                }
            }
        }
    }
}
