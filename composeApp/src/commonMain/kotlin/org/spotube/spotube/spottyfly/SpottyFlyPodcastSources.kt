/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.composeunstyled.Text
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.millennium.composables.MillenniumTextField
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.spotube.core.ui.theming.AppTheme
import spotube.composeapp.generated.resources.*

/** Where podcasts come from, listed on the Plugins page: the directory, and feeds added by their address. */
@Composable
internal fun SpottyFlyPodcastSources(
    open: Boolean,
    onToggle: () -> Unit,
    broadcast: SpottyFlyBroadcast = koinInject(),
) {
    val saved by broadcast.saved.collectAsState()
    val own = saved.shows.filter { it.byAddress }
    var adding by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<Show?>(null) }
    val directory = stringResource(Res.string.spottyfly_podcasts_directory)
    Column {
        SpottyFlyFoldHeader(
            title = stringResource(Res.string.spottyfly_broadcast_podcasts),
            summary = if (open) null else (listOf(directory) + own.map { it.title }).joinToString(", "),
            open = open,
            onToggle = onToggle,
        )
        if (!open) return@Column
        Text(
            stringResource(Res.string.spottyfly_podcasts_help),
            Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            style = AppTheme.typography.bodySmall,
            color = AppTheme.colors.onSurfaceVariant,
        )
        own.forEach { show ->
            Row(
                Modifier.fillMaxWidth().clickable { picked = show }.padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Cover(show.art.ifEmpty { null }, Modifier.size(40.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        show.title, style = AppTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        feedHost(show.feed), style = AppTheme.typography.bodySmall,
                        color = AppTheme.colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        SpottyFlyActions(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp)) {
            SpottyFlyAction(stringResource(Res.string.spottyfly_podcasts_add), SpottyFlyIcons.Add, onCard = true) {
                adding = true
            }
        }
    }
    if (adding) AddFeed(broadcast) { adding = false }
    picked?.let { show ->
        SpottyFlySheet(show.title, { picked = null }) {
            Words(feedHost(show.feed), 13, color = MillenniumTheme.colors.muted, lines = 2)
            DeviceRow(stringResource(Res.string.spottyfly_podcasts_remove), null) {
                broadcast.toggle(show)
                picked = null
            }
        }
    }
}

@Composable
private fun AddFeed(broadcast: SpottyFlyBroadcast, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val address = rememberTextFieldState()
    var reading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf<FeedAdd?>(null) }
    // What was said about one address goes as soon as it is changed.
    LaunchedEffect(address) { snapshotFlow { address.text.toString() }.collect { failed = null } }
    SpottyFlySheet(stringResource(Res.string.spottyfly_podcasts_add), onDismiss, typing = true) {
        Words(
            stringResource(Res.string.spottyfly_podcasts_add_about), 13, Modifier.padding(bottom = 8.dp),
            color = MillenniumTheme.colors.muted, lines = 3,
        )
        MillenniumTextField(
            state = address, placeholder = stringResource(Res.string.spottyfly_podcasts_address),
            modifier = Modifier.fillMaxWidth(),
        )
        val said = when {
            reading -> Res.string.spottyfly_podcasts_reading
            failed == FeedAdd.NotAFeed -> Res.string.spottyfly_podcasts_not_a_feed
            failed == FeedAdd.Unreachable -> Res.string.spottyfly_podcasts_unreachable
            else -> null
        }
        if (said != null) Words(stringResource(said), 13, Modifier.padding(top = 8.dp), lines = 3)
        SpottyFlyActions(Modifier.padding(top = 12.dp)) {
            SpottyFlyAction(stringResource(Res.string.spottyfly_podcasts_add_go), SpottyFlyIcons.Add) {
                val typed = address.text.toString()
                if (typed.isNotBlank() && !reading) {
                    reading = true
                    failed = null
                    scope.launch {
                        val result = broadcast.addFeed(typed)
                        reading = false
                        if (result == FeedAdd.Added) onDismiss() else failed = result
                    }
                }
            }
        }
    }
}
