/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import spotube.composeapp.generated.resources.spottyfly_cast_kept
import org.spotube.spotube.modules.shell.LocalAppSnackbarHostState
import org.spotube.spotube.core.i18n.getString
import androidx.compose.runtime.LaunchedEffect
import spotube.composeapp.generated.resources.spottyfly_connected_to
import org.spotube.spotube.core.discovery.rememberLocalNetworkPermissionRequester
import org.spotube.millennium.composables.MillenniumDialogHeader
import org.spotube.millennium.composables.MillenniumDialogTitle
import org.spotube.millennium.composables.MillenniumDialogClose
import org.spotube.millennium.composables.MillenniumDialogBody
import org.spotube.millennium.composables.MillenniumDialog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.spotube.core.audioplayer.output.AudioOutput
import org.spotube.spotube.core.audioplayer.output.AudioOutputKind
import org.spotube.spotube.modules.shell.output.AudioOutputViewModel
import org.spotube.spotube.modules.shell.output.label
import org.spotube.spotube.resources.iconsax.*
import spotube.composeapp.generated.resources.*

/** Where to play: this phone and what is paired with it, a player on the network, or a Music Assistant speaker. */
/** Says when a song couldn't be cast and the one before it was left playing. */
@Composable
internal fun SpottyFlyCastNotices() {
    val speakers: SpottyFlySpeakers = koinInject()
    val messages = LocalAppSnackbarHostState.current
    LaunchedEffect(Unit) {
        speakers.kept.collect { messages?.showSnackbar(getString(Res.string.spottyfly_cast_kept, it)) }
    }
}

@Composable
internal fun SpottyFlyDevicesDialog(onDismiss: () -> Unit) {
    val speakers: SpottyFlySpeakers = koinInject()
    val prefs: SpottyFlyPrefs = koinInject()
    val device: SpottyFlyDevice? = remember { org.koin.mp.KoinPlatform.getKoin().getOrNull<SpottyFlyDevice>() }
    val outputs: AudioOutputViewModel = koinViewModel()
    val outputState by outputs.uiState.collectAsState()
    val state by speakers.state.collectAsState()
    val server by prefs.musicAssistant.collectAsState()
    val configured = server.first.isNotBlank() && server.second.isNotBlank()
    val scope = rememberCoroutineScope()
    val colors = MillenniumTheme.colors
    LaunchedEffect(configured) { speakers.refresh() }
    // Nothing on the network can be found without this permission; search again as soon as it is given.
    val permissionScope = rememberCoroutineScope()
    val askForNetwork = rememberLocalNetworkPermissionRequester(onAnswered = { permissionScope.launch { speakers.scan() } })
    LaunchedEffect(Unit) {
        askForNetwork()
        speakers.scan()
    }

    // Shown as connecting until the speaker has the music, then the panel goes.
    var connecting by remember { mutableStateOf<String?>(null) }
    fun connect(id: String) {
        connecting = id
        val job = speakers.launchPlayOn(id)
        scope.launch {
            job.join()
            if (speakers.state.value.active == id) onDismiss() else connecting = null
        }
    }

    SpottyFlySheet(stringResource(Res.string.spottyfly_devices_title), onDismiss) {
                connecting?.let { id ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SpottyFlySpinner()
                        Words(
                            stringResource(Res.string.spottyfly_connecting, state.speakers.firstOrNull { it.id == id }?.name.orEmpty()),
                            14, color = colors.accent, weight = FontWeight.Bold,
                        )
                    }
                }
                state.activeSpeaker?.let { speaker ->
                    Words(stringResource(Res.string.spottyfly_playing_on, speaker.name), 14, color = colors.accent, weight = FontWeight.Bold)
                    speaker.nowPlaying?.let { Words(it, 12, color = colors.muted, lines = 2) }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        RoundButton(Iconsax.IconsaxPrevious, stringResource(Res.string.player_previous_content_description)) { scope.launch { speakers.previous() } }
                        RoundButton(
                            if (speaker.playing) SpottyFlyIcons.Pause else SpottyFlyIcons.Play,
                            stringResource(if (speaker.playing) Res.string.player_pause_content_description else Res.string.player_play_content_description),
                        ) { scope.launch { speakers.playPause() } }
                        RoundButton(Iconsax.IconsaxNext, stringResource(Res.string.player_next_content_description)) { scope.launch { speakers.next() } }
                        if (speaker.volume != null) {
                            DeviceRow("\u2212", null, Modifier.width(32.dp)) { scope.launch { speakers.changeVolume(-1) } }
                            Words("${speaker.volume}", 13)
                            DeviceRow("+", null, Modifier.width(32.dp)) { scope.launch { speakers.changeVolume(1) } }
                        }
                    }
                }

                // "This phone" follows Android (the car, headphones or the speaker). The phone's own speaker isn't
                // offered by itself: picking it forced the sound out of the phone in the car, and was remembered.
                val others = outputState.items.takeUnless { outputState.usesSystemPicker }.orEmpty()
                    .filter { !it.isSystemDefault && it.kind != AudioOutputKind.SPEAKER }
                DeviceRow(
                    stringResource(Res.string.spottyfly_this_phone),
                    stringResource(Res.string.spottyfly_this_phone_help),
                    selected = state.active == null && others.none { it.selected },
                ) {
                    outputs.select(AudioOutput.SYSTEM_DEFAULT_ID)
                    scope.launch { speakers.backToPhone() }
                    onDismiss()
                }
                others.forEach { item ->
                    DeviceRow(
                        item.name.ifBlank { stringResource(item.kind.label) },
                        stringResource(item.kind.label),
                        selected = state.active == null && item.selected,
                    ) {
                        outputs.select(item.id)
                        scope.launch { speakers.backToPhone() }
                        onDismiss()
                    }
                }
                if (device != null) DeviceRow(stringResource(Res.string.spottyfly_bluetooth), stringResource(Res.string.spottyfly_bluetooth_help)) {
                    device.openBluetoothSettings()
                    onDismiss()
                }

                Section(stringResource(Res.string.spottyfly_devices_network))
                val direct = state.speakers.filter { it.kind != null }
                val castNote = when {
                    state.castFailed -> Res.string.spottyfly_cast_failed
                    state.scanning -> Res.string.spottyfly_cast_looking
                    direct.isEmpty() -> Res.string.spottyfly_cast_none
                    else -> null
                }
                if (castNote != null) Words(stringResource(castNote), 12, color = colors.muted, lines = 4)
                direct.forEach { speaker ->
                    DeviceRow(speaker.name, speaker.kind, selected = speaker.id == state.active) { connect(speaker.id) }
                }
                if (!state.scanning) DeviceRow(stringResource(Res.string.spottyfly_cast_again), null) {
                    scope.launch { speakers.scan() }
                }

                Section(stringResource(Res.string.spottyfly_devices_assistant))
                val note = when {
                    !configured -> Res.string.spottyfly_assistant_setup
                    state.problem == SpottyFlySpeakerProblem.Unreachable -> Res.string.spottyfly_assistant_unreachable
                    state.problem == SpottyFlySpeakerProblem.Refused -> Res.string.spottyfly_assistant_refused
                    state.problem == SpottyFlySpeakerProblem.NothingFound -> Res.string.spottyfly_assistant_nothing
                    state.problem == SpottyFlySpeakerProblem.Failed -> Res.string.spottyfly_assistant_failed
                    state.busy -> Res.string.spottyfly_assistant_sending
                    else -> null
                }
                if (note != null) Words(stringResource(note), 12, color = colors.muted, lines = 4)
                if (state.missing > 0) Words(stringResource(Res.string.spottyfly_assistant_missing, state.missing), 12, color = colors.muted, lines = 2)
                if (configured) state.speakers.filter { it.kind == null }.forEach { speaker ->
                    DeviceRow(speaker.name, speaker.nowPlaying.takeIf { speaker.playing }, selected = speaker.id == state.active) {
                        // Carries on if the list is closed.
                        connect(speaker.id)
                    }
                }
    }
}

@Composable
private fun Section(title: String) {
    Words(title, 12, Modifier.padding(top = 14.dp, bottom = 4.dp), color = MillenniumTheme.colors.muted, weight = FontWeight.Bold)
}

@Composable
internal fun DeviceRow(
    name: String,
    detail: String?,
    modifier: Modifier = Modifier.fillMaxWidth(),
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    Column(modifier.clickable(onClick = onClick).padding(vertical = rowSpace(9.dp))) {
        Words(name, 15, color = if (selected) MillenniumTheme.colors.accent else MillenniumTheme.colors.text, weight = FontWeight.Medium)
        if (detail != null) Words(detail, 12, color = MillenniumTheme.colors.muted, lines = 2)
    }
}

/** The player's button for choosing where to play, naming the speaker in use. */
@Composable
internal fun SpottyFlyDevicesButton(modifier: Modifier = Modifier) {
    val speakers: SpottyFlySpeakers = koinInject()
    val state by speakers.state.collectAsState()
    var open by remember { mutableStateOf(false) }
    val active = state.activeSpeaker
    Row(modifier.clickable { open = true }, verticalAlignment = Alignment.CenterVertically) {
        RoundButton(
            SpottyFlyIcons.Devices,
            stringResource(Res.string.spottyfly_devices_title),
            tint = if (active != null) MillenniumTheme.colors.accent else MillenniumTheme.colors.text,
        ) { open = true }
        if (active != null) Words(active.name, 12, color = MillenniumTheme.colors.accent)
    }
    if (open) SpottyFlyDevicesDialog { open = false }
}

/** "Playing on" the speaker in use, or "Connected to" it while nothing is sounding; null for the phone. */
@Composable
internal fun speakerLine(name: String? = null): String? {
    val speakers: SpottyFlySpeakers = koinInject()
    val state by speakers.state.collectAsState()
    val remote by speakers.remote.collectAsState()
    val speaker = name ?: state.activeSpeaker?.name ?: return null
    val playing = remote?.playing ?: (state.activeSpeaker?.playing == true)
    return stringResource(if (playing) Res.string.spottyfly_playing_on else Res.string.spottyfly_connected_to, speaker)
}

/** Above the tabs while a speaker is in use, so a paused phone isn't a puzzle. */
@Composable
internal fun SpottyFlySpeakerBanner() {
    val speakers: SpottyFlySpeakers = koinInject()
    val state by speakers.state.collectAsState()
    var open by remember { mutableStateOf(false) }
    // The app rebuilds its sliding player, closing it, when the bottom bar changes height.
    // So only appear or disappear while the player is shut.
    val playerOpen = LocalSpottyFly.current?.playerOpen == true
    var shown by remember { mutableStateOf(state.activeSpeaker?.name) }
    if (!playerOpen) shown = state.activeSpeaker?.name
    shown?.let { name ->
        Words(
            speakerLine(name).orEmpty(), 12,
            Modifier.fillMaxWidth().clickable { open = true }.padding(horizontal = 16.dp, vertical = rowSpace(8.dp)),
            color = MillenniumTheme.colors.accent, weight = FontWeight.Bold,
        )
    }
    if (open) SpottyFlyDevicesDialog { open = false }
}
