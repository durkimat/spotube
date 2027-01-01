/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.spotube.modules.plugin.PODCAST_INDEX_PLUGIN
import org.spotube.spotube.modules.plugin.TAILSCALE_PLUGIN
import androidx.compose.runtime.*
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.millennium.composables.MillenniumButton
import org.spotube.millennium.composables.MillenniumButtonStyle
import com.composeunstyled.Text
import org.spotube.spotube.modules.plugin.PluginAbility
import org.spotube.spotube.modules.plugin.PluginEntry
import org.spotube.spotube.modules.plugin.PluginListItem
import org.spotube.spotube.modules.plugin.PluginManager
import org.spotube.spotube.modules.settings.components.SettingCardItem
import spotube.composeapp.generated.resources.*

/** The GitHub search for themes made for Spotube isn't offered either. A theme file can still be added. */
internal const val THEME_DISCOVERY_OFFERED = false

/** SpottyFly picks its plugins, so Spotube's search of GitHub for more isn't offered. Adding by address is. */
internal const val DISCOVERY_OFFERED = false

/** A plugin worth having, fetched from its own repository so that it arrives up to date. */
internal data class Recommended(
    val name: String,
    val about: StringResource,
    val repository: String,
    val file: String,
    val ability: PluginAbility,
    /** Shown before the plugin is added; once it is, its own is. */
    val logo: DrawableResource,
) {
    val download get() = "https://github.com/$repository/releases/latest/download/$file"

    fun isThis(plugin: PluginEntry) =
        plugin.repository.trim().trimEnd('/').removeSuffix(".git").endsWith("/$repository", ignoreCase = true)
}

internal val RECOMMENDED = listOf(
    Recommended("Spotify", Res.string.spottyfly_rec_spotify, SPOTIFY_REPOSITORY, "plugin.smplug", PluginAbility.METADATA, Res.drawable.plugin_logo_spotify),
    Recommended("MusicBrainz + ListenBrainz", Res.string.spottyfly_rec_listenbrainz, "durkimat/spotube-plugin-listenbrainz", "plugin.smplug", PluginAbility.SCROBBLE, Res.drawable.plugin_logo_listenbrainz),
    Recommended("YouTube Music", Res.string.spottyfly_rec_youtube_music, "durkimat/spotube-plugin-youtube-music", "plugin.smplug", PluginAbility.METADATA, Res.drawable.plugin_logo_youtube_music),
    Recommended("Jellyfin", Res.string.spottyfly_rec_jellyfin, "durkimat/spotube-plugin-jellyfin", "jellyfin.smplug", PluginAbility.METADATA, Res.drawable.plugin_logo_jellyfin),
    Recommended("Music Assistant", Res.string.spottyfly_rec_assistant, "durkimat/spotube-plugin-music-assistant", "music-assistant.smplug", PluginAbility.METADATA, Res.drawable.plugin_logo_music_assistant),
)

/**
 * One row for each of [RECOMMENDED]: add it (the usual question about permissions follows), then set it
 * up, which signs in and puts it to use if nothing else has that job.
 */
@Composable
internal fun SpottyFlyRecommendedRows(
    installed: List<PluginListItem>,
    taken: Set<PluginAbility>,
    onSetUp: (PluginEntry, PluginAbility?) -> Unit,
    onHolyArrs: () -> Unit,
    onShelf: () -> Unit,
    onPodcastIndex: () -> Unit,
    onTailscale: () -> Unit,
    onOpen: (PluginEntry) -> Unit,
    plugins: PluginManager = koinInject(),
) {
    val scope = rememberCoroutineScope()
    var adding by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    val holyArrs by koinInject<SpottyFlyHolyArrs>().account.collectAsState()
    // Comes with the app, so there is nothing to add: only a server to point it at.
    SettingCardItem(
        title = HOLYARRS_NAME,
        onClick = onHolyArrs,
        subtitle = stringResource(if (holyArrs.ready) Res.string.spottyfly_rec_ready else Res.string.spottyfly_rec_holyarrs),
        trailingContent = {
            if (!holyArrs.ready) MillenniumButton(onClick = onHolyArrs, style = MillenniumButtonStyle.Secondary) {
                Text(stringResource(Res.string.spottyfly_rec_set_up))
            }
        },
    )
    val shelf by koinInject<SpottyFlyAudiobookshelf>().account.collectAsState()
    SettingCardItem(
        title = SHELF_NAME,
        onClick = onShelf,
        subtitle = stringResource(if (shelf.signedIn) Res.string.spottyfly_rec_ready else Res.string.spottyfly_rec_shelf),
        trailingContent = {
            if (!shelf.signedIn) MillenniumButton(onClick = onShelf, style = MillenniumButtonStyle.Secondary) {
                Text(stringResource(Res.string.spottyfly_rec_set_up))
            }
        },
    )
    val podcastIndex by koinInject<SpottyFlyPodcastIndex>().account.collectAsState()
    SettingCardItem(
        title = PODCAST_INDEX_PLUGIN.name,
        onClick = onPodcastIndex,
        subtitle = stringResource(if (podcastIndex.ready) Res.string.spottyfly_rec_ready else Res.string.spottyfly_rec_podcast_index),
        trailingContent = {
            if (!podcastIndex.ready) MillenniumButton(onClick = onPodcastIndex, style = MillenniumButtonStyle.Secondary) {
                Text(stringResource(Res.string.spottyfly_rec_set_up))
            }
        },
    )
    val tailnet: SpottyFlyTailnet = koinInject()
    val joined by tailnet.joined.collectAsState()
    if (tailnet.offered) SettingCardItem(
        title = TAILSCALE_PLUGIN.name,
        onClick = onTailscale,
        subtitle = stringResource(if (joined) Res.string.spottyfly_away_joined else Res.string.spottyfly_rec_tailscale),
        trailingContent = {
            if (!joined) MillenniumButton(onClick = onTailscale, style = MillenniumButtonStyle.Secondary) {
                Text(stringResource(Res.string.spottyfly_rec_set_up))
            }
        },
    )
    RECOMMENDED.forEach { entry ->
        val found = installed.firstOrNull { entry.isThis(it.plugin) }
        SettingCardItem(
            title = entry.name,
            // One not yet added has only its button: there is nothing to open.
            onClick = { found?.let { onOpen(it.plugin) } },
            subtitle = stringResource(
                when {
                    failed == entry.name -> Res.string.spottyfly_rec_failed
                    found?.authState?.isLoggedIn == true -> Res.string.spottyfly_rec_ready
                    else -> entry.about
                }
            ),
            trailingContent = {
                if (found == null) MillenniumButton(
                    onClick = {
                        if (adding != null) return@MillenniumButton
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
                    },
                ) { Text(stringResource(if (adding == entry.name) Res.string.spottyfly_rec_adding else Res.string.spottyfly_rec_add)) }
                else if (found.authState.requiresAuth && !found.authState.isLoggedIn) MillenniumButton(
                    onClick = {
                        // Picking ListenBrainz means wanting plays recorded there, whatever had the job.
                        val use = entry.ability.takeIf { it == PluginAbility.SCROBBLE || it !in taken }
                        onSetUp(found.plugin, use)
                    },
                    style = MillenniumButtonStyle.Secondary,
                ) { Text(stringResource(Res.string.spottyfly_rec_set_up)) }
            },
        )
    }
}
