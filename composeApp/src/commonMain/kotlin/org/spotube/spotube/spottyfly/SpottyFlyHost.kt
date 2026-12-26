/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.spotube.modules.settings.SettingsBlock
import org.spotube.spotube.modules.settings.MenuRow
import org.spotube.millennium.composables.MillenniumSwitch
import compose.icons.feathericons.WifiOff
import compose.icons.feathericons.Users
import compose.icons.feathericons.Settings
import compose.icons.feathericons.Repeat
import compose.icons.feathericons.Folder
import compose.icons.FeatherIcons
import org.koin.compose.getKoin
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.Lifecycle
import org.spotube.spotube.core.discovery.rememberLocalNetworkPermissionRequester
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.unit.Dp
import org.jetbrains.compose.resources.stringResource
import spotube.composeapp.generated.resources.*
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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.foundation.LocalOverscrollFactory
import dev.chrisbanes.haze.rememberHazeState
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonPrimitive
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

/** State shared by the SpottyFly chrome. Present only while the SpottyFly interface is in use. */
internal class SpottyFlyUi {
    var menuOpen by mutableStateOf(false)
    /** Shows Spotube's own library screen, for the tools SpottyFly's doesn't repeat. */
    var standardLibrary by mutableStateOf(false)
    var playerOpen by mutableStateOf(false)
    var menuItem by mutableStateOf<SpottyFlyItem?>(null)
    var menuFolder by mutableStateOf<String?>(null)
    var user by mutableStateOf<MetadataUser?>(null)
}

internal val LocalSpottyFly = staticCompositionLocalOf<SpottyFlyUi?> { null }

private const val THEME_ID = "green-room"

/**
 * Where the connection banner sits. Over the full player it drops to the bottom edge, so it
 * doesn't cover the playback controls.
 */
@Composable
internal fun spottyFlyBannerInset(normal: Dp): Dp =
    if (LocalSpottyFly.current?.playerOpen == true) {
        WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    } else {
        normal
    }

/** Tells SpottyFly whether the full player is covering the screen. */
@Composable
internal fun SpottyFlyPlayerState(open: Boolean) {
    val ui = LocalSpottyFly.current ?: return
    SideEffect { ui.playerOpen = open }
}

/** Wraps the app shell. Wide (tablet and desktop) layouts keep the standard interface. */
@Composable
fun SpottyFlyHost(
    content: @Composable () -> Unit,
) {
    val prefs: SpottyFlyPrefs = koinInject()
    val enabled by prefs.enabled.collectAsState()
    val active = enabled && !(currentWindowWidthBreakpoint() isAtLeast WindowBreakpoints.Expanded)
    val ui = remember { SpottyFlyUi() }
    MatchingIcon()
    InstallTheme(prefs, enabled)
    val calm = rememberCalmStyle(active)
    SystemBarIcons(MillenniumTheme.colors.background.luminance() > 0.5f)
    CompositionLocalProvider(
        LocalSpottyFly provides ui.takeIf { active },
        LocalCalm provides calm,
        LocalOverscrollFactory provides if (calm != null) BounceFactory else LocalOverscrollFactory.current,
    ) {
        Box(Modifier.fillMaxSize()) {
            // What the side menu and song menus see through their glass.
            Box(if (calm != null) Modifier.fillMaxSize().hazeSource(calm.app) else Modifier.fillMaxSize(), propagateMinConstraints = true) {
                content()
            }
            if (active) SideMenu(ui, prefs)
            if (active) SpottyFlyItemMenu(ui)
            SpottyFlyNotice()
            SpottyFlyUpdatePrompt()
        }
    }
}

/** The home screen icon follows the theme's accent colour. It changes on leaving, as some phones close the app. */
@Composable
private fun MatchingIcon() {
    val repository: SettingsRepository = koinInject()
    val device = getKoin().getOrNull<SpottyFlyDevice>() ?: return
    val scope = rememberCoroutineScope()
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        scope.launch {
            val settings = repository.getCurrentSettings()
            // Themes without a colour choice get the first, green.
            runCatching { device.wearIcon(settings.themeParameters["${settings.selectedThemeId}.accent"] ?: "green") }
                .onFailure { Logger.withTag("SpottyFly").w(it) { "Couldn't change the icon" } }
        }
    }
}

@OptIn(ExperimentalResourceApi::class)
@Composable
private fun InstallTheme(prefs: SpottyFlyPrefs, enabled: Boolean) {
    val themes: ThemePackageRepository = koinInject()
    val settings: SettingsRepository = koinInject()
    LaunchedEffect(enabled) {
        // Added to the theme list only; picking it is up to the user.
        if (!enabled || prefs.calmVersion >= CALM_THEME_VERSION) return@LaunchedEffect
        try {
            // An older copy is replaced, but one the user removed stays removed.
            val wanted = prefs.calmVersion == 0 ||
                withTimeoutOrNull(10_000) { themes.installed.first { list -> list.any { it.id == CALM_THEME_ID } } } != null
            if (wanted) themes.install(themes.prepare(Res.readBytes("files/spottyfly-calm.zip")))
            prefs.calmVersion = CALM_THEME_VERSION
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.withTag("SpottyFly").w(e) { "Couldn't add the Calm Glass theme" }
        }
    }
    // Home servers and speakers are unreachable on Android 17 without it, so it is asked for once at the start.
    val askForNetwork = rememberLocalNetworkPermissionRequester()
    LaunchedEffect(enabled) {
        if (enabled && !prefs.askedForNetwork) {
            prefs.askedForNetwork = true
            askForNetwork()
        }
    }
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

@Composable
private fun rememberCalmStyle(active: Boolean): CalmStyle? {
    val repository: SettingsRepository = koinInject()
    val themes: ThemePackageRepository = koinInject()
    val pages = rememberHazeState()
    val app = rememberHazeState()
    val settings by remember(repository) { repository.userSettings }.collectAsState(null)
    val installed by themes.installed.collectAsState()
    val current = settings ?: return null
    if (!active || current.selectedThemeId != CALM_THEME_ID) return null
    // The theme file holds the defaults; the user's choices override them.
    val declared = installed.firstOrNull { it.id == CALM_THEME_ID }?.doc?.parameters ?: return null
    fun value(name: String): String? =
        current.themeParameters["$CALM_THEME_ID.$name"] ?: (declared[name]?.default as? JsonPrimitive)?.content
    val clarity = ((value("glass")?.toFloatOrNull() ?: 75f) / 100f).coerceIn(0f, 1f)
    val bend = ((value("bend")?.toFloatOrNull() ?: 0f) / 100f).coerceIn(0f, 1f)
    val areas = GlassArea.entries.filter { value(it.setting) == "true" }.toSet()
    val merge = value("mergeBars") == "true"
    return remember(clarity, bend, areas, pages, app, merge) { CalmStyle(clarity, bend, areas, pages, app, merge) }
}

/** The profile picture at the top left of the main tabs; tapping it opens the menu. */
@Composable
internal fun SpottyFlyMenuAvatar() {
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
    val menu = stringResource(Res.string.spottyfly_menu)
    Avatar(ui.user, 36, Modifier.clickable { ui.menuOpen = true }.semantics { contentDescription = menu })
}

/** The row above Search and Library. */
@Composable
internal fun SpottyFlyHeader(title: String? = null) {
    val ui = LocalSpottyFly.current ?: return
    Row(
        Modifier.fillMaxWidth().background(MillenniumTheme.colors.background).statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SpottyFlyMenuAvatar()
        if (title != null) Label(title, 22, FontWeight.ExtraBold)
    }
}

@Composable
internal fun Avatar(user: MetadataUser?, size: Int, modifier: Modifier = Modifier) {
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
internal fun Label(text: String, size: Int, weight: FontWeight, color: Color = MillenniumTheme.colors.text) {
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
            Modifier.width(300.dp).fillMaxHeight().then(
                if (glassOn(GlassArea.SideMenu)) Modifier.calmGlass(RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp), MillenniumTheme.colors.background, LocalCalm.current!!.app, panel = true)
                else Modifier.background(MillenniumTheme.colors.background)
            )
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
            val offlineMode by prefs.offline.collectAsState()
            val switchOffline = {
                close()
                prefs.setOffline(!offlineMode)
            }
            SettingsBlock(listOf {
                MenuRow(
                    FeatherIcons.WifiOff, stringResource(Res.string.spottyfly_offline_mode),
                    stringResource(Res.string.spottyfly_menu_about_offline), 0,
                    trailing = { MillenniumSwitch(checked = offlineMode, onCheckedChange = { switchOffline() }) },
                    onClick = switchOffline,
                )
            })
            SettingsBlock(listOf({
                MenuRow(
                    FeatherIcons.Folder, stringResource(Res.string.spottyfly_local_files),
                    stringResource(Res.string.spottyfly_menu_about_local), 2,
                ) { openLibrary(LibraryTab.LocalTracks) }
            }, {
                MenuRow(
                    FeatherIcons.Repeat, stringResource(Res.string.spottyfly_import_export),
                    stringResource(Res.string.spottyfly_menu_about_import), 4,
                ) {
                    ui.standardLibrary = true
                    openLibrary(LibraryTab.Playlists)
                }
            }))
            SettingsBlock(listOf({
                MenuRow(
                    FeatherIcons.Users, stringResource(Res.string.spottyfly_jam),
                    stringResource(Res.string.spottyfly_settings_about_jam), 6,
                ) { open(Routes.Jam) }
            }, {
                MenuRow(
                    FeatherIcons.Settings, stringResource(Res.string.spottyfly_settings),
                    stringResource(Res.string.spottyfly_menu_about_settings), 8,
                ) { open(Routes.Settings) }
            }))
        }
    }
}

/** A short message near the bottom of the screen, above the player. */
@Composable
private fun SpottyFlyNotice(radio: SpottyFlyRadio = koinInject()) {
    val notice by radio.notice.collectAsState()
    val text = notice ?: return
    Box(
        Modifier.fillMaxSize().navigationBarsPadding().padding(start = 24.dp, end = 24.dp, bottom = 148.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        BasicText(
            text,
            Modifier.clip(RoundedCornerShape(8.dp)).background(Color.White).padding(horizontal = 16.dp, vertical = 10.dp),
            style = TextStyle(color = Color.Black, fontSize = 13.sp, fontWeight = FontWeight.Medium),
        )
    }
}
