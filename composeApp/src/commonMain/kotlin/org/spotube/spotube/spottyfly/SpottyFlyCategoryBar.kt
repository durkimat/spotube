/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.spotube.millennium.theme.MillenniumTheme
import spotube.composeapp.generated.resources.*
import kotlin.math.roundToInt

/** The height of the bar when closed. */
internal val CategoryBarHeight = 56.dp
private val BarShape = RoundedCornerShape(28.dp)

/**
 * The Home categories in a capsule of glass like the bottom bar. Pulling it down opens it into a panel
 * with every category at once; [behind] is the page the glass shows.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SpottyFlyCategoryBar(
    categories: List<Pair<String, String>>,
    selected: String?,
    onSelect: (String) -> Unit,
    behind: HazeState,
    modifier: Modifier = Modifier,
    leading: @Composable () -> Unit,
) {
    val colors = MillenniumTheme.colors
    val scope = rememberCoroutineScope()
    // 0 is closed, 1 open; in between while a finger has hold of it.
    val openness = remember { Animatable(0f) }
    var opening by remember { mutableStateOf(0) }
    val open by remember { derivedStateOf { openness.value > 0f } }
    fun settle(to: Float) = scope.launch { openness.animateTo(to) }
    val drag = rememberDraggableState { delta ->
        if (opening > 0) scope.launch { openness.snapTo((openness.value + delta / opening).coerceIn(0f, 1f)) }
    }
    val dragging = Modifier.draggable(
        drag, Orientation.Vertical, enabled = categories.isNotEmpty(),
        onDragStopped = { speed ->
            settle(if (speed > 400f || (speed > -400f && openness.value > 0.4f)) 1f else 0f)
        },
    )
    // The one chosen from the panel is in view in the closed bar too.
    val row = rememberLazyListState()
    LaunchedEffect(selected, categories.size) {
        val at = categories.indexOfFirst { it.first == selected }
        if (at >= 0 && row.layoutInfo.visibleItemsInfo.none { it.index == at }) row.animateScrollToItem(at)
    }
    val back = rememberNavigationEventState(NavigationEventInfo.None)
    NavigationBackHandler(state = back, isBackEnabled = open, onBackCompleted = { settle(0f) })

    val glass = glassOn(GlassArea.TopBar)
    BoxWithConstraints(modifier.fillMaxSize()) {
        val limit = maxHeight * 0.7f
        // A touch outside the open panel closes it.
        if (open) Box(
            Modifier.fillMaxSize().graphicsLayer { alpha = openness.value }.background(Color.Black.copy(alpha = 0.45f))
                .clickable(remember { MutableInteractionSource() }, indication = null) { settle(0f) }
        )
        Box(
            Modifier.statusBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp).fillMaxWidth()
                .then(
                    if (glass) Modifier.calmGlass(BarShape, colors.raised, behind, panel = open)
                    else Modifier.background(colors.raised, BarShape)
                )
                .clip(BarShape)
                // Touches on the bar aren't for the page under it.
                .clickable(remember { MutableInteractionSource() }, indication = null) {}
                .then(dragging),
        ) {
            Column {
                Box(Modifier.fillMaxWidth().height(CategoryBarHeight), contentAlignment = Alignment.CenterStart) {
                    Row(Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        leading()
                        LazyRow(
                            state = row,
                            modifier = Modifier.weight(1f).graphicsLayer { alpha = 1f - openness.value },
                            userScrollEnabled = !open,
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(categories, key = { it.first }) { (id, name) ->
                                CategoryChip(name, id == selected, enabled = !open) { onSelect(id) }
                            }
                        }
                        if (categories.isNotEmpty()) {
                            val description = stringResource(Res.string.spottyfly_all_categories)
                            Box(
                                Modifier.size(36.dp).clip(CircleShape)
                                    .clickable(role = Role.Button, onClickLabel = description) { settle(if (openness.targetValue > 0.5f) 0f else 1f) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Image(
                                    SpottyFlyIcons.Down, description,
                                    Modifier.size(20.dp).graphicsLayer { rotationZ = 180f * openness.value },
                                    colorFilter = ColorFilter.tint(colors.text),
                                )
                            }
                        }
                    }
                }
                // Laid out at its full height and then shown only as far as it has been pulled.
                Box(
                    Modifier.fillMaxWidth().clipToBounds().layout { measurable, constraints ->
                        val most = (limit - CategoryBarHeight).roundToPx()
                        val placed = measurable.measure(constraints.copy(minHeight = 0, maxHeight = most))
                        opening = placed.height
                        layout(placed.width, (placed.height * openness.value).roundToInt()) { placed.place(0, 0) }
                    }.graphicsLayer { alpha = openness.value }
                ) {
                    if (open) Column {
                        FlowRow(
                            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                                .padding(horizontal = 14.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            categories.forEach { (id, name) ->
                                CategoryChip(name, id == selected) {
                                    onSelect(id)
                                    settle(0f)
                                }
                            }
                        }
                        // To push it shut by.
                        Box(Modifier.fillMaxWidth().height(28.dp), contentAlignment = Alignment.Center) {
                            Box(Modifier.width(36.dp).height(4.dp).background(colors.muted, CircleShape))
                        }
                    }
                }
            }
        }
    }
}

/** Like the other chips, but letting the glass through when not chosen. */
@Composable
private fun CategoryChip(label: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = MillenniumTheme.colors
    Box(
        Modifier.clip(CircleShape).background(if (selected) colors.accent else colors.text.copy(alpha = 0.10f))
            .clickable(enabled = enabled, role = Role.Tab, onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Words(label, 13, weight = FontWeight.Medium, color = if (selected) colors.background else colors.text)
    }
}
