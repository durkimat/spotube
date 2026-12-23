/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.spotube.core.ui.theming.AppTheme
import com.composeunstyled.currentWindowWidthBreakpoint
import org.spotube.millennium.adaptive.WindowBreakpoints
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import co.touchlab.kermit.Logger
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.koin.compose.koinInject
import org.spotube.millennium.theme.MillenniumTheme
import org.spotube.plugin_interfaces.plugin_apis.metadata.user.MetadataUser
import org.spotube.spotube.core.navigation.NavigationCommands
import org.spotube.spotube.core.navigation.Routes
import org.spotube.spotube.core.ui.theming.engine.ThemePackageRepository
import org.spotube.spotube.modules.library.LibraryRepository
import org.spotube.spotube.modules.library.LibraryState
import org.spotube.spotube.modules.library.LibraryTab
import org.spotube.spotube.modules.settings.SettingsRepository
import spotube.composeapp.generated.resources.Res

/** State shared by the SpottyFly chrome. Present only while the SpottyFly interface is in use. */
internal class SpottyFlyUi {
    var menuOpen by mutableStateOf(false)
    var user by mutableStateOf<MetadataUser?>(null)
}

internal val LocalSpottyFly = staticCompositionLocalOf<SpottyFlyUi?> { null }

private const val THEME_ID = "green-room"

/** Wraps the app shell. Wide (tablet and desktop) layouts keep the standard interface. */
@Composable
fun SpottyFlyHost(
    content: @Composable () -> Unit,
) {
    val prefs: SpottyFlyPrefs = koinInject()
    val enabled by prefs.enabled.collectAsState()
    val active = enabled && !(currentWindowWidthBreakpoint() isAtLeast WindowBreakpoints.Expanded)
    val ui = remember { SpottyFlyUi() }
    InstallTheme(prefs, enabled)
    CompositionLocalProvider(LocalSpottyFly provides ui.takeIf { active }) {
        Box(Modifier.fillMaxSize()) {
            content()
            if (active) SideMenu(ui, prefs)
        }
    }
}

@OptIn(ExperimentalResourceApi::class)
@Composable
private fun InstallTheme(prefs: SpottyFlyPrefs, enabled: Boolean) {
    val themes: ThemePackageRepository = koinInject()
    val settings: SettingsRepository = koinInject()
    LaunchedEffect(enabled) {
        if (!enabled || prefs.themeInstalled) return@LaunchedEffect
        try {
            themes.install(themes.prepare(Res.readBytes("files/spottyfly-theme.zip")))
            settings.updateSettings(settings.getCurrentSettings().copy(selectedThemeId = THEME_ID))
            prefs.themeInstalled = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.withTag("SpottyFly").w(e) { "Couldn't apply the bundled theme" }
        }
    }
}

/** The row above Home, Search and Library: the profile picture opens the menu. */
@Composable
internal fun SpottyFlyHeader() {
    val ui = LocalSpottyFly.current ?: return
    val library: LibraryRepository = koinInject()
    LaunchedEffect(Unit) {
        try {
            ui.user = library.currentUser() ?: ui.user
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.withTag("SpottyFly").d(e) { "No profile picture" }
        }
    }
    Row(
        Modifier.fillMaxWidth().background(MillenniumTheme.colors.background).statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Avatar(ui.user, 36, Modifier.clickable { ui.menuOpen = true }.semantics { contentDescription = "Menu" })
    }
}

@Composable
private fun Avatar(user: MetadataUser?, size: Int, modifier: Modifier = Modifier) {
    val name = user?.displayName?.takeIf { it.isNotBlank() } ?: user?.username
    val image = user?.thumbnails?.firstOrNull()?.url
    Box(
        modifier.size(size.dp).clip(CircleShape).background(Color(0xFFC1825F)),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            name?.take(1)?.uppercase() ?: "S",
            style = TextStyle(color = Color.Black, fontSize = (size / 2).sp, fontWeight = FontWeight.Bold),
        )
        if (image != null) AsyncImage(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

@Composable
private fun Label(text: String, size: Int, weight: FontWeight, color: Color = MillenniumTheme.colors.text) {
    BasicText(
        text,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        style = AppTheme.typography.labelSmall.merge(
            TextStyle(color = color, fontSize = size.sp, lineHeight = (size + 6).sp, fontWeight = weight)
        ),
    )
}

/** Everything that is Spotube rather than music lives here. */
@Composable
private fun SideMenu(ui: SpottyFlyUi, prefs: SpottyFlyPrefs) {
    val navigation: NavigationCommands = koinInject()
    val libraryState: LibraryState = koinInject()
    val close = { ui.menuOpen = false }
    fun open(route: Routes) {
        close()
        navigation.navigateTo(route)
    }
    fun openLibrary(tab: LibraryTab) {
        libraryState.onTabSelected(tab)
        open(Routes.Library)
    }
    val backState = rememberNavigationEventState(currentInfo = NavigationEventInfo.None)
    NavigationBackHandler(state = backState, isBackEnabled = ui.menuOpen, onBackCompleted = close)

    AnimatedVisibility(ui.menuOpen, enter = fadeIn(), exit = fadeOut()) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = close,
            )
        )
    }
    AnimatedVisibility(
        ui.menuOpen,
        enter = slideInHorizontally { -it },
        exit = slideOutHorizontally { -it },
    ) {
        Column(
            Modifier.width(300.dp).fillMaxHeight().background(MillenniumTheme.colors.background)
                // Swallow taps on the panel so they don't reach the scrim behind it.
                .clickable(remember { MutableInteractionSource() }, indication = null) {}
                .statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState())
                .padding(vertical = 12.dp),
        ) {
            Row(
                Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Avatar(ui.user, 48)
                Label(ui.user?.displayName ?: ui.user?.username ?: "SpottyFly", 18, FontWeight.Bold)
            }
            Spacer(Modifier.height(12.dp))
            MenuItem("Downloads") { openLibrary(LibraryTab.Downloads) }
            MenuItem("Local files") { openLibrary(LibraryTab.LocalTracks) }
            MenuItem("Devices") { open(Routes.Devices) }
            MenuItem("Jam") { open(Routes.Jam) }
            MenuItem("Plugins and accounts") { open(Routes.Plugins) }
            MenuItem("Appearance") { open(Routes.ThemeSettings) }
            MenuItem("Settings") { open(Routes.Settings) }
            MenuItem("Use the standard interface") {
                close()
                prefs.setEnabled(false)
            }
        }
    }
}

@Composable
private fun MenuItem(title: String, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 14.dp)) {
        Label(title, 16, FontWeight.Medium)
    }
}
