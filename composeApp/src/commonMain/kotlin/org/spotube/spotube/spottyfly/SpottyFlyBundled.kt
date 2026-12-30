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
 * The plugin that comes with the app: our copy of the Spotify one, built from
 * [SPOTIFY_SOURCE] (AGPL-3.0). Raise the version with each new `files/spotify.smplug`.
 */
internal const val BUNDLED_SPOTIFY_VERSION = "1.1.1"
internal const val SPOTIFY_REPOSITORY = "durkimat/spotube-plugin-spotify"
internal const val SPOTIFY_SOURCE = "https://github.com/$SPOTIFY_REPOSITORY"

/** The same name and author as the original, so the same plugin to the app: its sign-in is kept. */
internal val SPOTIFY_ID = PluginEntry(
    name = "Spotify", version = BUNDLED_SPOTIFY_VERSION, apiVersion = "", description = "", author = "Sonic Liberation",
    capabilities = emptyList(), abilities = emptyList(), contact = "", repository = "", bugs = "", license = "",
).id

internal enum class Bundled { ADD, UPDATE, LEAVE }

/**
 * @param installed the version now installed, or null.
 * @param addedBefore whether it has been here already: one the listener removed stays removed.
 */
internal fun bundledStep(installed: String?, addedBefore: Boolean, bundled: String = BUNDLED_SPOTIFY_VERSION): Bundled {
    if (installed == null) return if (addedBefore) Bundled.LEAVE else Bundled.ADD
    val has = runCatching { SemVer.parse(installed) }.getOrNull() ?: return Bundled.LEAVE
    return if (has < SemVer.parse(bundled)) Bundled.UPDATE else Bundled.LEAVE
}

@OptIn(ExperimentalResourceApi::class)
@Composable
internal fun InstallBundledPlugins(prefs: SpottyFlyPrefs, enabled: Boolean) {
    val plugins: PluginManager = koinInject()
    LaunchedEffect(enabled) {
        if (!enabled) return@LaunchedEffect
        try {
            val state = plugins.state.filterIsInstance<PluginManagerStates.Data>().first()
            val installed = state.plugins.firstOrNull { it.id == SPOTIFY_ID }?.version
            when (bundledStep(installed, prefs.bundledSpotifyAdded)) {
                Bundled.ADD -> plugins.addPluginFromByteArray(Res.readBytes("files/spotify.smplug"))
                Bundled.UPDATE -> plugins.updatePluginFromByteArray(SPOTIFY_ID, Res.readBytes("files/spotify.smplug"))
                Bundled.LEAVE -> Unit
            }
            prefs.bundledSpotifyAdded = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.withTag("SpottyFly").w(e) { "Couldn't add the bundled plugin" }
        }
    }
}
