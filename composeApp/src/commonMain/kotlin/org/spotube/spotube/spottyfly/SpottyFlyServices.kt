/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import spotube.composeapp.generated.resources.spottyfly_plugin_switch_on
import org.spotube.spotube.modules.plugin.PluginManagerStates
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import co.touchlab.kermit.Logger
import com.composeunstyled.Text
import compose.icons.FeatherIcons
import compose.icons.feathericons.ChevronRight
import compose.icons.feathericons.Info
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import okio.Path
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.millennium.composables.MillenniumButton
import org.spotube.millennium.composables.MillenniumButtonStyle
import org.spotube.spotube.core.ui.theming.AppIcon
import org.spotube.spotube.core.ui.theming.AppTheme
import org.spotube.spotube.modules.plugin.*
import org.spotube.spotube.modules.plugin.components.PluginListPanel
import org.spotube.spotube.modules.plugin.components.PluginLogoTile
import org.spotube.spotube.modules.plugin.components.PluginRowSeparator
import spotube.composeapp.generated.resources.*

/** One service in one of the two lists. */
private class Service(
    val name: String,
    val about: String,
    val plugin: PluginEntry?,
    val logo: Path? = null,
    val open: (() -> Unit)?,
    /** For one not yet set up: what its button says and does. */
    val button: String? = null,
    val press: (() -> Unit)? = open,
    /** For one with no plugin yet. */
    val mark: DrawableResource? = null,
    /** Whether it is set up, for the light beside it. */
    val on: Boolean = false,
    /** Kinds of source it is, shown before the light's words. */
    val kind: String = "",
)

/**
 * The Plugins page's "Services" tab: everything that can be configured, each once. Those set up come first,
 * then those that could be. A tap opens its page.
 */
@Composable
internal fun SpottyFlyServices(
    installed: List<PluginListItem>,
    taken: Set<PluginAbility>,
    onSetUp: (PluginEntry, PluginAbility?) -> Unit,
    onOpen: (PluginEntry) -> Unit,
    onHolyArrs: () -> Unit,
    onShelf: () -> Unit,
    onPodcasts: (PluginEntry) -> Unit,
    onTailscale: () -> Unit,
    onAiDj: () -> Unit,
    onSpeakers: () -> Unit,
    onInstall: () -> Unit,
    /** Where the tutorial points for adding a plugin. */
    installModifier: Modifier = Modifier,
    plugins: PluginManager = koinInject(),
) {
    val scope = rememberCoroutineScope()
    var adding by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    val holyArrs by koinInject<SpottyFlyHolyArrs>().account.collectAsState()
    val shelf by koinInject<SpottyFlyAudiobookshelf>().account.collectAsState()
    val index by koinInject<SpottyFlyPodcastIndex>().account.collectAsState()
    val tailnet: SpottyFlyTailnet = koinInject()
    val joined by tailnet.joined.collectAsState()
    val speakers by koinInject<SpottyFlyPrefs>().musicAssistant.collectAsState()

    val library = stringResource(Res.string.spottyfly_kind_library)
    val playback = stringResource(Res.string.spottyfly_kind_playback)
    val libraryAndPlayback = stringResource(Res.string.spottyfly_kind_library_playback)
    val lyrics = stringResource(Res.string.spottyfly_lyrics_kind)
    val scrobbling = stringResource(Res.string.spottyfly_kind_scrobbling)
    val books = stringResource(Res.string.spottyfly_audiobooks_title)
    val podcasts = stringResource(Res.string.spottyfly_broadcast_podcasts)
    val away = stringResource(Res.string.spottyfly_away_title)
    val setUp = stringResource(Res.string.spottyfly_rec_set_up)

    fun kinds(plugin: PluginEntry) = listOfNotNull(
        when {
            PluginAbility.METADATA in plugin.abilities && PluginAbility.AUDIO in plugin.abilities -> libraryAndPlayback
            PluginAbility.METADATA in plugin.abilities -> library
            PluginAbility.AUDIO in plugin.abilities -> playback
            else -> null
        },
        lyrics.takeIf { PluginAbility.LYRICS in plugin.abilities },
        scrobbling.takeIf { PluginAbility.SCROBBLE in plugin.abilities },
    ).joinToString(", ")

    val ready = mutableListOf<Service>()
    val more = mutableListOf<Service>()

    fun builtIn(plugin: PluginEntry, kind: String, on: Boolean, about: String, open: () -> Unit) {
        if (on) ready += Service(plugin.name, "", plugin, open = open, on = true, kind = kind)
        else more += Service(plugin.name, about, plugin, open = open, button = setUp)
    }

    builtIn(HOLYARRS_PLUGIN, libraryAndPlayback, holyArrs.ready, stringResource(Res.string.spottyfly_rec_holyarrs), onHolyArrs)

    val state by plugins.state.collectAsState()
    val off = (state as? PluginManagerStates.Data)?.off.orEmpty()
    val switchOn = stringResource(Res.string.spottyfly_plugin_switch_on)
    installed.forEach { item ->
        val recommended = RECOMMENDED.firstOrNull { it.isThis(item.plugin) }
        val open = { onOpen(item.plugin) }
        if (item.plugin.id in off) {
            more += Service(
                item.plugin.name,
                recommended?.let { stringResource(it.about) } ?: kinds(item.plugin),
                item.plugin, item.logoPath, open, button = switchOn,
                press = { plugins.setPluginEnabled(item.plugin, true) },
            )
        } else if (item.authState.requiresAuth && !item.authState.isLoggedIn) {
            more += Service(
                item.plugin.name,
                recommended?.let { stringResource(it.about) } ?: kinds(item.plugin),
                item.plugin, item.logoPath, open, button = setUp,
                press = {
                    // Picking ListenBrainz means wanting plays recorded there, whatever had the job.
                    val use = recommended?.ability?.takeIf { it == PluginAbility.SCROBBLE || it !in taken }
                    onSetUp(item.plugin, use)
                },
            )
        } else {
            ready += Service(
                item.plugin.name, "", item.plugin, item.logoPath, open, on = true, kind = kinds(item.plugin),
            )
        }
    }

    builtIn(AUDIOBOOKSHELF_PLUGIN, books, shelf.signedIn, stringResource(Res.string.spottyfly_rec_shelf), onShelf)
    ready += Service(
        APPLE_PODCASTS_PLUGIN.name, "", APPLE_PODCASTS_PLUGIN, open = { onPodcasts(APPLE_PODCASTS_PLUGIN) },
        on = true, kind = podcasts,
    )
    builtIn(PODCAST_INDEX_PLUGIN, podcasts, index.ready, stringResource(Res.string.spottyfly_rec_podcast_index)) {
        onPodcasts(PODCAST_INDEX_PLUGIN)
    }
    val ai by koinInject<SpottyFlyAi>().account.collectAsState()
    builtIn(AI_DJ_PLUGIN, stringResource(Res.string.spottyfly_ai_kind), ai.ready, stringResource(Res.string.spottyfly_ai_about), onAiDj)
    if (tailnet.offered) {
        builtIn(TAILSCALE_PLUGIN, away, joined, stringResource(Res.string.spottyfly_rec_tailscale), onTailscale)
    }

    // A small test of whatever is set up and hasn't been heard from lately, so the lights are true.
    val checks: SpottyFlyChecks = koinInject()
    val health: SpottyFlyHealth = koinInject()
    val tested = ready.mapNotNull { it.plugin?.id }
    LaunchedEffect(tested) { checks.test(tested) }
    // A sign-in that has gone takes what was seen with it, so a new one starts afresh.
    val gone = more.mapNotNull { it.plugin?.id }
    LaunchedEffect(gone) { gone.forEach(health::forget) }

    RECOMMENDED.filter { entry -> installed.none { entry.isThis(it.plugin) } }.forEach { entry ->
        val press = {
            if (adding == null) {
                adding = entry.name
                failed = null
                scope.launch {
                    try {
                        plugins.addPluginFromURL(entry.download)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Logger.withTag("SpottyFly").w(e) { "Couldn't add ${entry.name}" }
                        failed = entry.name
                    } finally {
                        adding = null
                    }
                }
            }
            Unit
        }
        more += Service(
            entry.name,
            stringResource(if (failed == entry.name) Res.string.spottyfly_rec_failed else entry.about),
            plugin = null, mark = entry.logo, open = null,
            button = stringResource(if (adding == entry.name) Res.string.spottyfly_rec_adding else Res.string.spottyfly_rec_add),
            press = press,
        )
    }

    // Without the Music Assistant plugin, its speakers still need somewhere to be set up.
    if (installed.none { it.plugin.isMusicAssistant() }) {
        val row = Service(
            stringResource(Res.string.spottyfly_assistant_speakers),
            stringResource(Res.string.spottyfly_assistant_speakers_help),
            plugin = null, mark = Res.drawable.plugin_logo_music_assistant, open = onSpeakers,
            on = speakers.first.isNotBlank(),
        )
        if (speakers.first.isNotBlank()) ready += row else more += row
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Services(stringResource(Res.string.spottyfly_services_ready), ready)
        Services(stringResource(Res.string.spottyfly_services_more), more)
        SpottyFlyActions(Modifier.padding(horizontal = 4.dp, vertical = 8.dp)) {
            SpottyFlyAction(stringResource(Res.string.spottyfly_services_install), SpottyFlyIcons.Add, installModifier, onClick = onInstall)
        }
    }
}

@Composable
private fun Services(title: String, services: List<Service>) {
    if (services.isEmpty()) return
    Text(
        title,
        Modifier.padding(start = 4.dp, top = 8.dp),
        style = AppTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = AppTheme.colors.primary,
    )
    PluginListPanel {
        services.forEachIndexed { at, service ->
            if (at > 0) PluginRowSeparator()
            Row(
                Modifier.fillMaxWidth()
                    .clickable(enabled = service.open != null) { service.open?.invoke() }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val plugin = service.plugin
                if (plugin != null) PluginLogoTile(plugin, service.logo, size = 40.dp)
                else service.mark?.let {
                    Image(
                        painterResource(it), null, Modifier.size(40.dp).clip(RoundedCornerShape(40.dp / 3.4f)),
                        contentScale = ContentScale.Crop,
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(service.name, style = AppTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    if (service.about.isNotEmpty()) Text(
                        service.about, style = AppTheme.typography.bodySmall, color = AppTheme.colors.onSurfaceVariant,
                    )
                    SpottyFlyStatusLine(
                        spottyFlySourceState(service.plugin?.id.orEmpty(), service.on), service.kind,
                    )
                }
                if (service.button != null) MillenniumButton(
                    onClick = { service.press?.invoke() },
                    style = MillenniumButtonStyle.Secondary,
                ) { Text(service.button) }
                else AppIcon(FeatherIcons.ChevronRight, null, Modifier.size(16.dp), tint = AppTheme.colors.onSurfaceVariant)
            }
        }
    }
}

/** The i on an open section's heading, so that its explanation is there for whoever wants it. */
@Composable
internal fun SpottyFlyExplain(open: Boolean, onToggle: () -> Unit) {
    if (!open) return
    SpottyFlyIconAction(FeatherIcons.Info, stringResource(Res.string.spottyfly_explain), onToggle)
}
