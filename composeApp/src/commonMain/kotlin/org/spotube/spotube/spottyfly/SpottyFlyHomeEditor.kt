/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import compose.icons.FeatherIcons
import compose.icons.feathericons.Check
import org.jetbrains.compose.resources.stringResource
import org.spotube.millennium.composables.MillenniumSwitch
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.spotube.modules.shell.LocalAppShellBottomInset
import spotube.composeapp.generated.resources.*

private val GAP = 12.dp
/** How near the top or bottom a dragged section starts the page scrolling, and the fastest it goes each second. */
private val EDGE = 96.dp
private val MOST_SPEED = 620.dp

/** Home itself, with every section under a bar that moves it and switches it on or off. */
@Composable
internal fun HomeEditor(
    sections: List<String>,
    layout: HomeLayout,
    title: @Composable (String) -> String,
    has: (String) -> Boolean,
    empty: @Composable (String) -> String,
    content: @Composable (String) -> Unit,
    below: @Composable (String) -> Unit,
    onShown: (String, Boolean) -> Unit,
    onArranged: (List<String>) -> Unit,
    onAdd: () -> Unit,
    onDone: () -> Unit,
    top: Dp,
) {
    val scroll: ScrollState = rememberScrollState()
    val density = LocalDensity.current
    var dragged by remember { mutableStateOf<String?>(null) }
    // The order while a section is in the air; saved when it is let go.
    var order by remember { mutableStateOf<List<String>?>(null) }
    var offset by remember { mutableStateOf(0f) }
    var finger by remember { mutableStateOf(0f) }
    var viewTop by remember { mutableStateOf(0f) }
    var viewBottom by remember { mutableStateOf(0f) }
    val heights = remember { mutableStateMapOf<String, Int>() }
    val current by rememberUpdatedState(sections)
    val arranged by rememberUpdatedState(onArranged)
    val gap = with(density) { GAP.toPx() }

    /** Changes places with a neighbour once the dragged one is more than half way past it. */
    fun settle() {
        var list = order ?: return
        val id = dragged ?: return
        while (true) {
            val from = list.indexOf(id)
            val to = if (offset > 0) from + 1 else from - 1
            val height = list.getOrNull(to)?.let { heights[it] } ?: break
            if (kotlin.math.abs(offset) <= (height + gap) / 2) break
            offset -= (height + gap) * (to - from)
            list = moved(list, from, to)
        }
        order = list
    }

    fun finish() {
        order?.let { arranged(it) }
        dragged = null
        order = null
        offset = 0f
    }

    LaunchedEffect(dragged) {
        if (dragged == null) return@LaunchedEffect
        val edge = with(density) { EDGE.toPx() }
        val most = with(density) { MOST_SPEED.toPx() }
        var last = withFrameNanos { it }
        while (dragged != null) {
            val now = withFrameNanos { it }
            // A slow frame mustn't turn into a jump.
            val seconds = ((now - last) / 1_000_000_000f).coerceAtMost(0.05f)
            last = now
            val speed = edgeScrollSpeed(finger, viewTop, viewBottom, edge, most)
            if (speed != 0f) {
                offset += scroll.scrollBy(speed * seconds)
                settle()
            }
        }
    }

    val bottom = LocalAppShellBottomInset.current
    val colors = MillenniumTheme.colors
    Column(
        Modifier.fillMaxSize().onGloballyPositioned {
            val bounds = it.boundsInWindow()
            viewTop = bounds.top
            viewBottom = bounds.bottom
        }.verticalScroll(scroll).padding(top = top + 4.dp, bottom = bottom + 16.dp),
        verticalArrangement = Arrangement.spacedBy(GAP),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Words(stringResource(Res.string.spottyfly_home_editing), 22, Modifier.weight(1f), FontWeight.ExtraBold)
            SpottyFlyAction(stringResource(Res.string.spottyfly_home_done), FeatherIcons.Check, onClick = onDone)
        }
        Words(
            stringResource(Res.string.spottyfly_home_edit_hint), 13, Modifier.padding(horizontal = 16.dp),
            color = colors.muted, lines = 3,
        )
        SpottyFlyAction(
            stringResource(Res.string.spottyfly_home_add_category), SpottyFlyIcons.Add, Modifier.padding(horizontal = 16.dp),
            onClick = onAdd,
        )
        (order ?: sections).forEach { section ->
            key(section) {
                val name = title(section)
                val shown = section !in layout.hidden
                var handle by remember { mutableStateOf<LayoutCoordinates?>(null) }
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp)
                        .onSizeChanged { heights[section] = it.height }
                        .zIndex(if (dragged == section) 1f else 0f)
                        .graphicsLayer {
                            translationY = if (dragged == section) offset else 0f
                            shadowElevation = if (dragged == section) 12.dp.toPx() else 0f
                        }
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.background)
                        .outline(if (shown) colors.raised else colors.muted, dashed = !shown),
                ) {
                    Row(
                        Modifier.fillMaxWidth().background(colors.raised).padding(end = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val drag = stringResource(Res.string.spottyfly_home_drag, name)
                        Box(
                            Modifier.width(48.dp).height(52.dp)
                                .semantics { contentDescription = drag }
                                .onGloballyPositioned { handle = it }
                                .pointerInput(section) {
                                    detectDragGestures(
                                        onDragStart = { at ->
                                            finger = (handle?.positionInWindow()?.y ?: 0f) + at.y
                                            offset = 0f
                                            order = current
                                            dragged = section
                                        },
                                        onDragEnd = { finish() },
                                        onDragCancel = { finish() },
                                    ) { change, amount ->
                                        change.consume()
                                        offset += amount.y
                                        finger += amount.y
                                        settle()
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) { Words("≡", 26, color = colors.muted) }
                        Words(name, 15, Modifier.weight(1f), FontWeight.ExtraBold)
                        Words(
                            stringResource(if (shown) Res.string.spottyfly_home_shown else Res.string.spottyfly_home_hidden),
                            12, color = colors.muted,
                        )
                        // The switch draws itself high in its own space.
                        Box(Modifier.offset(y = 8.dp)) {
                            MillenniumSwitch(checked = shown, onCheckedChange = { onShown(section, it) }, contentSpacing = 0.dp)
                        }
                    }
                    if (has(section)) {
                        // To be seen, not used: a tap here does nothing.
                        Box(Modifier.alpha(if (shown) 1f else 0.35f)) {
                            Box(Modifier.padding(vertical = 10.dp)) { content(section) }
                            Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures(onLongPress = {}, onTap = {}) })
                        }
                        below(section)
                    } else {
                        Words(
                            empty(section), 13, Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                            color = colors.muted, lines = 3,
                        )
                        below(section)
                    }
                }
            }
        }
    }
}

private fun Modifier.outline(colour: androidx.compose.ui.graphics.Color, dashed: Boolean) = drawWithContent {
    drawContent()
    val width = 1.5.dp.toPx()
    drawRoundRect(
        colour,
        topLeft = androidx.compose.ui.geometry.Offset(width / 2, width / 2),
        size = androidx.compose.ui.geometry.Size(size.width - width, size.height - width),
        cornerRadius = CornerRadius(14.dp.toPx()),
        style = Stroke(width, pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx())) else null),
    )
}
