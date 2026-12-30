/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.spotube.millennium.composables.MillenniumTextField
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.ui.component.TrackSortOption
import spotube.composeapp.generated.resources.*

/** What the list under a page's buttons offers them: its search, its order and its songs. */
internal class SpottyFlyListTools(
    /** As the list shows them: searched and sorted. */
    val songs: List<MetadataTrack>,
    val sort: TrackSortOption,
    val onSort: (TrackSortOption) -> Unit,
    val finding: Boolean,
    val onFind: () -> Unit,
    val onPlayNext: (List<MetadataTrack>) -> Unit,
    val onAddToPlaylist: (List<MetadataTrack>) -> Unit,
    val onDownload: (List<MetadataTrack>) -> Unit,
    val onAddToJam: ((List<MetadataTrack>) -> Unit)?,
)

internal val LocalSpottyFlyListTools = compositionLocalOf<SpottyFlyListTools?> { null }

/**
 * The one row of buttons under a playlist's or album's name: what can be done with it on the
 * left, ending in the only menu, and playing it on the right.
 */
@Composable
internal fun SpottyFlyListRow(
    finding: Boolean,
    onFind: (() -> Unit)?,
    onMore: () -> Unit,
    playing: Boolean,
    onShuffle: (() -> Unit)?,
    onPlay: (() -> Unit)?,
    first: @Composable RowScope.() -> Unit,
) {
    val colors = MillenniumTheme.colors
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        first()
        if (onFind != null) RoundButton(
            SpottyFlyIcons.Find, stringResource(Res.string.spottyfly_find),
            tint = if (finding) colors.accent else colors.muted, onClick = onFind,
        )
        RoundButton(SpottyFlyIcons.More, stringResource(Res.string.track_list_bulk_actions), tint = colors.muted, onClick = onMore)
        Spacer(Modifier.weight(1f))
        if (onShuffle != null) RoundButton(
            SpottyFlyIcons.Shuffle, stringResource(Res.string.spottyfly_shuffle), tint = colors.muted, onClick = onShuffle,
        )
        if (onPlay != null) {
            Spacer(Modifier.width(8.dp))
            RoundButton(
                if (playing) SpottyFlyIcons.Pause else SpottyFlyIcons.Play,
                stringResource(if (playing) Res.string.player_pause_content_description else Res.string.player_play_content_description),
                size = 56.dp,
                background = colors.accent,
                tint = colors.background,
                onClick = onPlay,
            )
        }
    }
}

/** The search box for a list's songs, open and ready to type in. */
@Composable
internal fun SpottyFlyFindRow(state: TextFieldState, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    // Only when it is first opened, not each time it scrolls back into view.
    LaunchedEffect(Unit) { if (state.text.isEmpty()) focus.requestFocus() }
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        ClearableField(state, Modifier.weight(1f)) { field ->
            MillenniumTextField(
                state = state,
                placeholder = stringResource(Res.string.track_list_filter_placeholder),
                modifier = field.focusRequester(focus),
                contentPadding = ClearableFieldPadding,
            )
        }
        RoundButton(SpottyFlyIcons.Close, stringResource(Res.string.spottyfly_close), tint = MillenniumTheme.colors.muted, onClick = onClose)
    }
}

/**
 * Brings the search box to the top as it opens, or the keyboard would cover what it finds. The list
 * needs [SpottyFlyFindSpace] at its end so that there is room to stay there.
 */
@Composable
internal fun SpottyFlyFindScroll(
    list: LazyListState,
    item: Int,
    finding: Boolean,
    state: TextFieldState,
    /** Whether the page's top bar lies over the list, and must be left clear of. */
    underBar: Boolean,
) {
    val density = LocalDensity.current
    val above = if (!underBar) 0 else WindowInsets.statusBars.getTop(density) + with(density) { 64.dp.roundToPx() }
    LaunchedEffect(finding) {
        if (finding && state.text.isEmpty()) list.animateScrollToItem(item, -above)
    }
}

/** Room under a list being searched, however little is found. */
internal fun LazyListScope.SpottyFlyFindSpace(finding: Boolean) {
    if (finding) item { Spacer(Modifier.fillParentMaxHeight(0.8f)) }
}

/** The order to show a list's songs in. */
@Composable
internal fun SpottyFlySortSheet(current: TrackSortOption, onSort: (TrackSortOption) -> Unit, onClose: () -> Unit) {
    SpottyFlySheet(stringResource(Res.string.track_list_sort), onClose) {
        TrackSortOption.entries.forEach { option ->
            DeviceRow(stringResource(option.label), null, selected = option == current) {
                onSort(option)
                onClose()
            }
        }
    }
}
