/*
 * Copyright (C) 2026 Kingkor Roy Tirtho and Spotube Contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package org.spotube.spotube.modules.plugin

import org.spotube.spotube.spottyfly.SPOTIFY_ID
import org.jetbrains.compose.resources.DrawableResource
import spotube.composeapp.generated.resources.plugin_logo_ai_dj
import spotube.composeapp.generated.resources.Res
import spotube.composeapp.generated.resources.plugin_logo_holyarrs
import spotube.composeapp.generated.resources.plugin_logo_audiobookshelf
import spotube.composeapp.generated.resources.plugin_logo_apple_podcasts
import spotube.composeapp.generated.resources.plugin_logo_podcast_index
import spotube.composeapp.generated.resources.plugin_logo_tailscale
import spotube.composeapp.generated.resources.plugin_logo_spotify
import spotube.composeapp.generated.resources.plugin_logo_lrclib
import spotube.composeapp.generated.resources.plugin_logo_newpipe

val NEWPIPE_YOUTUBE_BUILT_IN_PLUGIN = PluginEntry(
    name = "NewPipe YouTube",
    version = "0.1.0",
    apiVersion = PLUGIN_API_VERSION,
    description = "NewPipe's YouTube plugin for fetching audio streams.",
    author = "Spotube Team",
    capabilities = listOf(
        PluginCapability.NETWORK_REQUESTS,
        PluginCapability.PERSISTENT_STORAGE
    ),
    abilities = listOf(PluginAbility.AUDIO),
    contact = "",
    repository = "",
    bugs = "",
    license = "")
val LRCLIB_BUILT_IN_PLUGIN = PluginEntry(
    name = "LRCLib Lyrics",
    version = "0.1.0",
    apiVersion = PLUGIN_API_VERSION,
    description = "LRCLib Lyrics plugin for fetching lyrics.",
    author = "Spotube Team",
    capabilities = listOf(
        PluginCapability.NETWORK_REQUESTS),
    abilities = listOf(PluginAbility.LYRICS),
    contact = "",
    repository = "",
    bugs = "",
    license = "")
/**
 * SpottyFly: the listener's own HolyArrs, described as a plugin so that it is shown like one. It isn't
 * run as one, so it is not in [BUILT_IN_PLUGINS]: see SpottyFlyHolyArrs.
 */
val HOLYARRS_PLUGIN = PluginEntry(
    name = "HolyArrs",
    version = "1.0.0",
    apiVersion = PLUGIN_API_VERSION,
    description = "Plays and lists the music in your own HolyArrs library, and asks HolyArrs for albums it doesn't have " +
        "when you like a song, save an album or a download can't be found.",
    author = "SpottyFly",
    capabilities = listOf(PluginCapability.NETWORK_REQUESTS),
    abilities = listOf(PluginAbility.METADATA, PluginAbility.AUDIO),
    contact = "",
    repository = "https://github.com/HolyArrs/HolyArrs",
    bugs = "",
    license = "AGPL-3.0")
/**
 * SpottyFly: the listener's own audiobook server. Like [HOLYARRS_PLUGIN] it isn't a plugin and is never in
 * [BUILT_IN_PLUGINS]. It does none of the plugin jobs, so it has a list of its own under Audiobooks.
 */
val AUDIOBOOKSHELF_PLUGIN = PluginEntry(
    name = "Audiobookshelf",
    version = "1.0.0",
    apiVersion = PLUGIN_API_VERSION,
    description = "Plays the books on your own Audiobookshelf server, from Radio > Audiobooks. Your password isn't " +
        "kept, and your place is remembered on this phone only.",
    author = "SpottyFly",
    capabilities = listOf(PluginCapability.NETWORK_REQUESTS),
    abilities = emptyList(),
    contact = "",
    repository = "https://github.com/advplyr/audiobookshelf",
    bugs = "",
    license = "GPL-3.0")

/**
 * SpottyFly: the two podcast directories. Like [AUDIOBOOKSHELF_PLUGIN] they aren't plugins and are never in
 * [BUILT_IN_PLUGINS]; they are listed under Podcasts.
 */
val APPLE_PODCASTS_PLUGIN = PluginEntry(
    name = "Apple Podcasts",
    version = "1.0.0",
    apiVersion = PLUGIN_API_VERSION,
    description = "Finds podcasts, and lists what is popular, in Apple's directory. No account is needed. Your searches " +
        "are sent to Apple.",
    author = "SpottyFly",
    capabilities = listOf(PluginCapability.NETWORK_REQUESTS),
    abilities = emptyList(),
    contact = "",
    repository = "",
    bugs = "",
    license = "")
val PODCAST_INDEX_PLUGIN = PluginEntry(
    name = "Podcast Index",
    version = "1.0.0",
    apiVersion = PLUGIN_API_VERSION,
    description = "Finds podcasts in the open directory at podcastindex.org, with your own free key. Your searches " +
        "are sent to Podcast Index.",
    author = "SpottyFly",
    capabilities = listOf(PluginCapability.NETWORK_REQUESTS),
    abilities = emptyList(),
    contact = "",
    repository = "",
    bugs = "",
    license = "")

/**
 * SpottyFly: Tailscale, built in to reach the listener's home from anywhere. Like [HOLYARRS_PLUGIN] it isn't a
 * plugin and is never in [BUILT_IN_PLUGINS]. It supplies nothing to hear, so it has a list of its own.
 */
val TAILSCALE_PLUGIN = PluginEntry(
    name = "Tailscale",
    version = "1.0.0",
    apiVersion = PLUGIN_API_VERSION,
    description = "Reaches HolyArrs at home from anywhere, as part of your own Tailscale network. It needs no " +
        "Tailscale app and no VPN, and carries nothing but SpottyFly's requests to your server.",
    author = "SpottyFly",
    capabilities = listOf(PluginCapability.NETWORK_REQUESTS),
    abilities = emptyList(),
    contact = "",
    repository = "https://github.com/tailscale/tailscale",
    bugs = "",
    license = "BSD-3-Clause")

/**
 * SpottyFly: the DJ's requests, answered by an AI service with the listener's own key. Like [HOLYARRS_PLUGIN] it isn't a
 * plugin and is never in [BUILT_IN_PLUGINS].
 */
val AI_DJ_PLUGIN = PluginEntry(
    name = "AI DJ",
    version = "1.0.0",
    apiVersion = PLUGIN_API_VERSION,
    description = "Ask the DJ for what you fancy. An AI service you choose, reached with your own key, picks the " +
        "songs from what you like.",
    author = "SpottyFly",
    capabilities = listOf(PluginCapability.NETWORK_REQUESTS),
    abilities = emptyList(),
    contact = "",
    repository = "",
    bugs = "",
    license = "")

val BUILT_IN_PLUGINS = listOf(
    NEWPIPE_YOUTUBE_BUILT_IN_PLUGIN,
    LRCLIB_BUILT_IN_PLUGIN)

/**
 * The bundled placeholder logo for a built-in plugin, or `null` if it has none.
 *
 * Built-in plugins are not installed to disk, so they have no `logo.png`; these
 * resources (in `composeResources/drawable`) stand in as their logos.
 */
fun builtInPluginLogo(plugin: PluginEntry): DrawableResource? = when (plugin.id) {
    NEWPIPE_YOUTUBE_BUILT_IN_PLUGIN.id -> Res.drawable.plugin_logo_newpipe
    LRCLIB_BUILT_IN_PLUGIN.id -> Res.drawable.plugin_logo_lrclib
    HOLYARRS_PLUGIN.id -> Res.drawable.plugin_logo_holyarrs
    AUDIOBOOKSHELF_PLUGIN.id -> Res.drawable.plugin_logo_audiobookshelf
    APPLE_PODCASTS_PLUGIN.id -> Res.drawable.plugin_logo_apple_podcasts
    PODCAST_INDEX_PLUGIN.id -> Res.drawable.plugin_logo_podcast_index
    TAILSCALE_PLUGIN.id -> Res.drawable.plugin_logo_tailscale
    AI_DJ_PLUGIN.id -> Res.drawable.plugin_logo_ai_dj
    // SpottyFly: the bundled Spotify plugin carries no logo of its own.
    SPOTIFY_ID -> Res.drawable.plugin_logo_spotify
    else -> null
}

private val BUILT_IN_PLUGIN_IDS = BUILT_IN_PLUGINS.mapTo(HashSet()) { it.id }

/**
 * Whether this is one of [BUILT_IN_PLUGINS]. Matches by [PluginEntry.id], not by equality:
 * an entry saved by an older app version can differ from the current built-in definition
 * (version, description, new fields) and must still count as built-in.
 */
val PluginEntry.isBuiltIn: Boolean
    get() = id in BUILT_IN_PLUGIN_IDS
