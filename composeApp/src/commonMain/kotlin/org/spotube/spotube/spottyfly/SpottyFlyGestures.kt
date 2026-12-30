/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.spotube.millennium.theme.MillenniumTheme
import spotube.composeapp.generated.resources.*

/** Swipe a song to the right to add it to the queue. */
@Composable
internal fun SpottyFlySwipeToQueue(enabled: Boolean, onQueue: () -> Unit, content: @Composable () -> Unit) {
    if (!enabled) return content()
    var offset by remember { mutableStateOf(0f) }
    val queue by rememberUpdatedState(onQueue)
    val scope = rememberCoroutineScope()
    val threshold = with(LocalDensity.current) { 80.dp.toPx() }
    fun settle() {
        scope.launch { animate(offset, 0f) { value, _ -> offset = value } }
    }
    Box(
        Modifier.pointerInput(Unit) {
            detectHorizontalDragGestures(
                onDragEnd = { if (offset >= threshold) queue(); settle() },
                onDragCancel = { settle() },
            ) { change, amount ->
                change.consume()
                offset = (offset + amount).coerceIn(0f, threshold * 1.5f)
            }
        }
    ) {
        if (offset > 0f) Box(
            Modifier.matchParentSize().background(MillenniumTheme.colors.accent).padding(start = 16.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Words(stringResource(Res.string.spottyfly_add_queue), 13, color = MillenniumTheme.colors.background)
        }
        Box(
            Modifier.graphicsLayer { translationX = offset }
                .background(if (offset > 0f) MillenniumTheme.colors.raised else androidx.compose.ui.graphics.Color.Transparent)
        ) { content() }
    }
}

/** Swipe left for the next song, right for the one before. */
@Composable
internal fun Modifier.spottyFlySwipeTracks(enabled: Boolean, onNext: () -> Unit, onPrevious: () -> Unit): Modifier {
    if (!enabled) return this
    val next by rememberUpdatedState(onNext)
    val previous by rememberUpdatedState(onPrevious)
    var moved by remember { mutableStateOf(0f) }
    return pointerInput(Unit) {
        val threshold = 64.dp.toPx()
        detectHorizontalDragGestures(
            onDragStart = { moved = 0f },
            onDragEnd = {
                if (moved <= -threshold) next() else if (moved >= threshold) previous()
                moved = 0f
            },
            onDragCancel = { moved = 0f },
        ) { change, amount ->
            change.consume()
            moved += amount
        }
    }.graphicsLayer { translationX = moved / 3 }
}

/** Pull down from the top of a list to load it again. */
@Composable
internal fun SpottyFlyPullToRefresh(
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    /** How far down the page is covered, so the hint shows below that. */
    top: Dp = 0.dp,
    /** False where there is nothing to load again just now. */
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    var pulled by remember { mutableStateOf(0f) }
    val refresh by rememberUpdatedState(onRefresh)
    val wanted by rememberUpdatedState(enabled)
    val threshold = with(LocalDensity.current) { 90.dp.toPx() }
    val connection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || available.y >= 0f || pulled <= 0f) return Offset.Zero
                val used = maxOf(available.y, -pulled)
                pulled += used
                return Offset(0f, used)
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (!wanted || source != NestedScrollSource.UserInput || available.y <= 0f) return Offset.Zero
                pulled = (pulled + available.y / 2).coerceAtMost(threshold * 1.3f)
                return Offset(0f, available.y)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (pulled >= threshold) refresh()
                pulled = 0f
                return Velocity.Zero
            }
        }
    }
    Box(modifier.nestedScroll(connection)) {
        content()
        if (pulled > 0f) Box(
            Modifier.align(Alignment.TopCenter).padding(top = top).graphicsLayer { translationY = pulled / 2 }
                .clip(CircleShape).background(MillenniumTheme.colors.raised).padding(horizontal = 14.dp, vertical = 8.dp),
        ) {
            Words(
                stringResource(if (pulled >= threshold) Res.string.spottyfly_release_refresh else Res.string.spottyfly_pull_refresh),
                12,
            )
        }
    }
}
