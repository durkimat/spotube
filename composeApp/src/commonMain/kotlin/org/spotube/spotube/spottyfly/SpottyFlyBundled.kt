package org.spotube.spotube.spottyfly

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import co.touchlab.kermit.Logger
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import net.swiftzer.semver.SemVer
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.koin.compose.koinInject
import org.spotube.spotube.modules.plugin.PluginEntry
import org.spotube.spotube.modules.plugin.PluginManager
import org.spotube.spotube.modules.plugin.PluginManagerStates
import spotube.composeapp.generated.resources.Res

/**
 * The plugins that come with the app. The first is our copy of the Spotify one, built from
 * [SPOTIFY_SOURCE] (AGPL-3.0). Raise a version with each new file of its in `composeResources/files`.
 */
internal const val BUNDLED_SPOTIFY_VERSION = "1.1.1"
internal const val SPOTIFY_REPOSITORY = "durkimat/spotube-plugin-spotify"
internal const val SPOTIFY_SOURCE = "https://github.com/$SPOTIFY_REPOSITORY"

/** A plugin that comes with the app, in `files/[file]`. */
internal class BundledPlugin(
    val name: String,
    val author: String,
    val version: String,
    val file: String,
    /** The note kept once it has been added. */
    val marker: String,
    /** Whether it takes the jobs nothing is doing: the others wait until the listener sets them up. */
    val takesJobs: Boolean = false,
) {
    /** The id the app gives it, which comes from the name and author alone. */
    val id = PluginEntry(
        name = name, version = version, apiVersion = "", description = "", author = author,
        capabilities = emptyList(), abilities = emptyList(), contact = "", repository = "", bugs = "", license = "",
    ).id
}

/** In the order they are added. Spotify keeps the original's name and author, so its sign-in is kept. */
internal val BUNDLED = listOf(
    BundledPlugin("Spotify", "Sonic Liberation", BUNDLED_SPOTIFY_VERSION, "spotify.smplug", "bundled_spotify", takesJobs = true),
    BundledPlugin("Jellyfin", "durkimat", "1.0.0", "jellyfin.smplug", "bundled_jellyfin"),
    BundledPlugin("Music Assistant", "durkimat", "1.0.0", "music_assistant.smplug", "bundled_music_assistant"),
    BundledPlugin("YouTube Music", "Piper Plumber", "0.3.2", "youtube_music.smplug", "bundled_youtube_music"),
    BundledPlugin("SoundCloud", "artemkaVG", "0.1.0", "soundcloud.smplug", "bundled_soundcloud"),
    BundledPlugin("SoundCloud Audio", "artemkaVG", "0.1.0", "soundcloud_audio.smplug", "bundled_soundcloud_audio"),
    BundledPlugin("CN Metadata", "zgy342", "0.3.0", "cn_metadata.smplug", "bundled_cn_metadata"),
    BundledPlugin("LastFM", "Spotube Team", "0.2.0", "lastfm.smplug", "bundled_lastfm"),
    BundledPlugin("Spicy Lyrics", "nilscrafthd", "0.1.3", "spicy_lyrics.smplug", "bundled_spicy_lyrics"),
    BundledPlugin("MusicBrainz + ListenBrainz", "durkimat", "1.2.0", "listenbrainz.smplug", "bundled_listenbrainz"),
)

internal val SPOTIFY_ID = BUNDLED.first().id
internal val BRAINZ_ID = BUNDLED.last().id

/** Those that come with the app are switched off rather than removed. */
internal fun spottyFlyIncluded(pluginId: String) = BUNDLED.any { it.id == pluginId }

internal enum class Bundled { ADD, ADD_OFF, UPDATE, LEAVE }

/**
 * @param installed the version now installed, or null.
 * @param addedBefore whether it has been here already: one removed by an earlier build comes back switched off.
 */
internal fun bundledStep(installed: String?, addedBefore: Boolean, bundled: String): Bundled {
    if (installed == null) return if (addedBefore) Bundled.ADD_OFF else Bundled.ADD
    val has = runCatching { SemVer.parse(installed) }.getOrNull() ?: return Bundled.LEAVE
    return if (has < SemVer.parse(bundled)) Bundled.UPDATE else Bundled.LEAVE
}

@OptIn(ExperimentalResourceApi::class)
@Composable
internal fun InstallBundledPlugins(prefs: SpottyFlyPrefs, enabled: Boolean) {
    val plugins: PluginManager = koinInject()
    LaunchedEffect(enabled) {
        if (!enabled) return@LaunchedEffect
        plugins.state.filterIsInstance<PluginManagerStates.Data>().first()
        for (plugin in BUNDLED) {
            try {
                // Read each time: the one before has changed the list.
                val state = plugins.state.value as? PluginManagerStates.Data ?: break
                val installed = state.plugins.firstOrNull { it.id == plugin.id }?.version
                val step = bundledStep(installed, prefs.bundledAdded(plugin.marker), plugin.version)
                if (step != Bundled.LEAVE) {
                    val bytes = Res.readBytes("files/${plugin.file}")
                    if (step == Bundled.UPDATE) plugins.updatePluginFromByteArray(plugin.id, bytes)
                    else plugins.addPluginFromByteArray(
                        bytes, takeVacantJobs = plugin.takesJobs, switchedOff = step == Bundled.ADD_OFF,
                    )
                }
                // The state is saved and read back, so wait for it before the next one builds on it.
                if (step != Bundled.UPDATE) plugins.state.first { now ->
                    now is PluginManagerStates.Data && now.plugins.any { it.id == plugin.id }
                }
                prefs.noteBundled(plugin.marker)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.withTag("SpottyFly").w(e) { "Couldn't add the bundled plugin ${plugin.name}" }
            }
        }
    }
}
