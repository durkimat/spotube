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
import org.spotube.spotube.modules.plugin.components.PluginCallout
import org.spotube.spotube.modules.plugin.components.PluginPanel
import org.spotube.spotube.modules.settings.components.SwitchSettingCard
import org.spotube.millennium.composables.MillenniumSwitch
import org.spotube.spotube.modules.plugin.PluginEntry
import org.spotube.spotube.modules.plugin.components.PluginLogo
import org.spotube.millennium.composables.MillenniumButton
import org.spotube.millennium.composables.MillenniumButtonStyle
import org.spotube.spotube.openUrlInBrowser
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import org.spotube.spotube.modules.plugin.APPLE_PODCASTS_PLUGIN
import org.spotube.spotube.modules.plugin.PODCAST_INDEX_PLUGIN
import spotube.composeapp.generated.resources.*

/** Where podcasts come from, listed on the Plugins page: the directory, and feeds added by their address. */
@Composable
internal fun SpottyFlyPodcastSources(
    open: Boolean,
    onToggle: () -> Unit,
    onSetUp: (PluginEntry) -> Unit,
    broadcast: SpottyFlyBroadcast = koinInject(),
    index: SpottyFlyPodcastIndex = koinInject(),
) {
    val saved by broadcast.saved.collectAsState()
    val own = saved.shows.filter { it.byAddress }
    var adding by remember { mutableStateOf(false) }
    var explain by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<Show?>(null) }
    val indexReady = index.account.collectAsState().value.ready
    val searched = listOfNotNull(
        APPLE_PODCASTS_PLUGIN.name.takeIf { saved.apple },
        PODCAST_INDEX_PLUGIN.name.takeIf { saved.podcastIndex && indexReady },
    )
    Column {
        SpottyFlyFoldHeader(
            title = stringResource(Res.string.spottyfly_broadcast_podcasts),
            summary = if (open) null else (searched + own.map { it.title }).joinToString(", "),
            open = open,
            onToggle = onToggle,
            action = { SpottyFlyExplain(open) { explain = !explain } },
        )
        if (!open) return@Column
        if (explain) Text(
            stringResource(Res.string.spottyfly_podcasts_help),
            Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            style = AppTheme.typography.bodySmall,
            color = AppTheme.colors.onSurfaceVariant,
        )
        DirectoryRow(
            APPLE_PODCASTS_PLUGIN, stringResource(if (saved.apple) Res.string.spottyfly_podcasts_on else Res.string.spottyfly_sources_off),
            checked = saved.apple, onChecked = broadcast::searchApple, onClick = { onSetUp(APPLE_PODCASTS_PLUGIN) },
        )
        DirectoryRow(
            PODCAST_INDEX_PLUGIN,
            stringResource(
                when {
                    !indexReady -> Res.string.spottyfly_podcasts_needs_key
                    saved.podcastIndex -> Res.string.spottyfly_podcasts_on
                    else -> Res.string.spottyfly_sources_off
                }
            ),
            checked = (saved.podcastIndex && indexReady),
            // Without a key there is nothing to switch on yet, so the switch leads to the page that takes it.
            onChecked = { if (indexReady) broadcast.searchPodcastIndex(it) else onSetUp(PODCAST_INDEX_PLUGIN) },
            onClick = { onSetUp(PODCAST_INDEX_PLUGIN) },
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

/** A directory: its page on a tap, and whether it is searched on the switch. */
@Composable
private fun DirectoryRow(
    plugin: PluginEntry,
    status: String,
    checked: Boolean,
    onChecked: (Boolean) -> Unit,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PluginLogo(
            plugin = plugin, logoPath = null, contentDescription = null,
            modifier = Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)), fallback = {},
        )
        Column(Modifier.weight(1f)) {
            Text(plugin.name, style = AppTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(status, style = AppTheme.typography.bodySmall, color = AppTheme.colors.onSurfaceVariant)
        }
        MillenniumSwitch(checked = checked, onCheckedChange = onChecked, contentSpacing = 0.dp)
    }
}

/** Apple's page among the plugins. */
@Composable
internal fun SpottyFlyAppleFields(broadcast: SpottyFlyBroadcast = koinInject()) {
    val saved by broadcast.saved.collectAsState()
    PluginPanel {
        SwitchSettingCard(
            title = stringResource(Res.string.spottyfly_podcasts_search),
            subtitle = stringResource(Res.string.spottyfly_podcasts_search_apple),
            checked = saved.apple,
            onCheckedChange = broadcast::searchApple,
        )
    }
}

/** The key to Podcast Index, for its page among the plugins. */
@Composable
internal fun SpottyFlyPodcastIndexFields(
    index: SpottyFlyPodcastIndex = koinInject(),
    broadcast: SpottyFlyBroadcast = koinInject(),
) {
    val account by index.account.collectAsState()
    val saved by broadcast.saved.collectAsState()
    val scope = rememberCoroutineScope()
    var key by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<IndexCheck?>(null) }
    // Left empty, what is already saved is used.
    val usedKey = key.ifBlank { account.key }
    val usedSecret = secret.ifBlank { account.secret }
    var editing by remember(account.ready) { mutableStateOf(!account.ready) }
    val changed = key.isNotBlank() || secret.isNotBlank()

    result?.let {
        PluginCallout(
            stringResource(
                when (it) {
                    IndexCheck.Ok -> Res.string.spottyfly_podcasts_key_ok
                    IndexCheck.Refused -> Res.string.spottyfly_podcasts_key_refused
                    IndexCheck.Unreachable -> Res.string.spottyfly_podcasts_key_unreachable
                }
            ),
            isWarning = it != IndexCheck.Ok,
        )
    }

    if (!account.ready) {
        Text(
            stringResource(Res.string.spottyfly_podcasts_key_how),
            style = AppTheme.typography.bodySmall,
            color = AppTheme.colors.onSurfaceVariant,
        )
    }
    if (!editing) SpottyFlyConfigured(
        listOf(
            stringResource(Res.string.spottyfly_podcasts_key) to stringResource(Res.string.spottyfly_status_saved),
            stringResource(Res.string.spottyfly_podcasts_secret) to stringResource(Res.string.spottyfly_status_saved),
        ),
    ) { editing = true }
    if (editing) MillenniumButton(
        onClick = { openUrlInBrowser(PODCAST_INDEX_SIGN_UP) },
        style = MillenniumButtonStyle.Secondary,
        modifier = Modifier.fillMaxWidth(),
    ) { Text(stringResource(Res.string.spottyfly_podcasts_key_get)) }

    if (editing) PluginPanel {
        SpottyFlyEntry(
            title = stringResource(Res.string.spottyfly_podcasts_key),
            help = stringResource(
                when {
                    key.isNotBlank() -> Res.string.spottyfly_holyarrs_key_entered
                    account.ready -> Res.string.spottyfly_holyarrs_key_saved
                    else -> Res.string.spottyfly_podcasts_key_help
                }
            ),
            value = key,
            onChange = {
                key = it
                result = null
            },
            secret = true,
        )
        SpottyFlyEntry(
            title = stringResource(Res.string.spottyfly_podcasts_secret),
            help = stringResource(
                when {
                    secret.isNotBlank() -> Res.string.spottyfly_holyarrs_key_entered
                    account.ready -> Res.string.spottyfly_holyarrs_key_saved
                    else -> Res.string.spottyfly_podcasts_secret_help
                }
            ),
            value = secret,
            onChange = {
                secret = it
                result = null
            },
            secret = true,
        )
        MillenniumButton(
            onClick = {
                testing = true
                result = null
                scope.launch {
                    try {
                        val check = index.connect(usedKey, usedSecret)
                        result = check
                        if (check == IndexCheck.Ok) {
                            editing = false
                            key = ""
                            secret = ""
                            broadcast.searchPodcastIndex(true)
                        }
                    } finally {
                        testing = false
                    }
                }
            },
            enabled = !testing && usedKey.isNotBlank() && usedSecret.isNotBlank(),
            loading = testing,
            style = if (account.ready && !changed) MillenniumButtonStyle.Secondary else MillenniumButtonStyle.Primary,
            modifier = Modifier.fillMaxWidth().padding(14.dp),
        ) {
            Text(stringResource(
                if (account.ready && !changed) Res.string.spottyfly_holyarrs_test else Res.string.spottyfly_holyarrs_connect,
            ))
        }
    }

    if (account.ready) PluginPanel {
        SwitchSettingCard(
            title = stringResource(Res.string.spottyfly_podcasts_search),
            subtitle = stringResource(Res.string.spottyfly_podcasts_search_index),
            checked = saved.podcastIndex,
            onCheckedChange = broadcast::searchPodcastIndex,
        )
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
