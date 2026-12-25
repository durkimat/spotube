/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.lerp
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
    // Folded, the bar is only Home and Search, as round buttons either side of the mini player.
    val merge = LocalBarMerge.current
    val fold = merge.coerceIn(0f, 1f)
    val folded = fold > 0.5f
    Box(modifier) {
    Box(Modifier.matchParentSize().graphicsLayer { alpha = 1f - fold }.then(glass))
    Column {
    SpottyFlySpeakerBanner()
    Row(
        modifier = Modifier.fillMaxWidth().navigationBarsPadding()
            .padding(top = 8.dp, bottom = 6.dp)
            // Folded, the tabs leave the layout so that they neither show nor take the pill's touches.
            .graphicsLayer { alpha = 1f - fold }
            .then(if (folded) Modifier.layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                layout(placeable.width, placeable.height) {}
            } else Modifier),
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
    if (fold > 0.01f) BoxWithConstraints(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(bottom = 8.dp)
    ) {
        // Each circle sets out from where its tab was.
        val width = maxWidth
        val home = lerp(width / 8, 44.dp, merge)
        val search = lerp(width * 3 / 8, width - 44.dp, merge)
        FoldedButton(
            stringResource(Res.string.spottyfly_tab_home),
            if (current == Routes.Home) SpottyFlyIcons.HomeSelected else SpottyFlyIcons.Home,
            current == Routes.Home, fold, Modifier.offset(x = home - 28.dp),
        ) { navigator.navigate(Routes.Home) }
        FoldedButton(
            stringResource(Res.string.spottyfly_tab_search),
            if (current == Routes.Search) SpottyFlyIcons.SearchSelected else SpottyFlyIcons.Search,
            current == Routes.Search, fold, Modifier.offset(x = search - 28.dp),
        ) { navigator.navigate(Routes.Search) }
    }
    }
}

@Composable
private fun FoldedButton(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    shown: Float,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val colors = MillenniumTheme.colors
    val calm = LocalCalm.current
    Box(
        modifier.size(56.dp)
            .graphicsLayer { alpha = shown }
            .then(
                if (calm != null && glassOn(GlassArea.Bars)) Modifier.calmGlass(RoundedCornerShape(28.dp), colors.raised, calm.pages)
                else Modifier.background(colors.raised, RoundedCornerShape(28.dp))
            )
            .clickable(role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Image(icon, label, Modifier.size(24.dp), colorFilter = ColorFilter.tint(if (selected) colors.text else colors.muted))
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
