/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.spotube.modules.downloads.DownloadManager
import org.spotube.spotube.modules.downloads.DownloadStatus
import spotube.composeapp.generated.resources.*

private sealed interface Check {
    data object Not : Check
    data object Running : Check
    data class Done(val found: Int?) : Check
}

/** Everything downloaded in one place: what is missing, why, and doing something about all of it at once. */
@Composable
internal fun SpottyFlyDownloadManager(onDismiss: () -> Unit) {
    val downloader: SpottyFlyDownloader = koinInject()
    val manager: DownloadManager = koinInject()
    val marked by downloader.lists.collectAsState()
    val progress by downloader.progress.collectAsState()
    val pending by downloader.pending.collectAsState()
    val failed by downloader.failed.collectAsState()
    val reasons by downloader.reasons.collectAsState()
    val items by manager.downloadsFlow.collectAsState()
    val names = spottyFlyDownloadedLists().associateBy { it.key }
    val scope = rememberCoroutineScope()
    var check by remember { mutableStateOf<Check>(Check.Not) }
    val muted = MillenniumTheme.colors.muted

    val wanted = marked.flatMap { it.tracks }.distinctBy { it.id }
    val listed = wanted.mapTo(HashSet()) { it.id }
    // Songs of lists that didn't come, then those picked one at a time.
    val missing = wanted.filter { it.id in failed || (it.id in pending && it.id in reasons) }
    val singles = items.filter { it.status is DownloadStatus.Failed && it.track?.id !in listed }
    val troubled = missing.size + singles.size

    SpottyFlySheet(stringResource(Res.string.spottyfly_manage_downloads), onDismiss) {
        val waiting = (listed intersect pending).size
        Words(
            listOfNotNull(
                stringResource(Res.string.spottyfly_manager_summary, wanted.size - (listed intersect (pending + failed)).size, wanted.size),
                stringResource(Res.string.spottyfly_manager_waiting, waiting).takeIf { waiting > 0 },
                stringResource(Res.string.spottyfly_manager_failed, troubled).takeIf { troubled > 0 },
            ).joinToString("  •  "),
            13, color = muted, lines = 2,
        )
        Row(Modifier.padding(vertical = 10.dp), Arrangement.spacedBy(8.dp)) {
            if (troubled > 0) FilterChip(stringResource(Res.string.spottyfly_manager_retry_all), true) {
                scope.launch { downloader.retryFailed() }
                singles.forEach { manager.retry(it.id) }
            }
            // The main button when nothing has failed; an unfilled one doesn’t show on a sheet.
            FilterChip(stringResource(Res.string.spottyfly_manager_check), troubled == 0) {
                if (check != Check.Running) {
                    check = Check.Running
                    scope.launch { check = Check.Done(downloader.checkNow()) }
                }
            }
        }
        when (val now = check) {
            Check.Not -> Unit
            Check.Running -> Words(stringResource(Res.string.spottyfly_manager_checking), 13, color = muted)
            is Check.Done -> Words(
                when (val found = now.found) {
                    null -> stringResource(Res.string.spottyfly_manager_no_connection)
                    0 -> stringResource(Res.string.spottyfly_manager_nothing_new)
                    else -> stringResource(Res.string.spottyfly_manager_new, found)
                },
                13, color = MillenniumTheme.colors.accent, lines = 2,
            )
        }

        if (troubled > 0) {
            Heading(stringResource(Res.string.spottyfly_manager_missing))
            missing.forEach { track ->
                Missing(track.title, track.artists.joinToString { it.name }, reasons[track.id]) {
                    downloader.launchRetry(track.id)
                }
            }
            singles.forEach { item ->
                Missing(item.title, item.artists, item.errorMessage) { manager.retry(item.id) }
            }
        }

        if (marked.isNotEmpty()) Heading(stringResource(Res.string.spottyfly_manager_lists))
        marked.forEach { list ->
            val state = progress[list.list] ?: SpottyFlyListProgress(total = list.tracks.size)
            val short = list.tracks.count { it.id in failed || (it.id in pending && it.id in reasons) }
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Words(names[list.list.kind.name + list.list.id]?.title ?: list.title, 15, weight = FontWeight.Medium)
                Words(
                    listOfNotNull(
                        stringResource(Res.string.spottyfly_manager_summary, state.done, state.total),
                        stringResource(Res.string.spottyfly_manager_failed, short).takeIf { short > 0 },
                    ).joinToString("  •  "),
                    12, color = muted,
                )
            }
        }
    }
}

@Composable
private fun Heading(text: String) {
    Words(text, 14, Modifier.padding(top = 14.dp, bottom = 4.dp), FontWeight.Bold)
}

@Composable
private fun Missing(title: String, artists: String, reason: String?, onRetry: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Words(title, 15, weight = FontWeight.Medium)
            Words(artists, 12, color = MillenniumTheme.colors.muted)
            if (!reason.isNullOrBlank()) Words(reason, 12, color = MillenniumTheme.colors.muted, lines = 3)
        }
        FilterChip(stringResource(Res.string.common_retry), false, onRetry)
    }
}
