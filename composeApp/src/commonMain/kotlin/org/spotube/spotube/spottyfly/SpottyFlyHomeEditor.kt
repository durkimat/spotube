/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import compose.icons.FeatherIcons
import compose.icons.feathericons.Check
import compose.icons.feathericons.Trash2
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.spotube.millennium.composables.MillenniumSwitch
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.spotube.core.ui.theming.AppIcon
import org.spotube.spotube.modules.shell.LocalAppShellBottomInset
import spotube.composeapp.generated.resources.*

private val GAP = 12.dp
/** How near the top or bottom a dragged section starts the page scrolling, and the fastest it goes each second. */
private val EDGE = 96.dp
private val MOST_SPEED = 620.dp

/** A row from a service as Edit Home lists it. */
internal data class EditedRow(val key: String, val source: String, val name: String, val usual: String, val on: Boolean)

/** Home itself, with every section under a bar that moves it and switches it on or off. */
@Composable
internal fun HomeEditor(
    sections: List<String>,
    layout: HomeLayout,
    title: @Composable (String) -> String,
    has: (String) -> Boolean,
    empty: @Composable (String) -> String,
    content: @Composable (String) -> Unit,
    /** The services' rows that feed a section, or null for one that takes none. */
    rows: (String) -> List<EditedRow>?,
    marks: (String) -> List<String>,
    onTick: (EditedRow, Boolean) -> Unit,
    onMove: (EditedRow, String) -> Unit,
    onRemove: (String) -> Unit,
    onNewSection: () -> Unit,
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

    // A row being carried to another section, and where each section is on the screen.
    var carried by remember { mutableStateOf<EditedRow?>(null) }
    var carriedFrom by remember { mutableStateOf("") }
    val bounds = remember { mutableStateMapOf<String, ClosedFloatingPointRange<Float>>() }
    var open by remember { mutableStateOf(emptySet<String>()) }
    val move by rememberUpdatedState(onMove)

    fun target(): String? = if (carried == null) null else current.firstOrNull {
        it != carriedFrom && takesRows(it) && bounds[it]?.contains(finger) == true
    }

    fun drop(keep: Boolean) {
        val row = carried
        val to = target()
        if (keep && row != null && to != null) move(row, to)
        carried = null
    }

    LaunchedEffect(dragged, carried) {
        if (dragged == null && carried == null) return@LaunchedEffect
        val edge = with(density) { EDGE.toPx() }
        val most = with(density) { MOST_SPEED.toPx() }
        var last = withFrameNanos { it }
        while (dragged != null || carried != null) {
            val now = withFrameNanos { it }
            // A slow frame mustn't turn into a jump.
            val seconds = ((now - last) / 1_000_000_000f).coerceAtMost(0.05f)
            last = now
            val speed = edgeScrollSpeed(finger, viewTop, viewBottom, edge, most)
            if (speed != 0f) {
                val scrolled = scroll.scrollBy(speed * seconds)
                if (dragged != null) {
                    offset += scrolled
                    settle()
                }
            }
        }
    }

    val bottom = LocalAppShellBottomInset.current
    val colors = MillenniumTheme.colors
    Box(
        Modifier.fillMaxSize().onGloballyPositioned {
            val view = it.boundsInWindow()
            viewTop = view.top
            viewBottom = view.bottom
        }
    ) {
    Column(
        Modifier.fillMaxSize().verticalScroll(scroll).padding(top = top + 4.dp, bottom = bottom + 16.dp),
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
        val over = target()
        (order ?: sections).forEach { section ->
            key(section) {
                val name = title(section)
                val shown = shows(layout, section)
                val feeding = rows(section)
                val opened = section in open
                var handle by remember { mutableStateOf<LayoutCoordinates?>(null) }
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp)
                        .onSizeChanged { heights[section] = it.height }
                        .onGloballyPositioned {
                            val at = it.positionInWindow().y
                            bounds[section] = at..(at + it.size.height)
                        }
                        .zIndex(if (dragged == section) 1f else 0f)
                        .graphicsLayer {
                            translationY = if (dragged == section) offset else 0f
                            shadowElevation = if (dragged == section) 12.dp.toPx() else 0f
                        }
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.background)
                        .outline(
                            when {
                                over == section -> colors.accent
                                shown -> colors.raised
                                else -> colors.muted
                            },
                            dashed = !shown && over != section,
                            width = if (over == section) 3.dp else 1.5.dp,
                        ),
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
                        marks(section).forEach { SpottyFlySourceBadge(it, size = 16.dp) }
                        if (!shown) Words(stringResource(Res.string.spottyfly_home_hidden), 12, color = colors.muted)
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
                    } else {
                        Words(
                            empty(section), 13, Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                            color = colors.muted, lines = 3,
                        )
                    }
                    if (!feeding.isNullOrEmpty()) {
                        Row(
                            Modifier.fillMaxWidth().clickable { open = if (opened) open - section else open + section }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Words(
                                pluralStringResource(Res.plurals.spottyfly_home_rows_feed, feeding.size, feeding.size), 12,
                                Modifier.weight(1f), color = colors.muted,
                            )
                            Words(
                                stringResource(if (opened) Res.string.spottyfly_home_close else Res.string.spottyfly_home_change),
                                13, color = colors.accent, weight = FontWeight.Bold,
                            )
                        }
                        if (opened) feeding.forEach { row ->
                            key(row.key) {
                                var grip by remember { mutableStateOf<LayoutCoordinates?>(null) }
                                val latest by rememberUpdatedState(row)
                                val moving = stringResource(Res.string.spottyfly_home_drag, row.name)
                                Row(
                                    Modifier.fillMaxWidth().alpha(if (carried?.key == row.key) 0.35f else 1f)
                                        .padding(end = 16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        Modifier.width(48.dp).height(48.dp)
                                            .semantics { contentDescription = moving }
                                            .onGloballyPositioned { grip = it }
                                            .pointerInput(section) {
                                                detectDragGestures(
                                                    onDragStart = { at ->
                                                        finger = (grip?.positionInWindow()?.y ?: 0f) + at.y
                                                        carriedFrom = section
                                                        carried = latest
                                                    },
                                                    onDragEnd = { drop(true) },
                                                    onDragCancel = { drop(false) },
                                                ) { change, amount ->
                                                    change.consume()
                                                    finger += amount.y
                                                }
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) { Words("≡", 22, color = colors.muted) }
                                    Row(
                                        Modifier.weight(1f).height(48.dp).toggleable(row.on, role = Role.Checkbox) { onTick(row, it) },
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        SpottyFlySourceBadge(row.source, size = 18.dp)
                                        Words(row.name, 14, Modifier.weight(1f))
                                        Tick(row.on)
                                    }
                                }
                            }
                        }
                    }
                    ownName(section)?.let { mine ->
                        SpottyFlyAction(
                            stringResource(Res.string.spottyfly_home_remove_section), FeatherIcons.Trash2,
                            Modifier.padding(start = 16.dp, bottom = 12.dp),
                        ) { onRemove(mine) }
                    }
                }
            }
        }
        SpottyFlyAction(
            stringResource(Res.string.spottyfly_home_new_section), SpottyFlyIcons.Add, Modifier.padding(horizontal = 16.dp),
            onClick = onNewSection,
        )
    }
    // The row in the air, under the finger.
    carried?.let { row ->
        val half = with(density) { 24.dp.toPx() }
        Row(
            Modifier.padding(horizontal = 20.dp)
                .graphicsLayer {
                    translationY = finger - viewTop - half
                    shadowElevation = 12.dp.toPx()
                }
                .fillMaxWidth().height(48.dp).clip(RoundedCornerShape(10.dp)).background(colors.raised)
                .outline(colors.accent, dashed = false).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Words("≡", 22, color = colors.muted)
            SpottyFlySourceBadge(row.source, size = 18.dp)
            Words(row.name, 14, Modifier.weight(1f))
        }
    }
    }
}

@Composable
private fun Tick(on: Boolean) {
    val colors = MillenniumTheme.colors
    Box(
        Modifier.size(22.dp).clip(RoundedCornerShape(6.dp))
            .background(if (on) colors.accent else colors.raised)
            .outline(if (on) colors.accent else colors.muted, dashed = false),
        contentAlignment = Alignment.Center,
    ) {
        if (on) AppIcon(FeatherIcons.Check, null, Modifier.size(16.dp), tint = colors.background)
    }
}

private fun Modifier.outline(colour: androidx.compose.ui.graphics.Color, dashed: Boolean, width: Dp = 1.5.dp) = drawWithContent {
    drawContent()
    @Suppress("NAME_SHADOWING")
    val width = width.toPx()
    drawRoundRect(
        colour,
        topLeft = androidx.compose.ui.geometry.Offset(width / 2, width / 2),
        size = androidx.compose.ui.geometry.Size(size.width - width, size.height - width),
        cornerRadius = CornerRadius(14.dp.toPx()),
        style = Stroke(width, pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx())) else null),
    )
}
