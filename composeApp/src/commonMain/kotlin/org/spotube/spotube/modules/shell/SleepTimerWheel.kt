/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.modules.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import com.composeunstyled.Text
import org.spotube.spotube.core.ui.theming.AppTheme
import spotube.composeapp.generated.resources.Res
import spotube.composeapp.generated.resources.player_sleep_timer_choice

/** The times on offer: every five minutes up to two hours. */
internal val SLEEP_TIMER_CHOICES = (5..120 step 5).toList()

/** The choice closest to [minutes], for opening the wheel where it was last left. */
internal fun sleepTimerChoice(minutes: String): Int {
    val asked = minutes.toIntOrNull() ?: 30
    return SLEEP_TIMER_CHOICES.minBy { kotlin.math.abs(it - asked) }
}

private val ROW = 44.dp

/** A wheel of minutes: flick it, or tap a time. Whatever rests in the middle band is chosen. */
@Composable
internal fun SleepTimerWheel(minutes: String, onMinutesChange: (String) -> Unit) {
    val list = rememberLazyListState(SLEEP_TIMER_CHOICES.indexOf(sleepTimerChoice(minutes)))
    val scope = rememberCoroutineScope()
    // With two empty rows above, the middle one is the first whose top has not passed by half.
    val chosen by remember {
        derivedStateOf {
            val half = list.layoutInfo.visibleItemsInfo.firstOrNull()?.size?.div(2) ?: Int.MAX_VALUE
            val index = list.firstVisibleItemIndex + if (list.firstVisibleItemScrollOffset > half) 1 else 0
            index.coerceIn(0, SLEEP_TIMER_CHOICES.lastIndex)
        }
    }
    LaunchedEffect(list) { snapshotFlow { chosen }.collect { onMinutesChange(SLEEP_TIMER_CHOICES[it].toString()) } }
    Box(Modifier.fillMaxWidth().height(ROW * 5), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxWidth().height(ROW).background(AppTheme.colors.primary.copy(alpha = 0.18f), RoundedCornerShape(12.dp)))
        LazyColumn(
            state = list,
            flingBehavior = rememberSnapFlingBehavior(list),
            contentPadding = PaddingValues(vertical = ROW * 2),
            modifier = Modifier.fillMaxWidth().height(ROW * 5),
        ) {
            items(SLEEP_TIMER_CHOICES.size) { index ->
                val away = kotlin.math.abs(index - chosen)
                Box(
                    Modifier.fillMaxWidth().height(ROW).clickable { scope.launch { list.animateScrollToItem(index) } },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        stringResource(Res.string.player_sleep_timer_choice, SLEEP_TIMER_CHOICES[index]),
                        style = (if (away == 0) AppTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                        else AppTheme.typography.bodyLarge),
                        color = AppTheme.colors.onSurface.copy(alpha = if (away == 0) 1f else if (away == 1) 0.6f else 0.3f),
                    )
                }
            }
        }
    }
}
