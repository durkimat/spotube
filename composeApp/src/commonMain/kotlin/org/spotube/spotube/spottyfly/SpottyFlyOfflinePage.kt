/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import spotube.composeapp.generated.resources.*

/** Stands in for an artist or album page that can't load: what you have of theirs still plays. */
@Composable
internal fun SpottyFlyOfflinePage(matching: (MetadataTrack) -> Boolean, onRetry: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // Only blame the connection when there isn't one.
            val why = if (spottyFlyOffline()) Res.string.spottyfly_page_unavailable else Res.string.spottyfly_page_failed
            Words(stringResource(why), 14, color = MillenniumTheme.colors.muted, lines = 4)
            FilterChip(stringResource(Res.string.common_retry), false, onRetry)
        }
        Box(Modifier.weight(1f)) { Downloaded(matching = matching) }
    }
}
