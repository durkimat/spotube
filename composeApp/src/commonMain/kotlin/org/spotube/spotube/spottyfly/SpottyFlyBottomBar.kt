/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.jetbrains.compose.resources.stringResource
import spotube.composeapp.generated.resources.*
import org.spotube.spotube.core.ui.theming.AppTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.Image
import org.koin.compose.koinInject
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.spotube.core.navigation.NavigationState
import org.spotube.spotube.core.navigation.Navigator
import org.spotube.spotube.core.navigation.Routes
import org.spotube.spotube.modules.library.LibraryState
import org.spotube.spotube.modules.library.LibraryTab

/** Home, Search, Library and Create. Settings live in the side menu instead. */
@Composable
internal fun SpottyFlyBottomBar(
    navigator: Navigator,
    navigationState: NavigationState,
    modifier: Modifier = Modifier,
    libraryState: LibraryState = koinInject(),
) {
    val colors = MillenniumTheme.colors
    val current = navigationState.topLevelRoute
    val ui = LocalSpottyFly.current
    // The Library tab always returns to SpottyFly's own list.
    fun showOwnLibrary() {
        ui?.standardLibrary = false
        libraryState.onTabSelected(LibraryTab.Playlists)
    }
    val calm = LocalCalm.current
    val glass = if (calm != null && glassOn(GlassArea.Bars)) Modifier.calmGlass(RoundedCornerShape(0.dp), colors.background, calm.pages) else Modifier.background(colors.background)
    Column(modifier.then(glass)) {
    SpottyFlySpeakerBanner()
    Row(
        modifier = Modifier.fillMaxWidth().navigationBarsPadding()
            .padding(top = 8.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.SpaceAround,
    ) {
        BarItem(stringResource(Res.string.spottyfly_tab_home), SpottyFlyIcons.Home, SpottyFlyIcons.HomeSelected, current == Routes.Home) {
            navigator.navigate(Routes.Home)
        }
        BarItem(stringResource(Res.string.spottyfly_tab_search), SpottyFlyIcons.Search, SpottyFlyIcons.SearchSelected, current == Routes.Search) {
            navigator.navigate(Routes.Search)
        }
        BarItem(stringResource(Res.string.spottyfly_tab_library_short), SpottyFlyIcons.Library, SpottyFlyIcons.LibrarySelected, current == Routes.Library) {
            showOwnLibrary()
            navigator.navigate(Routes.Library)
        }
        // The library screen owns the new-playlist sheet; open it there.
        BarItem(stringResource(Res.string.spottyfly_tab_create), SpottyFlyIcons.Create, SpottyFlyIcons.Create, false) {
            showOwnLibrary()
            navigator.navigate(Routes.Library)
            libraryState.showCreatePlaylist()
        }
    }
    }
}

@Composable
private fun BarItem(
    label: String,
    icon: ImageVector,
    selectedIcon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = MillenniumTheme.colors
    val tint = if (selected) colors.text else colors.muted
    Column(
        modifier = Modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            role = Role.Tab,
            onClick = onClick,
        ).padding(horizontal = 18.dp, vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(if (selected) selectedIcon else icon, label, Modifier.size(24.dp), colorFilter = ColorFilter.tint(tint))
        Spacer(Modifier.height(4.dp))
        BasicText(
            label,
            style = AppTheme.typography.labelSmall.merge(
                TextStyle(color = tint, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            ),
        )
    }
}
