/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.spotube.millennium.composables.MillenniumSwitch
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.spotube.core.audioplayer.AudioPlayerInterface
import org.spotube.spotube.core.audioplayer.AudioPlayerQueue
import org.spotube.spotube.core.audioplayer.QueueEntry
import org.spotube.spotube.core.ui.theming.AppIcon
import org.spotube.spotube.modules.shell.PlayerOptionsViewModel
import org.spotube.spotube.modules.shell.PlayerUiState
import org.spotube.spotube.modules.shell.SleepTimerWheel
import org.spotube.spotube.modules.shell.formatPlayerTime
import spotube.composeapp.generated.resources.*

private enum class SpokenSheet { Chapters, Speed, Sleep, Listening }

private val SPEEDS = listOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
private val SKIPS = listOf(5, 10, 15, 30, 45, 60)

private fun speedLabel(speed: Float): String {
    val hundredths = (speed * 100).roundToInt()
    return "${hundredths / 100}" + (if (hundredths % 100 == 0) "" else "." + (hundredths % 100).toString().padStart(2, '0').trimEnd('0')) + "×"
}

@Composable
private fun span(ms: Long): String {
    val minutes = (ms / 60_000).toInt()
    return if (minutes >= 60) stringResource(Res.string.spottyfly_spoken_hours, minutes / 60, minutes % 60)
    else stringResource(Res.string.spottyfly_spoken_minutes, minutes.coerceAtLeast(1))
}

/**
 * The player's controls for a book or podcast: chapters in place of songs, short steps back and on,
 * its own speed, and nothing that only makes sense for music.
 */
@Composable
internal fun ColumnScope.SpottyFlySpokenControls(
    origin: Origin,
    state: PlayerUiState,
    isJamGuest: Boolean,
    onPlayPause: () -> Unit,
    onEqualizer: () -> Unit,
) {
    val colors = MillenniumTheme.colors
    val broadcast: SpottyFlyBroadcast = koinInject()
    val queue: AudioPlayerQueue = koinInject()
    val player: AudioPlayerInterface = koinInject()
    val options: PlayerOptionsViewModel = koinViewModel()
    val optionsState by options.uiState.collectAsState()
    val remote = rememberSpottyFlyRemote()
    val scope = rememberCoroutineScope()
    val saved by broadcast.saved.collectAsState()
    val entries by queue.queueFlow.collectAsState()
    val listening = saved.listening
    val current = state.currentQueueEntry as? QueueEntry.LocalTrack ?: return

    val files = remember(entries, current) {
        entries.filterIsInstance<QueueEntry.LocalTrack>().takeIf { all -> all.any { it.url == current.url } } ?: listOf(current)
    }
    val parts = remember(files, origin.marks) {
        spokenParts(files.map { Triple(it.name, broadcast.address(it.url), it.duration) }, origin.marks)
    }
    val file = files.indexOfFirst { it.url == current.url }.coerceAtLeast(0)
    val position = state.position.inWholeMilliseconds
    val length = state.seekDuration.inWholeMilliseconds.takeIf { it > 0 } ?: current.duration
    val at = partAt(parts, file, position).coerceAtLeast(0)
    val part = parts.getOrNull(at) ?: Part(file, current.name, 0, length)
    val from = part.startMs
    val to = part.endMs.takeIf { it > from } ?: length
    val speed = listening.speeds[origin.id] ?: 1f
    var sheet by remember { mutableStateOf<SpokenSheet?>(null) }
    var dragged by remember { mutableStateOf<Float?>(null) }

    fun seek(ms: Long) {
        if (isJamGuest) return
        if (remote != null) remote.seek(ms.coerceAtLeast(0))
        else scope.launch { player.seekTo(ms.coerceAtLeast(0).milliseconds) }
    }

    /** To [ms] into queued file [other], whichever is playing now. */
    fun go(other: Int, ms: Long, play: Boolean = true) {
        if (isJamGuest) return
        if (other == file) return seek(ms)
        val target = files.getOrNull(other) ?: return
        broadcast.aim(target.url, ms)
        val index = entries.indexOfFirst { it === target }
        if (index >= 0) scope.launch { player.jumpTo(index, autoPlay = play) }
    }

    fun step(by: Long) {
        val target = position + by
        val before = files.getOrNull(file - 1)
        // Skipping into another file leaves a paused book paused.
        val playing = state.isPlaying || state.isBuffering
        when {
            length > 0 && target >= length && file < files.lastIndex -> go(file + 1, 0, playing)
            target < 0 && before != null && before.duration > 0 -> go(file - 1, before.duration + target, playing)
            else -> seek(target)
        }
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Words(part.title, 22, weight = FontWeight.ExtraBold, lines = 2)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (origin.book) SpottyFlySourceBadge(bookSource(origin.id), Modifier.padding(end = 6.dp))
                Words(state.artists, 15, color = colors.muted)
            }
        }
        RoundButton(SpottyFlyIcons.More, stringResource(Res.string.player_options_content_description)) { sheet = SpokenSheet.Listening }
    }

    Column {
        val span = (to - from).coerceAtLeast(1)
        val done = ((position - from).toFloat() / span).coerceIn(0f, 1f)
        SpottyFlySeekBar(
            value = dragged ?: done,
            bufferedProgress = 0f,
            isBuffering = state.isBuffering,
            onValueChange = { dragged = it },
            onValueChangeFinished = { dragged?.let { seek(from + (span * it).toLong()) }; dragged = null },
            enabled = length > 0 && !isJamGuest,
            label = stringResource(Res.string.player_seek_label),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Words(formatPlayerTime((position - from).coerceAtLeast(0).milliseconds), 11, color = colors.muted)
            Words(
                stringResource(
                    if (origin.book) Res.string.spottyfly_spoken_chapter_of else Res.string.spottyfly_spoken_episode_of,
                    at + 1, parts.size.coerceAtLeast(1),
                ),
                11, color = colors.muted,
            )
            Words("-" + formatPlayerTime((to - position).coerceAtLeast(0).milliseconds), 11, color = colors.muted)
        }
        // Only where every file's length is known can the rest of the book be added up.
        if (origin.book && length > 0 && files.drop(file + 1).all { it.duration > 0 }) {
            val left = (length - position).coerceAtLeast(0) + files.drop(file + 1).sumOf { it.duration }
            Box(Modifier.fillMaxWidth().padding(top = 6.dp), contentAlignment = Alignment.Center) {
                Words(
                    if (speed == 1f) stringResource(Res.string.spottyfly_spoken_left, span(left))
                    else stringResource(
                        Res.string.spottyfly_spoken_left_at, span(left), span((left / speed).toLong()), speedLabel(speed),
                    ),
                    12, color = colors.accent, lines = 2,
                )
            }
        }
    }

    Row(
        Modifier.fillMaxWidth().playerGlass(RoundedCornerShape(44.dp), colors.raised).padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RoundButton(
            SpottyFlyIcons.Previous, stringResource(Res.string.player_previous_content_description),
            enabled = !isJamGuest,
        ) {
            val before = parts.getOrNull(at - 1)
            if (position - from > 3_000 || before == null) go(part.file, from) else go(before.file, before.startMs)
        }
        SkipButton(
            SpottyFlyIcons.SkipBack, listening.backSeconds,
            stringResource(Res.string.spottyfly_spoken_back, listening.backSeconds), !isJamGuest,
        ) { step(-listening.backSeconds * 1000L) }
        val showPause = state.isPlaying || state.isBuffering
        RoundButton(
            if (showPause) SpottyFlyIcons.Pause else SpottyFlyIcons.Play,
            stringResource(if (showPause) Res.string.player_pause_content_description else Res.string.player_play_content_description),
            size = 68.dp, iconSize = 32.dp, background = colors.accent, tint = colors.background,
            onClick = onPlayPause,
        )
        SkipButton(
            SpottyFlyIcons.SkipForward, listening.forwardSeconds,
            stringResource(Res.string.spottyfly_spoken_forward, listening.forwardSeconds), !isJamGuest,
        ) { step(listening.forwardSeconds * 1000L) }
        RoundButton(
            SpottyFlyIcons.Next, stringResource(Res.string.player_next_content_description),
            enabled = !isJamGuest && at < parts.lastIndex,
        ) { parts.getOrNull(at + 1)?.let { go(it.file, it.startMs) } }
    }

    // The speakers button sits here too, so that the whole player fits on the screen: on the left, as it is
    // on the music and radio players.
    Row(
        Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) { SpottyFlyDevicesButton() }
        // A speaker plays at its own pace.
        if (remote == null) GlassChip(null, speedLabel(speed), speed != 1f) { sheet = SpokenSheet.Speed }
        val sleeping = optionsState.sleepTimerRemainingMs
        GlassChip(
            SpottyFlyIcons.Snooze,
            sleeping?.let { formatPlayerTime(it.milliseconds) }.orEmpty(),
            sleeping != null || optionsState.sleepAtEndOfSong,
            stringResource(Res.string.spottyfly_spoken_sleep),
        ) { sheet = SpokenSheet.Sleep }
        GlassChip(
            SpottyFlyIcons.Queue,
            stringResource(if (origin.book) Res.string.spottyfly_spoken_chapters else Res.string.spottyfly_spoken_episodes),
            false,
        ) { sheet = SpokenSheet.Chapters }
    }

    fun close() {
        sheet = null
    }
    when (sheet) {
        SpokenSheet.Chapters -> SpottyFlySheet(
            stringResource(if (origin.book) Res.string.spottyfly_spoken_chapters else Res.string.spottyfly_spoken_episodes),
            ::close,
        ) {
            val here = remember { BringIntoViewRequester() }
            LaunchedEffect(Unit) { here.bringIntoView() }
            parts.forEachIndexed { index, one ->
                val end = one.endMs.takeIf { it > one.startMs } ?: files.getOrNull(one.file)?.duration ?: 0
                val playing = index == at
                val place = saved.places.firstOrNull { it.url == broadcast.address(files[one.file].url) }
                // A podcast's episodes are heard in any order; a book's chapters before this one are behind you.
                val heard = if (origin.book) index < at else place?.finished == true
                val detail = when {
                    playing -> stringResource(Res.string.spottyfly_spoken_remaining, formatPlayerTime((end - position).coerceAtLeast(0).milliseconds))
                    end > one.startMs -> (if (heard) "✓ " else "") + formatPlayerTime((end - one.startMs).milliseconds)
                    else -> if (heard) "✓" else ""
                }
                SheetRow(
                    one.title, detail, playing,
                    if (playing) Modifier.bringIntoViewRequester(here) else Modifier,
                ) { go(one.file, one.startMs); close() }
            }
        }

        SpokenSheet.Speed -> SpottyFlySheet(stringResource(Res.string.spottyfly_spoken_speed), ::close) {
            fun set(value: Float) {
                val rounded = ((value * 20).roundToInt() / 20f).coerceIn(0.5f, 3f)
                broadcast.listening {
                    it.copy(speeds = if (rounded == 1f) it.speeds - origin.id else it.speeds + (origin.id to rounded))
                }
            }
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Words(speedLabel(speed), 34, weight = FontWeight.Bold)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlassChip(null, "−", false, stringResource(Res.string.spottyfly_spoken_slower)) { set(speed - 0.05f) }
                var sliding by remember { mutableStateOf<Float?>(null) }
                SpottyFlySeekBar(
                    value = sliding ?: ((speed - 0.5f) / 2.5f),
                    bufferedProgress = 0f,
                    isBuffering = false,
                    onValueChange = { sliding = it },
                    onValueChangeFinished = { sliding?.let { set(0.5f + it * 2.5f) }; sliding = null },
                    enabled = true,
                    label = stringResource(Res.string.spottyfly_spoken_speed),
                    modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                )
                GlassChip(null, "+", false, stringResource(Res.string.spottyfly_spoken_faster)) { set(speed + 0.05f) }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.SpaceBetween) {
                SPEEDS.forEach { choice -> FilterChip(speedLabel(choice), choice == speed) { set(choice) } }
            }
            Words(stringResource(Res.string.spottyfly_spoken_speed_note), 12, color = colors.muted, lines = 3)
        }

        SpokenSheet.Sleep -> SpottyFlySheet(stringResource(Res.string.player_sleep_timer), ::close) {
            SleepTimerWheel(optionsState.sleepTimerMinutes, options::updateSleepTimerMinutes)
            Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                FilterChip(stringResource(Res.string.spottyfly_spoken_sleep_start), true) { options.startSleepTimer(); close() }
            }
            SheetRow(
                stringResource(if (origin.book) Res.string.spottyfly_spoken_sleep_chapter else Res.string.spottyfly_spoken_sleep_episode),
                if (to > position) formatPlayerTime((to - position).milliseconds) else "",
                optionsState.sleepAtEndOfSong,
            ) { options.sleepAtEndOfSong(to.takeIf { it > from }); close() }
            if (optionsState.sleepTimerRemainingMs != null) {
                SheetRow(
                    stringResource(Res.string.spottyfly_spoken_sleep_cancel),
                    formatPlayerTime((optionsState.sleepTimerRemainingMs ?: 0).milliseconds), false,
                ) { options.cancelSleepTimer(); close() }
            }
            SwitchRow(stringResource(Res.string.spottyfly_spoken_fade), listening.fade) { on -> broadcast.listening { it.copy(fade = on) } }
        }

        SpokenSheet.Listening -> SpottyFlySheet(stringResource(Res.string.spottyfly_spoken_listening), ::close) {
            SwitchRow(stringResource(Res.string.spottyfly_spoken_rewind), listening.rewind) { on -> broadcast.listening { it.copy(rewind = on) } }
            Words(stringResource(Res.string.spottyfly_spoken_rewind_note), 12, color = colors.muted, lines = 3)
            // Each tap moves on to the next length.
            fun next(seconds: Int) = SKIPS[(SKIPS.indexOf(seconds) + 1) % SKIPS.size]
            SheetRow(
                stringResource(Res.string.spottyfly_spoken_skip_back),
                stringResource(Res.string.spottyfly_spoken_seconds, listening.backSeconds), false,
            ) { broadcast.listening { it.copy(backSeconds = next(it.backSeconds)) } }
            SheetRow(
                stringResource(Res.string.spottyfly_spoken_skip_forward),
                stringResource(Res.string.spottyfly_spoken_seconds, listening.forwardSeconds), false,
            ) { broadcast.listening { it.copy(forwardSeconds = next(it.forwardSeconds)) } }
            SheetRow(stringResource(Res.string.spottyfly_spoken_mark_finished), "", false) {
                scope.launch { player.pause() }
                val last = if (origin.book) files.last() else files[file]
                broadcast.finished(last.url, last.name, last.duration.takeIf { it > 0 } ?: length)
                close()
            }
            SheetRow(stringResource(Res.string.spottyfly_spoken_start_again), "", false) {
                if (origin.book) {
                    broadcast.startOver(origin.urls)
                    go(0, 0)
                } else {
                    broadcast.startOver(listOf(files[file].url))
                    seek(0)
                }
                close()
            }
            SheetRow(stringResource(Res.string.spottyfly_spoken_equalizer), "", false) { close(); onEqualizer() }
        }

        null -> Unit
    }
}

@Composable
private fun SkipButton(icon: ImageVector, seconds: Int, description: String, enabled: Boolean, onClick: () -> Unit) {
    Box(contentAlignment = Alignment.Center) {
        RoundButton(icon, description, size = 56.dp, iconSize = 40.dp, enabled = enabled, onClick = onClick)
        Words("$seconds", 10, Modifier.padding(top = 4.dp), weight = FontWeight.Bold)
    }
}

@Composable
private fun GlassChip(icon: ImageVector?, label: String, lit: Boolean, description: String? = null, onClick: () -> Unit) {
    val colors = MillenniumTheme.colors
    val shape = RoundedCornerShape(50)
    val tint = if (lit) colors.accent else colors.text
    Row(
        Modifier.playerGlass(shape, colors.raised).clip(shape)
            .clickable(onClickLabel = description, onClick = onClick).heightIn(min = 42.dp).padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // A chip that is only its icon says what it is to a screen reader.
        if (icon != null) AppIcon(icon, description.takeIf { label.isEmpty() }, Modifier.size(if (label.isEmpty()) 22.dp else 18.dp), tint = tint)
        if (label.isNotEmpty()) Words(label, 13, weight = FontWeight.Bold, color = tint)
    }
}

@Composable
private fun SheetRow(name: String, detail: String, lit: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = MillenniumTheme.colors
    Row(
        modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Words(name, 15, Modifier.weight(1f).padding(end = 12.dp), weight = FontWeight.Medium, color = if (lit) colors.accent else colors.text)
        Words(detail, 13, color = if (lit) colors.accent else colors.muted)
    }
}

@Composable
private fun SwitchRow(name: String, on: Boolean, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { change(!on) }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Words(name, 15, Modifier.weight(1f).padding(end = 12.dp), weight = FontWeight.Medium, lines = 2)
        // The switch draws its track above the middle of its own box.
        Box(Modifier.offset(y = 8.dp)) { MillenniumSwitch(checked = on, onCheckedChange = change) }
    }
}
