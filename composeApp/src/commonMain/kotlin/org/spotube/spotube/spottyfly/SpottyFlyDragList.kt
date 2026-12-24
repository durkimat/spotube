/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import org.jetbrains.compose.resources.stringResource
import org.spotube.millennium.theme.MillenniumTheme
import spotube.composeapp.generated.resources.*

/** A short list reordered by dragging the handle at the left of a row. */
@Composable
internal fun <T> SpottyFlyDragList(
    items: List<T>,
    key: (T) -> Any,
    onMoved: (List<T>) -> Unit,
    row: @Composable (T) -> Unit,
) {
    // What is on screen while a row is being dragged; the list is saved when it is let go.
    var dragged by remember { mutableStateOf<Any?>(null) }
    var offset by remember { mutableStateOf(0f) }
    var height by remember { mutableStateOf(1) }
    var order by remember { mutableStateOf<List<T>?>(null) }
    val current by rememberUpdatedState(items)
    val save by rememberUpdatedState(onMoved)
    val shown = order ?: items

    fun finish() {
        val moved = order
        dragged = null
        offset = 0f
        order = null
        if (moved != null) save(moved)
    }

    Column {
        shown.forEach { item ->
            val id = key(item)
            key(id) {
                Row(
                    Modifier.fillMaxWidth()
                        .onSizeChanged { height = it.height }
                        .zIndex(if (dragged == id) 1f else 0f)
                        .graphicsLayer { translationY = if (dragged == id) offset else 0f },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val handle = stringResource(Res.string.spottyfly_sources_drag)
                    Box(
                        Modifier.width(48.dp).height(56.dp)
                            .semantics { contentDescription = handle }
                            .pointerInput(id) {
                                detectDragGestures(
                                    onDragStart = { dragged = id; offset = 0f; order = current },
                                    onDragEnd = { finish() },
                                    onDragCancel = { finish() },
                                ) { change, amount ->
                                    change.consume()
                                    offset += amount.y
                                    val list = order ?: return@detectDragGestures
                                    val from = list.indexOfFirst { key(it) == id }
                                    val to = if (offset > height / 2) from + 1 else if (offset < -height / 2) from - 1 else from
                                    if (to != from && from >= 0 && to in list.indices) {
                                        order = list.toMutableList().apply { add(to, removeAt(from)) }
                                        offset -= (to - from) * height
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Words("\u2261", 26, color = MillenniumTheme.colors.muted)
                    }
                    Box(Modifier.weight(1f)) { row(item) }
                }
            }
        }
    }
}
