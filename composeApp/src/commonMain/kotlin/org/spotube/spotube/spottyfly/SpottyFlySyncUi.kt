/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.plugin_interfaces.plugin_apis.metadata.playlist.MetadataPlaylist
import org.spotube.spotube.core.i18n.getString
import org.spotube.spotube.core.navigation.NavigationCommands
import org.spotube.spotube.core.navigation.Routes
import org.spotube.spotube.modules.library.LibraryRepository
import org.spotube.spotube.modules.plugin.PluginManager
import org.spotube.spotube.modules.plugin.PluginManagerStates
import org.spotube.spotube.modules.shell.LocalAppSnackbarHostState
import org.spotube.spotube.spottyfly.library.SpottyFlyCollection
import spotube.composeapp.generated.resources.*
import kotlin.time.Clock

/** A plugin's own name for its service. */
@Composable
private fun serviceName(pluginId: String): String {
    val plugins: PluginManager = koinInject()
    val state by plugins.state.collectAsState()
    return (state as? PluginManagerStates.Data)?.plugins?.firstOrNull { it.id == pluginId }?.name ?: pluginId
}

/** The service playlists can be synced with just now, followed as sign-ins change. */
@Composable
private fun syncService(): String? {
    val sync: SpottyFlySync = koinInject()
    val plugins: PluginManager = koinInject()
    val selected by plugins.selectedMetadataPlugin.collectAsState()
    val signedIn by produceState(selected?.loggedInFlow?.value == true, selected) {
        val plugin = selected
        if (plugin == null) value = false else plugin.loggedInFlow.collect { value = it }
    }
    return if (signedIn) sync.service() else null
}

@Composable
private fun ago(time: Long): String {
    val minutes = ((Clock.System.now().toEpochMilliseconds() - time) / 60_000).coerceAtLeast(0).toInt()
    return when {
        minutes < 1 -> stringResource(Res.string.spottyfly_ago_now)
        minutes < 60 -> stringResource(Res.string.spottyfly_ago_minutes, minutes)
        minutes < 24 * 60 -> stringResource(Res.string.spottyfly_ago_hours, minutes / 60)
        else -> pluralStringResource(Res.plurals.spottyfly_ago_days, minutes / (24 * 60), minutes / (24 * 60))
    }
}

@Composable
private fun SyncButton(on: Boolean, service: String, onClick: () -> Unit) {
    RoundButton(
        SpottyFlyIcons.Sync,
        stringResource(if (on) Res.string.spottyfly_synced_with else Res.string.spottyfly_sync_with, service),
        tint = if (on) MillenniumTheme.colors.accent else MillenniumTheme.colors.muted,
        onClick = onClick,
    )
}

@Composable
private fun StatusLine(text: String, onClick: (() -> Unit)? = null) {
    Box(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier) {
        Words(text, 12, color = MillenniumTheme.colors.accent, lines = 2)
    }
}

/** The sync button on one of the listener's playlists: off until they turn it on. */
@Composable
internal fun SpottyFlyOwnSyncButton(playlist: OwnPlaylist) {
    val sync: SpottyFlySync = koinInject()
    val service = syncService()
    val link = playlist.link
    var open by remember(playlist.id) { mutableStateOf(false) }
    val pluginId = link?.pluginId ?: service ?: return
    val name = serviceName(pluginId)
    SyncButton(link != null, name) { open = true }
    if (!open) return
    if (link == null) TurnOnSheet(playlist, name) { open = false }
    else SyncedSheet(
        name,
        remoteName = link.name,
        syncedAt = link.syncedAt,
        missing = link.missingFrom(playlist.songs),
        onNow = { sync.launchSync(playlist.id) },
        onStop = { spottyFlyChange { sync.stop(playlist.id) } },
        onClose = { open = false },
    )
}

/** When a synced playlist of the listener's was last brought up to date, or why not. */
@Composable
internal fun SpottyFlyOwnSyncStatus(playlist: OwnPlaylist) {
    val link = playlist.link ?: return
    val sync: SpottyFlySync = koinInject()
    val running by sync.running.collectAsState()
    val failed by sync.failed.collectAsState()
    val name = serviceName(link.pluginId)
    val signedIn = syncService() == link.pluginId
    when {
        playlist.id in running -> StatusLine(stringResource(Res.string.spottyfly_syncing, name))
        !signedIn -> StatusLine(stringResource(Res.string.spottyfly_sync_signed_out, name))
        playlist.id in failed -> StatusLine(stringResource(Res.string.spottyfly_sync_failed)) { sync.launchSync(playlist.id) }
        link.syncedAt > 0 -> StatusLine(stringResource(Res.string.spottyfly_synced_ago, name, ago(link.syncedAt)))
    }
}

/** Brings a synced playlist up to date on opening it, and says if the service no longer has it. */
@Composable
internal fun SpottyFlySyncOnOpen(playlist: OwnPlaylist?) {
    val sync: SpottyFlySync = koinInject()
    val messages = LocalAppSnackbarHostState.current
    LaunchedEffect(playlist?.id, playlist?.link?.remoteId) {
        if (playlist?.link != null) sync.launchSync(playlist.id)
    }
    LaunchedEffect(Unit) {
        sync.gone.collect { messages?.showSnackbar(getString(Res.string.spottyfly_sync_gone, it)) }
    }
}

@Composable
private fun TurnOnSheet(playlist: OwnPlaylist, service: String, onClose: () -> Unit) {
    val sync: SpottyFlySync = koinInject()
    val downloader: SpottyFlyDownloader = koinInject()
    val messages = LocalAppSnackbarHostState.current
    val scope = rememberCoroutineScope()
    val offered by produceState<Result<List<MetadataPlaylist>>?>(null) {
        value = sync.offered()?.let { Result.success(it) } ?: Result.failure(Exception())
    }
    val couldnt = stringResource(Res.string.spottyfly_sync_couldnt, service)
    fun said(done: Boolean) {
        if (!done) scope.launch { messages?.showSnackbar(couldnt) }
    }
    fun join(theirs: MetadataPlaylist) {
        onClose()
        spottyFlyChange {
            val done = sync.join(playlist.id, theirs.id)
            // A download of theirs, which is no longer listed, carries on as this playlist's.
            val old = SpottyFlyListId(SpottyFlyListKind.Playlist, theirs.id)
            if (done && downloader.lists.value.any { it.list == old }) {
                val joined = sync.find(playlist.id) ?: return@spottyFlyChange
                downloader.turnOn(
                    SpottyFlyListId(SpottyFlyListKind.Playlist, playlist.id),
                    joined.songs.map { it.track }, joined.name,
                    theirs.thumbnails.firstOrNull()?.url.orEmpty(),
                )
                downloader.launchTurnOff(old)
            }
            said(done)
        }
    }
    SpottyFlySheet(stringResource(Res.string.spottyfly_sync_with, service), onClose) {
        val theirs = offered?.getOrNull().orEmpty()
        val same = theirs.filter { it.title.trim() == playlist.name.trim() }
        same.forEach { match ->
            val songs = match.trackCount?.let { pluralStringResource(Res.plurals.spottyfly_song_count, it, it) }
            DeviceRow(
                stringResource(Res.string.spottyfly_sync_merge, match.title),
                stringResource(Res.string.spottyfly_sync_merge_about, songs.orEmpty()),
            ) { join(match) }
        }
        DeviceRow(
            stringResource(Res.string.spottyfly_sync_new, service),
            stringResource(Res.string.spottyfly_sync_called, playlist.name),
        ) {
            onClose()
            spottyFlyChange { said(sync.createFor(playlist.id)) }
        }
        val others = theirs - same.toSet()
        when {
            offered == null -> Words(
                stringResource(Res.string.spottyfly_sync_reading), 12,
                Modifier.padding(vertical = 8.dp), color = MillenniumTheme.colors.muted,
            )
            offered?.isFailure == true -> Words(
                stringResource(Res.string.spottyfly_sync_unread, service), 12,
                Modifier.padding(vertical = 8.dp), color = MillenniumTheme.colors.muted, lines = 2,
            )
            others.isNotEmpty() -> {
                Words(
                    stringResource(Res.string.spottyfly_sync_join), 13, Modifier.padding(top = 12.dp),
                    weight = FontWeight.Bold, lines = 2,
                )
                Words(stringResource(Res.string.spottyfly_sync_join_about), 12, color = MillenniumTheme.colors.muted)
                others.forEach { other ->
                    DeviceRow(
                        other.title,
                        other.trackCount?.let { pluralStringResource(Res.plurals.spottyfly_song_count, it, it) },
                    ) { join(other) }
                }
            }
        }
    }
}

@Composable
private fun SyncedSheet(
    service: String,
    remoteName: String,
    syncedAt: Long,
    missing: List<OwnSong>,
    onNow: () -> Unit,
    onStop: () -> Unit,
    onClose: () -> Unit,
) {
    var listing by remember { mutableStateOf(false) }
    SpottyFlySheet(stringResource(Res.string.spottyfly_synced_with, service), onClose) {
        DeviceRow(
            stringResource(Res.string.spottyfly_sync_playlist_on, service),
            if (syncedAt > 0) "$remoteName · ${ago(syncedAt)}" else remoteName,
        ) {}
        DeviceRow(stringResource(Res.string.spottyfly_sync_now), null) {
            onClose()
            onNow()
        }
        if (missing.isNotEmpty()) DeviceRow(
            pluralStringResource(Res.plurals.spottyfly_sync_missing, missing.size, missing.size, service),
            stringResource(
                if (listing) Res.string.spottyfly_sync_missing_shown else Res.string.spottyfly_sync_missing_about,
            ),
        ) { listing = !listing }
        if (listing) missing.forEach { song ->
            Words(
                listOf(song.track.title, song.track.artists.joinToString { it.name })
                    .filter { it.isNotBlank() }.joinToString(" · "),
                13, Modifier.padding(start = 12.dp, bottom = 6.dp), color = MillenniumTheme.colors.muted,
            )
        }
        DeviceRow(stringResource(Res.string.spottyfly_sync_stop), stringResource(Res.string.spottyfly_sync_stop_about)) {
            onClose()
            onStop()
        }
    }
}

/** Whether [id] is one of the signed-in account's own playlists, which are synced by being what they are. */
@Composable
private fun rememberOwnedCloud(id: String): Boolean {
    val library: LibraryRepository = koinInject()
    val service = syncService()
    val owned by produceState(false, id, service) {
        value = service != null && library.editablePlaylists().any { it.id == id }
    }
    return owned
}

@Composable
private fun cloudSyncedAt(pluginId: String): Long {
    val collection: SpottyFlyCollection = koinInject()
    val held by collection.library.collectAsState()
    return held?.sources?.firstOrNull { it.sourceId == pluginId }?.syncedAt ?: 0
}

/** The sync button on an account's own playlist: on, and turned off by making a Local copy of it. */
@Composable
internal fun SpottyFlyCloudSyncButton(id: String, title: String, description: String, onNow: () -> Unit) {
    if (!rememberOwnedCloud(id)) return
    val pluginId = syncService() ?: return
    val name = serviceName(pluginId)
    val sync: SpottyFlySync = koinInject()
    val navigation: NavigationCommands = koinInject()
    val messages = LocalAppSnackbarHostState.current
    val scope = rememberCoroutineScope()
    val copied = stringResource(Res.string.spottyfly_sync_copied, name)
    val couldnt = stringResource(Res.string.spottyfly_sync_couldnt, name)
    var open by remember(id) { mutableStateOf(false) }
    SyncButton(true, name) { open = true }
    if (open) SyncedSheet(
        name,
        remoteName = title,
        syncedAt = cloudSyncedAt(pluginId),
        missing = emptyList(),
        onNow = onNow,
        onStop = {
            spottyFlyChange {
                val copy = sync.keepCopy(id, title, description)
                if (copy != null) navigation.navigateTo(Routes.Playlist(copy.id))
                scope.launch { messages?.showSnackbar(if (copy != null) copied else couldnt) }
            }
        },
        onClose = { open = false },
    )
}

@Composable
internal fun SpottyFlyCloudSyncStatus(id: String) {
    if (!rememberOwnedCloud(id)) return
    val pluginId = syncService() ?: return
    val at = cloudSyncedAt(pluginId)
    if (at > 0) StatusLine(stringResource(Res.string.spottyfly_synced_ago, serviceName(pluginId), ago(at)))
}
