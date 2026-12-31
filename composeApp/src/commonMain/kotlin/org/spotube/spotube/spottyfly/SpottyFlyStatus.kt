/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.spotube.core.audioplayer.QueueEntry
import org.spotube.spotube.core.audioplayer.recovery.PlaybackRecoveryService
import org.spotube.spotube.core.audioplayer.recovery.PlaybackRecoveryState
import org.spotube.spotube.core.server.spottyFlyOnlyItself
import org.spotube.spotube.modules.downloads.DownloadedTracks
import org.spotube.spotube.modules.plugin.PluginManager
import org.spotube.spotube.modules.plugin.PluginManagerStates
import org.spotube.spotube.modules.shell.PlayerUiState
import org.spotube.millennium.composables.MillenniumModalBottomSheet
import com.composeunstyled.SheetDetent
import com.composeunstyled.rememberModalBottomSheetState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.SolidColor
import spotube.composeapp.generated.resources.*

/**
 * The app's own panel, sliding up from the foot of the screen. It is the same sheet as the menus and the
 * queue, so it is swiped down to close like them; a tap outside and Back close it too.
 */
@Composable
internal fun SpottyFlySheet(
    title: String,
    onDismiss: () -> Unit,
    /** For a sheet that is typed into: at the top, where the keyboard doesn't cover it. */
    typing: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (typing) {
        TypingSheet(title, onDismiss, content)
        return
    }
    val sheetState = rememberModalBottomSheetState(
        initialDetent = SheetDetent.Hidden,
        detents = listOf(SheetDetent.Hidden, SheetDetent.FullyExpanded),
    )
    var wasExpanded by remember { mutableStateOf(false) }
    val dismiss by rememberUpdatedState(onDismiss)
    LaunchedEffect(Unit) { sheetState.targetDetent = SheetDetent.FullyExpanded }
    LaunchedEffect(sheetState.currentDetent) {
        if (sheetState.currentDetent != SheetDetent.Hidden) wasExpanded = true
        else if (wasExpanded) dismiss()
    }
    val glass = spottyFlySheetGlass()
    MillenniumModalBottomSheet(
        state = sheetState,
        modifier = Modifier.statusBarsPadding().then(glass ?: Modifier),
        background = if (glass != null) SolidColor(Color.Transparent) else null,
        borderColor = if (glass != null) Color.Transparent else null,
        // Only room for the handle: the body brings its own margins.
        contentPadding = PaddingValues(top = 10.dp),
    ) {
        SheetBody(title, Modifier.fillMaxWidth().navigationBarsPadding(), 560, content)
    }
}

@Composable
private fun TypingSheet(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val colors = MillenniumTheme.colors
    val shape = RoundedCornerShape(16.dp)
    val glass = spottyFlySheetGlass(shape)
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
            contentAlignment = Alignment.TopCenter,
        ) {
            SheetBody(
                title,
                Modifier.statusBarsPadding().padding(12.dp).fillMaxWidth().clip(shape).then(glass ?: Modifier.background(colors.raised, shape))
                    .clickable(remember { MutableInteractionSource() }, indication = null) {}
                    .navigationBarsPadding(),
                420,
                content,
            )
        }
    }
}

@Composable
private fun SheetBody(title: String, modifier: Modifier, tallest: Int, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.heightIn(max = tallest.dp).verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        Words(title, 18, Modifier.padding(bottom = 8.dp), weight = FontWeight.Bold)
        content()
    }
}

@Composable
internal fun SpottyFlySpinner(modifier: Modifier = Modifier) {
    val turn by rememberInfiniteTransition().animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)))
    val colour = MillenniumTheme.colors.accent
    Canvas(modifier.size(22.dp)) {
        drawArc(colour, turn, 270f, false, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
    }
}

/** What to say under the song while it isn't simply playing. */
internal data class SpottyFlyStatus(val text: String, val busy: Boolean = false, val failed: Boolean = false)

@Composable
internal fun spottyFlyStatus(state: PlayerUiState): SpottyFlyStatus? {
    val recovery: PlaybackRecoveryService = koinInject()
    val sources: SpottyFlySources = koinInject()
    val recovering by recovery.state.collectAsState()
    val skipped by recovery.skipped.collectAsState()
    val tried by sources.tried.collectAsState()
    val trackId = (state.currentQueueEntry as? QueueEntry.StreamingTrack)?.track?.id
    val asking = tried[trackId]?.lastOrNull { it.outcome == SpottyFlyOutcome.Asking }
    // HolyArrs is asked about every song and quickly says no, so whoever comes after it isn't second best.
    val first = tried[trackId]?.firstOrNull { it.pluginId != HOLYARRS_ID || it.outcome == SpottyFlyOutcome.Asking }
    val backup = asking?.takeIf { first?.pluginId != it.pluginId }
    // A downloaded song plays from its file, so there is nothing to find. Noted with the song it
    // was asked about, so that the last song's answer is never taken for this one's.
    val files: DownloadedTracks = koinInject()
    val track = (state.currentQueueEntry as? QueueEntry.StreamingTrack)?.track
    val checked by produceState<Pair<String, Boolean>?>(null, trackId) {
        value = track?.let { it.id to (files.find(it.id, it) != null) }
    }
    val streamed = checked?.let { it.first == trackId && !it.second } == true
    return when {
        skipped != null -> SpottyFlyStatus(stringResource(Res.string.spottyfly_status_skipped, skipped.orEmpty()))
        recovering is PlaybackRecoveryState.WaitingForNetwork ->
            SpottyFlyStatus(stringResource(Res.string.spottyfly_status_offline), busy = true)
        recovering is PlaybackRecoveryState.Failed ->
            SpottyFlyStatus(stringResource(Res.string.spottyfly_status_failed), failed = true)
        recovering is PlaybackRecoveryState.Retrying ->
            SpottyFlyStatus(stringResource(Res.string.spottyfly_status_again), busy = true)
        state.isBuffering && state.position.inWholeSeconds == 0L && streamed -> SpottyFlyStatus(
            if (backup != null) stringResource(Res.string.spottyfly_status_trying, sourceName(backup.pluginId))
            else stringResource(Res.string.spottyfly_status_finding),
            busy = true,
        )
        else -> null
    }
}

@Composable
internal fun sourceName(pluginId: String): String {
    if (pluginId == HOLYARRS_ID) return HOLYARRS_NAME
    val plugins: PluginManager = koinInject()
    val state by plugins.state.collectAsState()
    return (state as? PluginManagerStates.Data)?.plugins?.firstOrNull { it.id == pluginId }?.name
        ?: stringResource(Res.string.spottyfly_status_backup)
}

/** The status in place of the artist. A failure opens what was tried. */
@Composable
internal fun SpottyFlyStatusLine(status: SpottyFlyStatus, state: PlayerUiState, size: Int, modifier: Modifier = Modifier) {
    var why by remember { mutableStateOf(false) }
    Words(
        status.text, size,
        modifier.clickable(enabled = status.failed) { why = true },
        color = if (status.failed) MillenniumTheme.colors.accent else MillenniumTheme.colors.muted,
        weight = FontWeight.Bold,
    )
    if (why) SpottyFlyWhy(state) { why = false }
}

@Composable
private fun SpottyFlyWhy(state: PlayerUiState, close: () -> Unit) {
    val recovery: PlaybackRecoveryService = koinInject()
    val sources: SpottyFlySources = koinInject()
    val tried by sources.tried.collectAsState()
    val trackId = (state.currentQueueEntry as? QueueEntry.StreamingTrack)?.track?.id
    SpottyFlySheet(stringResource(Res.string.spottyfly_why_title, state.title), close) {
        val list = tried[trackId].orEmpty()
        val track = (state.currentQueueEntry as? QueueEntry.StreamingTrack)?.track
        if (track != null && spottyFlyOnlyItself(track)) {
            Words(stringResource(Res.string.spottyfly_why_station), 14, lines = 5)
        }
        if (list.isEmpty()) Words(stringResource(Res.string.spottyfly_why_unknown), 14, lines = 4)
        list.forEach { one ->
            val outcome = when (one.outcome) {
                SpottyFlyOutcome.Asking, SpottyFlyOutcome.Slow -> Res.string.spottyfly_why_slow
                SpottyFlyOutcome.Found -> Res.string.spottyfly_why_refused
                SpottyFlyOutcome.Nothing -> Res.string.spottyfly_why_nothing
                SpottyFlyOutcome.Failed -> Res.string.spottyfly_why_error
            }
            Words("${sourceName(one.pluginId)}: ${stringResource(outcome)}", 14, Modifier.padding(vertical = 6.dp), lines = 3)
        }
        DeviceRow(stringResource(Res.string.spottyfly_why_retry), null) {
            recovery.retryNow()
            close()
        }
    }
}
