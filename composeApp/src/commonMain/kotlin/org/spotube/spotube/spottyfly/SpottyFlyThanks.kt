/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import compose.icons.feathericons.ChevronRight
import spotube.composeapp.generated.resources.settings_logs_subtitle
import spotube.composeapp.generated.resources.logs_title
import org.spotube.spotube.core.navigation.Routes
import org.spotube.spotube.core.navigation.NavigationCommands
import org.koin.compose.koinInject
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.composeunstyled.Text
import compose.icons.FeatherIcons
import compose.icons.feathericons.ExternalLink
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.spotube.spotube.core.ui.theming.AppIcon
import org.spotube.spotube.core.ui.theming.AppTheme
import org.spotube.spotube.modules.settings.components.SettingCardItem
import org.spotube.spotube.modules.settings.sections.settingsSectionCard
import org.spotube.spotube.modules.settings.sections.settingsSectionHeader
import org.spotube.spotube.modules.support.donationOptions
import org.spotube.spotube.openUrlInBrowser
import spotube.composeapp.generated.resources.*

/** A project SpottyFly is made with. [icon] is left out for projects that have none. */
internal class SpottyFlyProject(
    val name: String,
    val about: StringResource,
    val licence: String,
    val url: String,
    val icon: DrawableResource? = null,
)

internal val SPOTUBE_PROJECT = SpottyFlyProject(
    "Spotube", Res.string.spottyfly_about_spotube, "AGPL-3.0",
    "https://github.com/team-spotube/spotube", Res.drawable.spotube_logo,
)

internal val VOICE_PROJECTS = listOf(
    SpottyFlyProject("VCTK voice", Res.string.spottyfly_about_vctk, "CC BY 4.0", "https://datashare.ed.ac.uk/handle/10283/3443"),
    SpottyFlyProject("sherpa-onnx", Res.string.spottyfly_about_sherpa, "Apache-2.0", "https://github.com/k2-fsa/sherpa-onnx"),
    SpottyFlyProject("ONNX Runtime", Res.string.spottyfly_about_onnx, "MIT", "https://github.com/microsoft/onnxruntime"),
    SpottyFlyProject("eSpeak NG", Res.string.spottyfly_about_espeak, "GPL-3.0", "https://github.com/espeak-ng/espeak-ng"),
)

internal val CASTING_PROJECTS = listOf(
    SpottyFlyProject(
        "airplay2-sender-cpp", Res.string.spottyfly_about_airplay, "Apache-2.0",
        "https://github.com/akustikrausch/airplay2-sender-cpp",
    ),
    SpottyFlyProject(
        "pyatv", Res.string.spottyfly_about_pyatv, "MIT", "https://github.com/postlund/pyatv", Res.drawable.credit_pyatv,
    ),
    SpottyFlyProject(
        "pair_ap", Res.string.spottyfly_about_pair, "MIT", "https://github.com/ejurgensen/pair_ap",
    ),
    SpottyFlyProject(
        "ed25519", Res.string.spottyfly_about_ed25519, "zlib", "https://github.com/orlp/ed25519",
    ),
    SpottyFlyProject(
        "Mbed TLS", Res.string.spottyfly_about_mbedtls, "Apache-2.0", "https://github.com/Mbed-TLS/mbedtls",
    ),
    SpottyFlyProject(
        "castwire", Res.string.spottyfly_about_castwire, "AGPL-3.0", "https://github.com/biolend83/castwire",
    ),
)

internal val LOOK_PROJECTS = listOf(
    SpottyFlyProject(
        "Haze", Res.string.spottyfly_about_haze, "Apache-2.0",
        "https://github.com/chrisbanes/haze", Res.drawable.credit_haze,
    ),
)

internal val SPOTIFY_PLUGIN_PROJECT = SpottyFlyProject(
    "spotube-plugin-spotify", Res.string.spottyfly_about_spotify_plugin, "AGPL-3.0",
    SPOTIFY_SOURCE, Res.drawable.plugin_logo_spotify,
)

internal val YOUTUBE_PLUGIN_PROJECT = SpottyFlyProject(
    "spotube-plugin-youtube-music", Res.string.spottyfly_about_youtube_plugin, "AGPL-3.0",
    "https://github.com/durkimat/spotube-plugin-youtube-music", Res.drawable.plugin_logo_youtube_music,
)

internal val HOLYARRS_PROJECT = SpottyFlyProject(
    HOLYARRS_NAME, Res.string.spottyfly_about_holyarrs, "AGPL-3.0",
    "https://github.com/HolyArrs/HolyArrs", Res.drawable.plugin_logo_holyarrs,
)

internal val SHELF_PROJECT = SpottyFlyProject(
    SHELF_NAME, Res.string.spottyfly_about_shelf, "GPL-3.0",
    "https://github.com/advplyr/audiobookshelf", Res.drawable.plugin_logo_audiobookshelf,
)

internal val INSPIRATION_PROJECT = SpottyFlyProject(
    "Mornye", Res.string.spottyfly_about_mornye, "LGPL-3.0",
    "https://github.com/mornyeapp/Mornye", Res.drawable.credit_mornye,
)

private const val SOURCE_URL = "https://github.com/durkimat/spotube/tree/spottyfly"

/** Updates, troubleshooting and who the app owes. */
internal fun LazyListScope.spottyFlyAboutSection() {
    settingsSectionCard(items = listOf({ SpottyFlyUpdateStatus() }, { LogViewerRow() }))
    spottyFlyCreditSections()
}

/** Spotube's log viewer, which also shows what happened in earlier launches and any crashes. */
@Composable
private fun LogViewerRow() {
    val navigation: NavigationCommands = koinInject()
    SettingCardItem(
        title = stringResource(Res.string.logs_title),
        subtitle = stringResource(Res.string.settings_logs_subtitle),
        trailingContent = {
            AppIcon(FeatherIcons.ChevronRight, null, Modifier.size(18.dp), tint = AppTheme.colors.onSurfaceVariant)
        },
        onClick = { navigation.navigateTo(Routes.Logs()) },
    )
}

private fun LazyListScope.spottyFlyCreditSections() {
    item {
        Text(
            stringResource(Res.string.spottyfly_about_intro),
            Modifier.padding(horizontal = 32.dp, vertical = 12.dp),
            style = AppTheme.typography.bodySmall,
            color = AppTheme.colors.onSurfaceVariant,
        )
    }
    settingsSectionHeader(Res.string.spottyfly_about_built_on)
    settingsSectionCard(items = listOf({ ProjectRow(SPOTUBE_PROJECT) }, {
        SettingCardItem(
            title = stringResource(Res.string.spottyfly_about_spotube_support),
            onClick = { openUrlInBrowser(donationOptions.first().url) },
        )
    }, {
        SettingCardItem(
            title = stringResource(Res.string.spottyfly_about_source),
            subtitle = "AGPL-3.0",
            onClick = { openUrlInBrowser(SOURCE_URL) },
        )
    }))
    settingsSectionHeader(Res.string.spottyfly_about_voices)
    settingsSectionCard(items = VOICE_PROJECTS.map { credit -> { ProjectRow(credit) } })
    settingsSectionHeader(Res.string.spottyfly_about_casting)
    settingsSectionCard(items = CASTING_PROJECTS.map { credit -> { ProjectRow(credit) } })
    settingsSectionHeader(Res.string.spottyfly_about_works_with)
    settingsSectionCard(items = listOf({ ProjectRow(HOLYARRS_PROJECT) }, { ProjectRow(SHELF_PROJECT) }, { ProjectRow(SPOTIFY_PLUGIN_PROJECT) }, { ProjectRow(YOUTUBE_PLUGIN_PROJECT) }))
    settingsSectionHeader(Res.string.spottyfly_about_look)
    settingsSectionCard(items = LOOK_PROJECTS.map { credit -> { ProjectRow(credit) } })
    settingsSectionHeader(Res.string.spottyfly_about_inspiration)
    settingsSectionCard(items = listOf({ ProjectRow(INSPIRATION_PROJECT) }))
}

/** The same credits as a step of the welcome pages. */
@Composable
internal fun SpottyFlyCreditsPage(contentPadding: Dp) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(contentPadding)) {
        spottyFlyCreditSections()
    }
}

@Composable
private fun ProjectRow(credit: SpottyFlyProject) {
    SettingCardItem(
        title = credit.name,
        subtitle = "${stringResource(credit.about)} · ${credit.licence}",
        icon = {
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(AppTheme.colors.primary.copy(alpha = 0.16f)),
                Alignment.Center,
            ) {
                val icon = credit.icon
                if (icon != null) Image(painterResource(icon), null, Modifier.fillMaxSize())
                else Text(credit.name.first().uppercase(), style = AppTheme.typography.titleMedium, color = AppTheme.colors.primary)
            }
        },
        trailingContent = {
            AppIcon(FeatherIcons.ExternalLink, null, Modifier.size(18.dp), tint = AppTheme.colors.onSurfaceVariant)
        },
        onClick = { openUrlInBrowser(credit.url) },
    )
}
