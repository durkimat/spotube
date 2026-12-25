/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.unit.Dp
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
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

/** Home, Radio, Library, Create and Search. Settings live in the side menu instead. */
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
    fun create() {
        showOwnLibrary()
        navigator.navigate(Routes.Library)
        libraryState.showCreatePlaylist()
    }
    if (calm != null) {
        CalmTabBar(
            current = current,
            modifier = modifier,
            onHome = { navigator.navigate(Routes.Home) },
            onRadio = { navigator.navigate(Routes.Broadcast) },
            onSearch = { navigator.navigate(Routes.Search) },
            onLibrary = {
                showOwnLibrary()
                navigator.navigate(Routes.Library)
            },
            onCreate = ::create,
        )
        return
    }
    Column(modifier.background(colors.background)) {
        SpottyFlySpeakerBanner()
        Row(
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(top = 8.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.SpaceAround,
        ) {
            BarItem(stringResource(Res.string.spottyfly_tab_home), SpottyFlyIcons.Home, SpottyFlyIcons.HomeSelected, current == Routes.Home) {
                navigator.navigate(Routes.Home)
            }
            BarItem(stringResource(Res.string.spottyfly_tab_radio), SpottyFlyIcons.Radio, SpottyFlyIcons.RadioSelected, current == Routes.Broadcast) {
                navigator.navigate(Routes.Broadcast)
            }
            BarItem(stringResource(Res.string.spottyfly_tab_library_short), SpottyFlyIcons.Library, SpottyFlyIcons.LibrarySelected, current == Routes.Library) {
                showOwnLibrary()
                navigator.navigate(Routes.Library)
            }
            // The library screen owns the new-playlist sheet; open it there.
            BarItem(stringResource(Res.string.spottyfly_tab_create), SpottyFlyIcons.Create, SpottyFlyIcons.Create, false, onClick = ::create)
            BarItem(stringResource(Res.string.spottyfly_tab_search), SpottyFlyIcons.Search, SpottyFlyIcons.SearchSelected, current == Routes.Search) {
                navigator.navigate(Routes.Search)
            }
        }
    }
}

/**
 * The floating tab bar. Folding fades the tabs and brings Home and Search out as buttons either side of
 * the mini player; nothing changes size, so the page above is never laid out again.
 */
@Composable
private fun CalmTabBar(
    current: Any?,
    modifier: Modifier,
    onHome: () -> Unit,
    onRadio: () -> Unit,
    onSearch: () -> Unit,
    onLibrary: () -> Unit,
    onCreate: () -> Unit,
) {
    val merge = LocalBarMerge.current
    val folded by remember(merge) { derivedStateOf { merge() > 0.5f } }
    Column(modifier) {
        SpottyFlySpeakerBanner()
        BoxWithConstraints(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = TabCapsuleLift).height(TabCapsuleHeight)) {
            val width = maxWidth
            Row(
                Modifier.padding(horizontal = CapsuleMargin).fillMaxSize()
                    .graphicsLayer {
                        val fold = merge().coerceIn(0f, 1f)
                        alpha = (1f - fold / 0.6f).coerceIn(0f, 1f)
                        scaleX = 1f - 0.25f * fold
                    }
                    .capsuleGlass().padding(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CalmTab(stringResource(Res.string.spottyfly_tab_home), SpottyFlyIcons.Home, SpottyFlyIcons.HomeSelected, current == Routes.Home, !folded, onHome, travels = true)
                CalmTab(stringResource(Res.string.spottyfly_tab_radio), SpottyFlyIcons.Radio, SpottyFlyIcons.RadioSelected, current == Routes.Broadcast, !folded, onRadio)
                CalmTab(stringResource(Res.string.spottyfly_tab_library_short), SpottyFlyIcons.Library, SpottyFlyIcons.LibrarySelected, current == Routes.Library, !folded, onLibrary)
                CalmTab(stringResource(Res.string.spottyfly_tab_create), SpottyFlyIcons.Create, SpottyFlyIcons.Create, false, !folded, onCreate)
                CalmTab(stringResource(Res.string.spottyfly_tab_search), SpottyFlyIcons.Search, SpottyFlyIcons.SearchSelected, current == Routes.Search, !folded, onSearch, travels = true)
            }
            // Each button sets out from where its tab was.
            val inner = width - CapsuleMargin * 2 - 8.dp
            val end = CapsuleMargin + 28.dp
            FoldedButton(
                stringResource(Res.string.spottyfly_tab_home),
                if (current == Routes.Home) SpottyFlyIcons.HomeSelected else SpottyFlyIcons.Home,
                current == Routes.Home, folded, from = CapsuleMargin + 4.dp + inner / 10, to = end, onClick = onHome,
            )
            FoldedButton(
                stringResource(Res.string.spottyfly_tab_search),
                if (current == Routes.Search) SpottyFlyIcons.SearchSelected else SpottyFlyIcons.Search,
                current == Routes.Search, folded, from = CapsuleMargin + 4.dp + inner * 9 / 10, to = width - end, onClick = onSearch,
            )
        }
    }
}

@Composable
private fun RowScope.CalmTab(
    label: String,
    icon: ImageVector,
    selectedIcon: ImageVector,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    /** Its icon leaves for a button of its own as the bar folds. */
    travels: Boolean = false,
) {
    val colors = MillenniumTheme.colors
    val tint = if (selected) colors.accent else colors.text
    val merge = LocalBarMerge.current
    Column(
        Modifier.weight(1f).fillMaxHeight()
            .then(if (selected) Modifier.background(colors.text.copy(alpha = 0.08f), Capsule) else Modifier)
            // Folded away, a tab must not take the touches meant for the player over it.
            .then(
                if (enabled) Modifier.clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Tab, onClick = onClick)
                else Modifier
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Image(
            if (selected) selectedIcon else icon, label,
            Modifier.size(24.dp).graphicsLayer { if (travels && merge() > 0f) alpha = 0f },
            colorFilter = ColorFilter.tint(tint),
        )
        Spacer(Modifier.height(3.dp))
        BasicText(
            label,
            style = AppTheme.typography.labelSmall.merge(TextStyle(color = tint, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)),
        )
    }
}

@Composable
private fun BoxWithConstraintsScope.FoldedButton(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    enabled: Boolean,
    from: Dp,
    to: Dp,
    onClick: () -> Unit,
) {
    val colors = MillenniumTheme.colors
    val merge = LocalBarMerge.current
    Box(
        Modifier.align(Alignment.CenterStart)
            .graphicsLayer {
                translationX = (from + (to - from) * merge() - 28.dp).toPx()
                // Not there at all while the bar is apart.
                alpha = if (merge() > 0f) 1f else 0f
            }
            .size(56.dp)
            .then(if (enabled) Modifier.clickable(role = Role.Tab, onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        // The glass comes in gradually; the icon is the tab's own, on its way down to the middle.
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = merge().coerceIn(0f, 1f) }.capsuleGlass())
        Image(
            icon, label,
            Modifier.size(24.dp).graphicsLayer { translationY = -IconRise.toPx() * (1f - merge().coerceIn(0f, 1f)) },
            colorFilter = ColorFilter.tint(if (selected) colors.accent else colors.text),
        )
    }
}

/** How far above the middle a tab's icon sits, to leave room for its name. */
private val IconRise = 9.dp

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
        ).padding(horizontal = 12.dp, vertical = 2.dp),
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
