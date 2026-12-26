/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.modules.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import compose.icons.FeatherIcons
import compose.icons.feathericons.ChevronRight
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.spotube.core.navigation.NavigationCommands
import org.spotube.spotube.core.navigation.Routes
import org.spotube.spotube.core.ui.theming.AppIcon
import org.spotube.spotube.resources.iconsax.Iconsax
import org.spotube.spotube.resources.iconsax.ArrowLeft3
import org.spotube.spotube.resources.iconsax.IconsaxMirrorScreenRegular
import org.spotube.spotube.spottyfly.RoundButton
import org.spotube.spotube.spottyfly.SpottyFlyBack
import org.spotube.spotube.spottyfly.SpottyFlyBadgeSheet
import org.spotube.spotube.spottyfly.SpottyFlyPhoneMusicSheet
import compose.icons.feathericons.Smartphone
import compose.icons.feathericons.Tag
import org.spotube.spotube.spottyfly.Words
import org.spotube.spotube.spottyfly.turned
import spotube.composeapp.generated.resources.*

private val BlockShape = RoundedCornerShape(24.dp)

/** Related rows in one rounded block, set apart from the page by its fill alone. */
@Composable
internal fun SettingsBlock(rows: List<@Composable () -> Unit>) {
    val colors = MillenniumTheme.colors
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(BlockShape)
            .background(colors.raised).padding(vertical = 4.dp)
    ) {
        rows.forEachIndexed { index, row ->
            if (index > 0) Box(
                Modifier.padding(start = 16.dp, end = 16.dp).fillMaxWidth().height(0.5.dp)
                    .background(colors.text.copy(alpha = 0.1f))
            )
            row()
        }
    }
}

@Composable
internal fun SettingsBlockTitle(title: StringResource) {
    Words(
        stringResource(title), 14, Modifier.fillMaxWidth().padding(start = 32.dp, end = 32.dp, top = 14.dp, bottom = 2.dp),
        weight = FontWeight.Bold, color = MillenniumTheme.colors.accent,
    )
}

private val blocks = listOf(
    listOf(SettingsTab.Plugins, SettingsTab.Appearance, SettingsTab.Playback),
    listOf(SettingsTab.Data, SettingsTab.LanguageRegion),
    listOf(SettingsTab.GroupJam, SettingsTab.Blacklist, SettingsTab.About),
)

private fun about(tab: SettingsTab) = when (tab) {
    SettingsTab.Plugins -> Res.string.spottyfly_settings_about_plugins
    SettingsTab.Appearance -> Res.string.spottyfly_settings_about_appearance
    SettingsTab.Playback -> Res.string.spottyfly_settings_about_playback
    SettingsTab.Data -> Res.string.spottyfly_settings_about_data
    SettingsTab.LanguageRegion -> Res.string.spottyfly_settings_about_language
    SettingsTab.GroupJam -> Res.string.spottyfly_settings_about_jam
    SettingsTab.Blacklist -> Res.string.spottyfly_settings_about_blacklist
    else -> Res.string.spottyfly_settings_about_about
}

/** SpottyFly's settings on a phone: a short menu of blocks, each row opening its own page. */
@Composable
internal fun SettingsMenu(
    settings: UserSettings?,
    settingsViewModel: SettingsViewModel,
    navigator: NavigationCommands,
    requestLocalNetworkPermission: () -> Unit,
    bottomInset: Dp,
) {
    var open by rememberSaveable { mutableStateOf<SettingsTab?>(null) }
    var badges by rememberSaveable { mutableStateOf(false) }
    if (badges) SpottyFlyBadgeSheet { badges = false }
    var phoneMusic by rememberSaveable { mutableStateOf(false) }
    if (phoneMusic) SpottyFlyPhoneMusicSheet { phoneMusic = false }
    SpottyFlyBack(open != null) { open = null }
    val tab = open
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars)) {
        if (tab == null) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                Words(
                    stringResource(Res.string.settings_screen_title), 30,
                    Modifier.padding(start = 24.dp, top = 20.dp, bottom = 12.dp), weight = FontWeight.ExtraBold,
                )
                blocks.forEach { block ->
                    val remote: @Composable () -> Unit = {
                        MenuRow(
                            Iconsax.IconsaxMirrorScreenRegular,
                            stringResource(Res.string.spottyfly_remote_title),
                            stringResource(Res.string.spottyfly_remote_about),
                            SettingsTab.entries.size,
                        ) { navigator.navigateTo(Routes.Devices) }
                    }
                    SettingsBlock(block.flatMap { entry ->
                        val row: @Composable () -> Unit = {
                            MenuRow(entry) {
                                // Themes already have a page of their own.
                                if (entry == SettingsTab.Appearance) navigator.navigateTo(Routes.ThemeSettings)
                                else open = entry
                            }
                        }
                        val marks: @Composable () -> Unit = {
                            MenuRow(
                                FeatherIcons.Tag, stringResource(Res.string.spottyfly_badges_title),
                                stringResource(Res.string.spottyfly_badges_row), SettingsTab.entries.size + 1,
                            ) { badges = true }
                        }
                        val files: @Composable () -> Unit = {
                            MenuRow(
                                FeatherIcons.Smartphone, stringResource(Res.string.spottyfly_phone_music),
                                stringResource(Res.string.spottyfly_phone_music_about), SettingsTab.entries.size + 2,
                            ) { phoneMusic = true }
                        }
                        when (entry) {
                            SettingsTab.GroupJam -> listOf(row, remote)
                            SettingsTab.Plugins -> listOf(row, marks)
                            SettingsTab.Data -> listOf(row, files)
                            else -> listOf(row)
                        }
                    })
                }
                Spacer(Modifier.height(bottomInset + 16.dp))
            }
        } else {
            Row(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                RoundButton(Iconsax.ArrowLeft3, stringResource(Res.string.spottyfly_back)) { open = null }
                Words(stringResource(tab.titleRes), 22, Modifier.padding(start = 8.dp), weight = FontWeight.ExtraBold)
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                SettingsTabContent(
                    tab, settings, settingsViewModel, navigator, requestLocalNetworkPermission,
                    PaddingValues(top = 4.dp, bottom = bottomInset + 16.dp),
                )
            }
        }
    }
}

@Composable
private fun MenuRow(tab: SettingsTab, onClick: () -> Unit) {
    MenuRow(tab.icon, stringResource(tab.titleRes), stringResource(about(tab)), tab.ordinal, onClick = onClick)
}

/** One row of a block: a tinted icon, what it is, and a line saying more. The side menu uses these too. */
@Composable
internal fun MenuRow(
    icon: ImageVector,
    title: String,
    about: String,
    hue: Int,
    modifier: Modifier = Modifier,
    trailing: @Composable () -> Unit = {
        AppIcon(FeatherIcons.ChevronRight, null, Modifier.size(20.dp), tint = MillenniumTheme.colors.muted)
    },
    onClick: () -> Unit,
) {
    val colors = MillenniumTheme.colors
    // A hue for each, turned from the theme's accent, so they differ and still belong together.
    val tint = turned(colors.accent, hue * 34f)
    Row(
        modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(tint.copy(alpha = 0.16f)), Alignment.Center) {
            AppIcon(icon, null, Modifier.size(22.dp), tint = tint)
        }
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Words(title, 16, weight = FontWeight.SemiBold)
            Words(about, 13, color = colors.muted, lines = 2)
        }
        trailing()
    }
}
