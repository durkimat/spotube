/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.spotube.modules.plugin.AI_DJ_PLUGIN
import spotube.composeapp.generated.resources.spottyfly_plugin_on_help
import spotube.composeapp.generated.resources.spottyfly_plugin_on
import org.spotube.millennium.composables.MillenniumSwitch
import androidx.compose.foundation.clickable
import org.spotube.spotube.modules.plugin.PluginManagerStates
import org.spotube.spotube.modules.plugin.PluginManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.composeunstyled.Text
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.millennium.composables.MillenniumButton
import org.spotube.millennium.composables.MillenniumButtonStyle
import org.spotube.spotube.core.ui.theming.AppTheme
import org.spotube.spotube.modules.plugin.APPLE_PODCASTS_PLUGIN
import org.spotube.spotube.modules.plugin.AUDIOBOOKSHELF_PLUGIN
import org.spotube.spotube.modules.plugin.HOLYARRS_PLUGIN
import org.spotube.spotube.modules.plugin.PODCAST_INDEX_PLUGIN
import org.spotube.spotube.modules.plugin.PluginEntry
import org.spotube.spotube.modules.plugin.TAILSCALE_PLUGIN
import org.spotube.spotube.modules.plugin.components.PluginPanel
import spotube.composeapp.generated.resources.*
import kotlin.time.Clock

/** The same three colours in every theme: they mean something, so they don't follow the accent. */
private val WORKING = Color(0xFF2EAD4B)
private val PROBLEM = Color(0xFFD98E00)

/** What a source's light says. [Off] is grey. */
internal sealed interface SourceState {
    data class Off(val switchedOff: Boolean = false) : SourceState
    data class Heard(val verdict: HealthVerdict) : SourceState
    /** Set up, and not heard from yet. */
    data class Unknown(val testing: Boolean) : SourceState
}

@Composable
private fun SourceState.words(): String = stringResource(
    when (this) {
        is SourceState.Off -> if (switchedOff) Res.string.spottyfly_status_switched_off else Res.string.spottyfly_status_off
        is SourceState.Unknown -> if (testing) Res.string.spottyfly_status_checking else Res.string.spottyfly_status_unknown
        is SourceState.Heard -> when {
            verdict.light == HealthLight.Working -> Res.string.spottyfly_status_working
            verdict.cause == HealthCause.Refused -> Res.string.spottyfly_status_refused
            verdict.cause == HealthCause.Busy -> Res.string.spottyfly_status_busy
            verdict.cause == HealthCause.Unreachable -> Res.string.spottyfly_status_unreachable
            else -> when (verdict.aspect) {
                HealthAspect.Search -> Res.string.spottyfly_status_search
                HealthAspect.Library -> Res.string.spottyfly_status_library
                HealthAspect.Playback -> Res.string.spottyfly_status_playback
                HealthAspect.Lyrics -> Res.string.spottyfly_status_lyrics
                else -> Res.string.spottyfly_status_unreachable
            }
        }
    },
)

/** A dot and what it means, never the dot alone: the colours can't all be told apart by everyone. */
@Composable
internal fun SpottyFlyStatusLine(state: SourceState, before: String? = null) {
    val grey = AppTheme.colors.onSurfaceVariant
    val colour = when (state) {
        is SourceState.Off -> grey
        is SourceState.Unknown -> null
        is SourceState.Heard -> when (state.verdict.light) {
            HealthLight.Working -> WORKING
            HealthLight.Problem -> PROBLEM
            HealthLight.Broken -> AppTheme.colors.error
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val dot = Modifier.size(9.dp)
        Box(if (colour != null) dot.background(colour, CircleShape) else dot.border(1.5.dp, grey, CircleShape))
        Text(
            listOfNotNull(before?.takeIf { it.isNotEmpty() }, state.words()).joinToString(" · "),
            style = AppTheme.typography.bodySmall,
            color = grey,
        )
    }
}

/** The state of one source: by its own account for the home ones, else by how it last did. */
@Composable
internal fun spottyFlySourceState(id: String, setUp: Boolean): SourceState {
    val health: SpottyFlyHealth = koinInject()
    val checks: SpottyFlyChecks = koinInject()
    val seen by health.state.collectAsState()
    val testing by checks.testing.collectAsState()
    val searched by koinInject<SpottyFlyBroadcast>().saved.collectAsState()
    val plugins by koinInject<PluginManager>().state.collectAsState()
    if (id in (plugins as? PluginManagerStates.Data)?.off.orEmpty()) return SourceState.Off(switchedOff = true)
    if (id == APPLE_PODCASTS_PLUGIN.id && !searched.apple) return SourceState.Off(switchedOff = true)
    if (id == PODCAST_INDEX_PLUGIN.id && setUp && !searched.podcastIndex) return SourceState.Off(switchedOff = true)
    if (!setUp) return SourceState.Off()
    return healthVerdict(seen[id].orEmpty())?.let { SourceState.Heard(it) } ?: SourceState.Unknown(id in testing)
}

/** At the top of a source's page: how it is doing, what is wrong and what to do about it. */
@Composable
internal fun SpottyFlyStatusCard(plugin: PluginEntry, signInNeeded: Boolean) {
    val checks: SpottyFlyChecks = koinInject()
    val holyArrs by koinInject<SpottyFlyHolyArrs>().account.collectAsState()
    val shelf by koinInject<SpottyFlyAudiobookshelf>().account.collectAsState()
    val index by koinInject<SpottyFlyPodcastIndex>().account.collectAsState()
    val joined by koinInject<SpottyFlyTailnet>().joined.collectAsState()
    val ai by koinInject<SpottyFlyAi>().account.collectAsState()
    val setUp = when (plugin.id) {
        HOLYARRS_PLUGIN.id -> holyArrs.ready
        AUDIOBOOKSHELF_PLUGIN.id -> shelf.signedIn
        PODCAST_INDEX_PLUGIN.id -> index.ready
        TAILSCALE_PLUGIN.id -> joined
        AI_DJ_PLUGIN.id -> ai.ready
        else -> !signInNeeded
    }
    val testing by checks.testing.collectAsState()
    val state = spottyFlySourceState(plugin.id, setUp)
    // A switched off one is left alone.
    val live = setUp && state != SourceState.Off(switchedOff = true)
    LaunchedEffect(plugin.id, live) { if (live) checks.test(listOf(plugin.id)) }
    PluginPanel {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SpottyFlyStatusLine(state)
            val verdict = (state as? SourceState.Heard)?.verdict
            if (verdict != null && verdict.light != HealthLight.Working) {
                Text(
                    stringResource(
                        when (verdict.cause) {
                            HealthCause.Refused -> Res.string.spottyfly_status_refused_help
                            HealthCause.Busy -> Res.string.spottyfly_status_busy_help
                            HealthCause.Unreachable -> Res.string.spottyfly_status_unreachable_help
                            else -> Res.string.spottyfly_status_other_help
                        }
                    ),
                    style = AppTheme.typography.bodySmall,
                )
                if (verdict.detail.isNotEmpty()) Text(
                    verdict.detail,
                    style = AppTheme.typography.bodySmall,
                    color = AppTheme.colors.onSurfaceVariant,
                )
            }
            if (verdict != null) {
                val minutes = ((Clock.System.now().toEpochMilliseconds() - verdict.at) / 60_000).toInt()
                Text(
                    if (minutes < 1) stringResource(Res.string.spottyfly_status_just_now)
                    else stringResource(Res.string.spottyfly_status_ago, minutes),
                    style = AppTheme.typography.bodySmall,
                    color = AppTheme.colors.onSurfaceVariant,
                )
            }
            if (live) MillenniumButton(
                onClick = { checks.test(listOf(plugin.id), again = true) },
                loading = plugin.id in testing,
                style = MillenniumButtonStyle.Secondary,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(Res.string.spottyfly_status_test)) }
        }
    }
}

/** What is saved for a source that is set up, in place of the boxes that took it. */
@Composable
internal fun SpottyFlyConfigured(saved: List<Pair<String, String>>, change: () -> Unit) {
    PluginPanel {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            saved.forEach { (name, value) ->
                Column {
                    Text(name, style = AppTheme.typography.bodySmall, color = AppTheme.colors.onSurfaceVariant)
                    Text(value, style = AppTheme.typography.bodyMedium)
                }
            }
            MillenniumButton(
                onClick = change,
                style = MillenniumButtonStyle.Secondary,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(Res.string.spottyfly_status_change)) }
        }
    }
}

/** On a plugin that comes with the app, in place of removing it. */
@Composable
internal fun SpottyFlyPluginSwitch(plugin: PluginEntry, enabled: Boolean) {
    val plugins: PluginManager = koinInject()
    PluginSwitchPanel(
        stringResource(Res.string.spottyfly_plugin_on), stringResource(Res.string.spottyfly_plugin_on_help), enabled,
    ) { plugins.setPluginEnabled(plugin, it) }
}

/** SoundCloud's own setting, on its page. */
@Composable
internal fun SpottyFlySoundCloudSetting(prefs: SpottyFlyPrefs = koinInject()) {
    val on by prefs.soundCloudArtistsOnly.collectAsState()
    PluginSwitchPanel(
        stringResource(Res.string.spottyfly_soundcloud_artists), stringResource(Res.string.spottyfly_soundcloud_artists_help), on,
    ) { prefs.setSoundCloudArtistsOnly(it) }
}

@Composable
private fun PluginSwitchPanel(title: String, help: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    PluginPanel {
        Row(
            Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = AppTheme.typography.titleSmall)
                Text(help, style = AppTheme.typography.bodySmall, color = AppTheme.colors.onSurfaceVariant)
            }
            MillenniumSwitch(checked = checked, onCheckedChange = onChange, contentSpacing = 0.dp)
        }
    }
}
