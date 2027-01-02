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

import org.spotube.spotube.spottyfly.SpottyFlyAiFields
import org.spotube.spotube.spottyfly.SpottyFlyAi
import spotube.composeapp.generated.resources.spottyfly_plugins_services
import org.spotube.spotube.spottyfly.DISCOVERY_OFFERED
import org.spotube.spotube.spottyfly.SpottyFlyPluginSwitch
import org.spotube.spotube.spottyfly.spottyFlyIncluded
import androidx.compose.runtime.saveable.rememberSaveable
import org.spotube.spotube.spottyfly.FilterChip
import org.spotube.spotube.spottyfly.SpottyFlyTabs
import org.spotube.spotube.spottyfly.SpottyFlyServices
import org.spotube.spotube.spottyfly.SpottyFlyTailnetFields
import org.spotube.spotube.spottyfly.SpottyFlyTailnet
import org.spotube.spotube.spottyfly.LocalSpottyFly
import org.spotube.spotube.modules.settings.SpottyFlyPageHeader
import org.spotube.spotube.core.navigation.NavigationCommands
import androidx.compose.foundation.layout.statusBarsPadding
import org.spotube.millennium.composables.MillenniumCircularProgress
import org.spotube.millennium.composables.MillenniumDotsLoader
import org.spotube.millennium.composables.MillenniumSpokeSpinner
import org.spotube.millennium.composables.MillenniumButton
import org.spotube.millennium.composables.MillenniumButtonStyle
import org.spotube.spotube.core.ui.theming.AppIcon
import org.spotube.millennium.composables.MillenniumSeparator
import org.spotube.millennium.composables.MillenniumSegmentedButton
import org.spotube.millennium.composables.MillenniumSegmentedButtonDefaults
import org.spotube.millennium.composables.MillenniumSegmentedButtonRow
import org.spotube.millennium.composables.MillenniumTextField
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.selection.SelectionContainer
import org.spotube.spotube.spottyfly.SpottyFlyMarkdown
import spotube.composeapp.generated.resources.spottyfly_tab_order
import spotube.composeapp.generated.resources.spottyfly_welcome_plugins
import spotube.composeapp.generated.resources.spottyfly_tab_services
import spotube.composeapp.generated.resources.plugin_support_unavailable
import spotube.composeapp.generated.resources.plugin_action_login
import spotube.composeapp.generated.resources.plugin_action_logout
import spotube.composeapp.generated.resources.plugin_action_support
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import org.spotube.spotube.modules.plugin.components.DiscoverPluginCard
import org.spotube.spotube.modules.plugin.components.GelIconTile
import org.spotube.spotube.modules.plugin.components.PluginListPanel
import org.spotube.spotube.modules.plugin.components.PluginRowSeparator
import org.spotube.spotube.modules.plugin.components.PluginSectionHeader
import org.spotube.spotube.resources.iconsax.IconsaxHeart
import spotube.composeapp.generated.resources.plugin_defaults_title
import spotube.composeapp.generated.resources.plugin_installed_title
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import org.spotube.spotube.core.ui.component.verticalScrollbar
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState

import org.spotube.spotube.core.ui.theming.AppTheme
import org.spotube.spotube.modules.tutorial.LocalPluginTutorialController
import org.spotube.spotube.modules.tutorial.PluginTutorialStep
import org.spotube.spotube.modules.tutorial.PluginTutorialTarget
import org.spotube.spotube.modules.tutorial.findFeaturedPluginIndex
import org.spotube.spotube.modules.tutorial.pluginTutorialTarget

import com.composeunstyled.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.spotube.spotube.PlatformType
import org.spotube.spotube.core.ui.component.AdaptiveDialogBottomSheet
import org.spotube.spotube.core.ui.component.AdaptiveDropdownBottomSheet
import org.spotube.spotube.core.ui.component.AdaptiveMenuItem
import org.spotube.spotube.core.ui.component.ApplicationMainBar
import org.spotube.spotube.core.ui.component.HeaderDisplayMode
import org.spotube.spotube.getPlatform
import org.spotube.spotube.modules.plugin.components.DefaultAbilityPluginList
import org.spotube.spotube.modules.plugin.components.PluginCard
import org.spotube.spotube.modules.plugin.components.PluginDialogActions
import org.spotube.spotube.modules.plugin.components.PluginDialogBody
import org.spotube.spotube.modules.plugin.components.PluginDialogTitle
import org.spotube.spotube.modules.plugin.components.PluginIconTile
import org.spotube.spotube.modules.plugin.components.PluginLogoTile
import org.spotube.spotube.modules.plugin.components.PluginPanel
import org.spotube.spotube.modules.plugin.components.PluginPill
import org.spotube.spotube.resources.iconsax.IconsaxBoxAdd
import org.spotube.spotube.resources.iconsax.User
import compose.icons.FeatherIcons
import compose.icons.feathericons.ChevronRight
import spotube.composeapp.generated.resources.plugin_install_sheet_subtitle
import spotube.composeapp.generated.resources.plugin_install_file_hint
import spotube.composeapp.generated.resources.plugin_install_or
import spotube.composeapp.generated.resources.plugin_info_dialog_title
import spotube.composeapp.generated.resources.plugin_version_label
import org.spotube.spotube.modules.plugin.components.PluginInstallDialog
import org.spotube.spotube.modules.plugin.components.PluginPermissionDialog
import org.spotube.spotube.modules.plugin.components.abilityIcon
import org.spotube.spotube.modules.plugin.components.accentColor
import org.spotube.spotube.modules.plugin.components.displayLabel
import org.spotube.spotube.modules.shell.LocalAppShellBottomInset
import org.spotube.spotube.openUrlInBrowser
import org.spotube.spotube.resources.iconsax.Iconsax
import org.spotube.spotube.resources.iconsax.IconsaxAdd
import org.spotube.spotube.resources.iconsax.IconsaxArrowDown4
import org.spotube.spotube.resources.iconsax.IconsaxBox
import org.spotube.spotube.resources.iconsax.IconsaxEdit
import org.spotube.spotube.resources.iconsax.IconsaxExportArrowBulk
import org.spotube.spotube.resources.iconsax.IconsaxImportArrow2Bulk
import org.spotube.spotube.resources.iconsax.IconsaxLink
import io.github.vinceglb.filekit.dialogs.FileKitType
import io.github.vinceglb.filekit.dialogs.compose.rememberFilePickerLauncher
import okio.Path
import kotlinx.coroutines.flow.collect
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.compose.koinInject
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import org.spotube.spotube.spottyfly.SpottyFlyHolyArrs
import org.spotube.spotube.spottyfly.SpottyFlyHolyArrsFields
import org.spotube.spotube.spottyfly.SpottyFlyShelfFields
import org.spotube.spotube.spottyfly.SpottyFlyStatusCard
import org.spotube.spotube.spottyfly.SpottyFlyAppleFields
import org.spotube.spotube.spottyfly.SpottyFlyPodcastIndex
import org.spotube.spotube.spottyfly.SpottyFlyPodcastIndexFields
import org.spotube.spotube.modules.plugin.APPLE_PODCASTS_PLUGIN
import org.spotube.spotube.modules.plugin.PODCAST_INDEX_PLUGIN
import org.spotube.spotube.spottyfly.SpottyFlyAudiobookshelf
import org.spotube.spotube.spottyfly.SpottyFlyPrefs
import org.spotube.spotube.spottyfly.SpottyFlyAssistantFields
import org.spotube.spotube.modules.settings.components.SettingCardItem
import spotube.composeapp.generated.resources.spottyfly_assistant_speakers
import spotube.composeapp.generated.resources.spottyfly_assistant_speakers_help
import spotube.composeapp.generated.resources.Res
import spotube.composeapp.generated.resources.plugin_info_abilities
import spotube.composeapp.generated.resources.plugin_info_api_version
import spotube.composeapp.generated.resources.plugin_info_capabilities
import spotube.composeapp.generated.resources.plugin_info_cookie_domains
import spotube.composeapp.generated.resources.plugin_info_contact
import spotube.composeapp.generated.resources.plugin_info_label_format
import spotube.composeapp.generated.resources.plugin_info_license
import spotube.composeapp.generated.resources.plugin_info_report_bugs
import spotube.composeapp.generated.resources.plugin_info_repository
import spotube.composeapp.generated.resources.common_close
import spotube.composeapp.generated.resources.plugin_action_remove
import spotube.composeapp.generated.resources.welcome_plugins_title
import spotube.composeapp.generated.resources.welcome_plugins_setup_guide
import spotube.composeapp.generated.resources.welcome_plugins_discover
import spotube.composeapp.generated.resources.welcome_plugins_retry
import spotube.composeapp.generated.resources.welcome_plugins_more
import spotube.composeapp.generated.resources.welcome_plugins_discovery_empty
import spotube.composeapp.generated.resources.welcome_plugins_discovery_error
import spotube.composeapp.generated.resources.welcome_plugins_sources
import spotube.composeapp.generated.resources.plugin_action_download
import spotube.composeapp.generated.resources.plugin_action_install_from_file
import spotube.composeapp.generated.resources.plugin_empty_subtitle
import spotube.composeapp.generated.resources.plugin_empty_title
import spotube.composeapp.generated.resources.plugin_error_download_failed
import spotube.composeapp.generated.resources.plugin_error_enter_url
import spotube.composeapp.generated.resources.plugin_error_url_scheme
import spotube.composeapp.generated.resources.plugin_install_section_title
import spotube.composeapp.generated.resources.plugin_installed_plugins_count
import spotube.composeapp.generated.resources.plugin_screen_title
import spotube.composeapp.generated.resources.plugin_section_install
import spotube.composeapp.generated.resources.plugin_section_url_title
import spotube.composeapp.generated.resources.plugin_url_placeholder
import org.koin.mp.KoinPlatform
import org.spotube.spotube.spottyfly.SpottyFlyBackup
import org.spotube.spotube.spottyfly.SpottyFlyBackupRows
import org.spotube.spotube.spottyfly.SpottyFlyRecommendedRows
import spotube.composeapp.generated.resources.spottyfly_recommended
import spotube.composeapp.generated.resources.settings_plugins_action_change
import spotube.composeapp.generated.resources.settings_plugins_action_select
import spotube.composeapp.generated.resources.settings_plugins_default_ability_title
import spotube.composeapp.generated.resources.settings_plugins_no_plugins
import spotube.composeapp.generated.resources.settings_plugins_no_selection
import spotube.composeapp.generated.resources.settings_plugins_plugin_content_description

private const val FOLD_INSTALLED = "plugins_installed"
private const val FOLD_DISCOVER = "plugins_discover"
private const val FOLD_RECOMMENDED = "plugins_recommended"

internal fun PluginEntry.isMusicAssistant() =
    name.contains("Music Assistant", ignoreCase = true) || repository.contains("plugin-music-assistant")

@Composable
private fun SpottyFlyAssistantSheet(onDismiss: () -> Unit) {
    AdaptiveDialogBottomSheet(
        onDismiss = onDismiss,
        title = { PluginDialogTitle(stringResource(Res.string.spottyfly_assistant_speakers)) },
        dialogTitle = stringResource(Res.string.spottyfly_assistant_speakers),
        actions = {
            PluginDialogActions(
                secondaryLabel = stringResource(Res.string.common_close),
                onSecondary = onDismiss)
        }) {
        PluginDialogBody { PluginPanel { SpottyFlyAssistantFields() } }
    }
}

@Composable
fun PluginScreen(
    viewModel: PluginViewModel = koinViewModel(),
    onboarding: Boolean = false) {
    Column(modifier = Modifier.fillMaxSize()) {
        if (!onboarding) {
            if (LocalSpottyFly.current != null) {
                val navigation: NavigationCommands = koinInject()
                SpottyFlyPageHeader(stringResource(Res.string.plugin_screen_title), Modifier.statusBarsPadding()) {
                    navigation.pop()
                }
            } else ApplicationMainBar(title = { Text(stringResource(Res.string.plugin_screen_title)) })
        }
        PluginScreenContent(
            viewModel = viewModel,
            onboarding = onboarding,
            modifier = Modifier.weight(1f))
    }
}

/**
 * The plugin management UI without its own scaffold / app bar, so it can be embedded
 * as a tab in the large-screen settings layout as well as hosted by [PluginScreen].
 */
@Composable
internal fun PluginScreenContent(
    viewModel: PluginViewModel,
    onboarding: Boolean = false,
    modifier: Modifier = Modifier) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val shellBottomInset = LocalAppShellBottomInset.current
    val tutorialController = if (onboarding) null else LocalPluginTutorialController.current
    val tutorialState = tutorialController?.uiState?.collectAsStateWithLifecycle()?.value

    val hasOpenDialog = (uiState as? PluginUiState.Data)?.let { data ->
        data.pendingPlugin != null ||
            data.showPluginInfo != null ||
            data.installDialogRepo != null ||
            data.showInstallSheet
    } ?: false
    LaunchedEffect(tutorialController, hasOpenDialog) {
        tutorialController?.setPausedForDialog(hasOpenDialog)
    }
    DisposableEffect(tutorialController) {
        onDispose { tutorialController?.setPausedForDialog(false) }
    }

    val platform = remember { getPlatform() }
    val launcher = rememberFilePickerLauncher(
        type = FileKitType.File(
            extensions = if (platform.type == PlatformType.Android) listOf() else listOf("smplug")
        ),
        onError = { error -> viewModel.onFilePickerError(error) }
    ) { file ->
        viewModel.onFileSelected(file)
    }

    // SpottyFly: sections fold, except on the welcome pages and while the tutorial points at them.
    val prefs: SpottyFlyPrefs = koinInject()
    val folds by prefs.folds.collectAsStateWithLifecycle()
    val unfolded = onboarding || tutorialState?.step != null
    // SpottyFly: two tabs, each service listed once, on the welcome pages and under the tutorial too.
    val tabbed = LocalSpottyFly.current != null
    var ordering by rememberSaveable { mutableStateOf(false) }
    // The tutorial is shown the tab its step points at.
    val tutorialStep = tutorialState?.step
    LaunchedEffect(tutorialStep) {
        if (tutorialStep != null) ordering = tutorialStep == PluginTutorialStep.SELECT_DEFAULTS
    }
    val installedOpen = unfolded || FOLD_INSTALLED !in folds
    val discoverOpen = FOLD_DISCOVER in folds || if (tabbed) {
        tutorialStep == PluginTutorialStep.DISCOVER_AND_INSTALL
    } else unfolded
    val recommendedOpen = unfolded || FOLD_RECOMMENDED !in folds
    var assistantShown by remember { mutableStateOf(false) }
    if (assistantShown) SpottyFlyAssistantSheet { assistantShown = false }
    var holyArrsShown by remember { mutableStateOf(false) }
    val holyArrs: SpottyFlyHolyArrs = koinInject()
    val holyArrsReady = holyArrs.account.collectAsStateWithLifecycle().value.ready
    // SpottyFly: Audiobookshelf is set up the same way.
    var shelfShown by remember { mutableStateOf(false) }
    val shelf: SpottyFlyAudiobookshelf = koinInject()
    val shelfReady = shelf.account.collectAsStateWithLifecycle().value.signedIn
    if (shelfShown) PluginInfoDialog(
        plugin = AUDIOBOOKSHELF_PLUGIN,
        cookieDomains = emptyList(),
        logoPath = null,
        supportText = null,
        isLoadingSupport = false,
        onRemove = null,
        account = PluginAuthState(requiresAuth = shelfReady, isLoggedIn = true),
        onAccount = { shelf.signOut() },
        onDismiss = { shelfShown = false })

    if (holyArrsShown) PluginInfoDialog(
        plugin = HOLYARRS_PLUGIN,
        cookieDomains = emptyList(),
        logoPath = null,
        supportText = null,
        isLoadingSupport = false,
        onRemove = null,
        // Its own fields sign in, so there is only ever signing out to offer.
        account = PluginAuthState(requiresAuth = holyArrsReady, isLoggedIn = true),
        onAccount = { holyArrs.disconnect() },
        onDismiss = { holyArrsShown = false })

    // SpottyFly: and Tailscale.
    var tailscaleShown by remember { mutableStateOf(false) }
    val tailnet: SpottyFlyTailnet = koinInject()
    val tailnetJoined by tailnet.joined.collectAsStateWithLifecycle()
    if (tailscaleShown) PluginInfoDialog(
        plugin = TAILSCALE_PLUGIN,
        cookieDomains = emptyList(),
        logoPath = null,
        supportText = null,
        isLoadingSupport = false,
        onRemove = null,
        // Its own fields join and leave.
        account = null,
        onAccount = {},
        onDismiss = { tailscaleShown = false })

    // SpottyFly: and the AI DJ.
    var aiDjShown by remember { mutableStateOf(false) }
    val aiDjReady = koinInject<SpottyFlyAi>().account.collectAsStateWithLifecycle().value.ready
    if (aiDjShown) PluginInfoDialog(
        plugin = AI_DJ_PLUGIN,
        cookieDomains = emptyList(),
        logoPath = null,
        supportText = null,
        isLoadingSupport = false,
        onRemove = null,
        // Its own fields take the key.
        account = null,
        onAccount = {},
        onDismiss = { aiDjShown = false })

    // SpottyFly: and the podcast directories.
    var podcastPage by remember { mutableStateOf<PluginEntry?>(null) }
    val podcastIndex: SpottyFlyPodcastIndex = koinInject()
    val indexReady = podcastIndex.account.collectAsStateWithLifecycle().value.ready
    podcastPage?.let { page ->
        PluginInfoDialog(
            plugin = page,
            cookieDomains = emptyList(),
            logoPath = null,
            supportText = null,
            isLoadingSupport = false,
            onRemove = null,
            // Its own fields take the key, so there is only ever removing it to offer.
            account = PluginAuthState(requiresAuth = page.id == PODCAST_INDEX_PLUGIN.id && indexReady, isLoggedIn = true),
            onAccount = { podcastIndex.disconnect() },
            onDismiss = { podcastPage = null })
    }

    val state = uiState
    if (state is PluginUiState.Data) {
        if (state.installDialogRepo != null) {
            val repo = state.installDialogRepo
            PluginInstallDialog(
                repo = repo,
                releases = state.releases,
                isLoadingReleases = state.isLoadingReleases,
                isDownloadingRelease = state.discover.installingRepoId == repo.id,
                downloadError = state.installDialogError,
                pendingPlugin = state.pendingPlugin,
                pendingPluginLogoPath = state.pendingPluginLogoPath,
                isConfirmingInstall = state.isConfirmingInstall,
                onDismiss = { viewModel.dismissInstallDialog() },
                onInstallRelease = { release -> viewModel.installPlugin(release, repo.id) },
                onConfirmInstall = { viewModel.confirmInstall() }
            )
        } else {
            state.pendingPlugin?.let { pending ->
                PluginPermissionDialog(
                    pluginInfo = pending.entry,
                    title = pending.title,
                    message = pending.message,
                    confirmLabel = pending.confirmLabel,
                    existingPlugin = pending.existingEntry,
                    permissions = pending.permissions,
                    logoPath = state.pendingPluginLogoPath,
                    onConfirm = if (pending.kind != PluginManager.InstallPromptKind.INFO && pending.confirmLabel != null) {
                        { viewModel.confirmInstall() }
                    } else {
                        null
                    },
                    isConfirming = state.isConfirmingInstall,
                    onDismiss = { viewModel.dismissInstall() }
                )
            }
        }

        state.showPluginInfo?.let { plugin ->
            PluginInfoDialog(
                plugin = plugin,
                cookieDomains = state.pluginInfoCookieDomains,
                logoPath = state.pluginInfoLogoPath,
                supportText = state.supportText,
                isLoadingSupport = state.isLoadingSupport,
                onRemove = if (state.pluginInfoRemovable && !spottyFlyIncluded(plugin.id)) viewModel::removeShownPlugin else null,
                account = state.plugins.firstOrNull { it.plugin.id == plugin.id }?.authState,
                onAccount = { signedIn ->
                    // Closed first, so the sign-in page isn't hidden behind this sheet.
                    viewModel.dismissPluginInfo()
                    if (signedIn) viewModel.logout(plugin) else viewModel.login(plugin)
                },
                onDismiss = { viewModel.dismissPluginInfo() }
            )
        }

        if (state.showInstallSheet) {
            InstallSheet(
                urlInput = state.urlInput,
                urlError = state.urlError,
                isLoadingUrl = state.isLoadingUrl,
                isPreparingFile = state.isPreparingFile,
                fileError = state.installFileError,
                onUrlChange = { viewModel.onUrlInputChange(it) },
                onSubmitUrl = { viewModel.submitUrl() },
                onPickFile = {
                    viewModel.clearInstallFileError()
                    launcher.launch()
                },
                onDismiss = { viewModel.dismissInstallSheet() }
            )
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        when (val data = uiState) {
            is PluginUiState.Loading -> {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) { MillenniumCircularProgress(size = 40.dp) }
            }

            is PluginUiState.Data -> {
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val horizontalPadding = if (maxWidth < 600.dp) 12.dp else 20.dp
                    // Community plugins sit two to a row once each card gets ~340dp.
                    val discoverColumns = if (maxWidth.coerceAtMost(1280.dp) - horizontalPadding * 2 >= 700.dp) 2 else 1
                    val discoverListState = rememberLazyListState()
                    Column(Modifier.widthIn(max = 1280.dp).fillMaxWidth().align(Alignment.TopCenter)) {
                    val pageTabs = @Composable {
                        SpottyFlyTabs {
                            item { FilterChip(stringResource(Res.string.spottyfly_tab_services), !ordering) { ordering = false } }
                            item { FilterChip(stringResource(Res.string.spottyfly_tab_order), ordering) { ordering = true } }
                        }
                    }
                    // On the welcome page they come after its heading.
                    if (tabbed && !onboarding) pageTabs()
                    LazyColumn(
                        state = discoverListState,
                        modifier = Modifier.fillMaxWidth().weight(1f).verticalScrollbar(discoverListState),
                        contentPadding = PaddingValues(
                            start = horizontalPadding,
                            end = horizontalPadding,
                            top = 8.dp,
                            bottom = 24.dp + shellBottomInset
                        ),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (onboarding) {
                            item {
                                Column(
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 16.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        stringResource(Res.string.welcome_plugins_title),
                                        style = AppTheme.typography.headlineMedium,
                                        fontWeight = FontWeight.SemiBold)
                                    Text(
                                        stringResource(
                                            if (tabbed) Res.string.spottyfly_welcome_plugins
                                            else Res.string.welcome_plugins_setup_guide),
                                        style = AppTheme.typography.bodyMedium,
                                        color = AppTheme.colors.onSurfaceVariant)
                                }
                            }
                            // SpottyFly: the same tabs as in Settings, and restoring for someone on a new phone.
                            if (tabbed) item { pageTabs() }
                            if (tabbed && !ordering) item {
                                KoinPlatform.getKoin().getOrNull<SpottyFlyBackup>()?.let { backup ->
                                    PluginListPanel { SpottyFlyBackupRows(backup, restoreOnly = true) }
                                }
                            }
                            if (!tabbed) item {
                                MillenniumSegmentedButtonRow {
                                    MillenniumSegmentedButton(
                                        selected = data.onboardingDiscover,
                                        onClick = { viewModel.showOnboardingDiscovery(true) },
                                        shape = MillenniumSegmentedButtonDefaults.itemShape(0, 2)) {
                                        Text(stringResource(Res.string.spottyfly_plugins_services))
                                    }
                                    MillenniumSegmentedButton(
                                        selected = !data.onboardingDiscover,
                                        onClick = { viewModel.showOnboardingDiscovery(false) },
                                        shape = MillenniumSegmentedButtonDefaults.itemShape(1, 2)) {
                                        Text(stringResource(Res.string.welcome_plugins_sources))
                                    }
                                }
                            }
                        }
                        if (tabbed) item(key = if (ordering) "order" else "services") {
                            if (ordering) DefaultAbilityPluginList(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .let { if (!onboarding) it.pluginTutorialTarget(PluginTutorialTarget.DEFAULT_PLUGINS_SECTION) else it },
                                unfolded = tutorialStep != null,
                                selections = data.abilitySelections,
                                installed = data.plugins,
                                onSelected = viewModel::selectPlugin,
                                onLogin = viewModel::login,
                                onLogout = viewModel::logout,
                                onConfigure = viewModel::configurePlugin,
                                onPodcasts = { podcastPage = it },
                                orderOnly = true)
                            else SpottyFlyServices(
                                installed = data.plugins,
                                taken = data.abilitySelections.filter { it.selectedPlugin != null }.map { it.ability }.toSet(),
                                onSetUp = { plugin, ability ->
                                    if (ability != null) viewModel.selectPlugin(ability, plugin)
                                    viewModel.login(plugin)
                                },
                                onOpen = viewModel::showPluginInfo,
                                onHolyArrs = { holyArrsShown = true },
                                onShelf = { shelfShown = true },
                                onPodcasts = { podcastPage = it },
                                onTailscale = { tailscaleShown = true },
                                onAiDj = { aiDjShown = true },
                                onSpeakers = { assistantShown = true },
                                onInstall = { viewModel.showInstallSheet() },
                                installModifier = if (!onboarding) {
                                    Modifier.pluginTutorialTarget(PluginTutorialTarget.INSTALL_PLUGIN_BUTTON)
                                } else Modifier)
                        }
                        // SpottyFly: the plugins it is usually used with, one tap away.
                        if (!tabbed && (!onboarding || data.onboardingDiscover)) {
                            item {
                                PluginSectionHeader(
                                    title = stringResource(Res.string.spottyfly_recommended),
                                    open = recommendedOpen,
                                    onToggle = if (onboarding) null else ({ prefs.toggleFold(FOLD_RECOMMENDED) }))
                            }
                            if (recommendedOpen) item {
                                PluginListPanel {
                                    SpottyFlyRecommendedRows(
                                        installed = data.plugins,
                                        taken = data.abilitySelections.filter { it.selectedPlugin != null }.map { it.ability }.toSet(),
                                        onSetUp = { plugin, ability ->
                                            if (ability != null) viewModel.selectPlugin(ability, plugin)
                                            viewModel.login(plugin)
                                        },
                                        onHolyArrs = { holyArrsShown = true },
                                        onShelf = { shelfShown = true },
                                        onPodcastIndex = { podcastPage = PODCAST_INDEX_PLUGIN },
                                        onTailscale = { tailscaleShown = true },
                                        onOpen = viewModel::showPluginInfo)
                                    // Someone setting up a new phone may have all of this saved already.
                                    val backup = if (onboarding) KoinPlatform.getKoin().getOrNull<SpottyFlyBackup>() else null
                                    if (backup != null) {
                                        PluginRowSeparator()
                                        SpottyFlyBackupRows(backup, restoreOnly = true)
                                    }
                                }
                            }
                        }
                        if (!tabbed && (!onboarding || !data.onboardingDiscover)) {
                            item {
                                PluginSectionHeader(title = stringResource(Res.string.plugin_defaults_title))
                            }
                            item {
                                DefaultAbilityPluginList(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .let { if (!onboarding) it.pluginTutorialTarget(PluginTutorialTarget.DEFAULT_PLUGINS_SECTION) else it },
                                    selections = data.abilitySelections,
                                    installed = data.plugins,
                                    onSelected = { ability, plugin ->
                                        viewModel.selectPlugin(ability, plugin)
                                    },
                                    onLogin = viewModel::login,
                                    onLogout = viewModel::logout,
                                    onConfigure = viewModel::configurePlugin,
                                    unfolded = unfolded,
                                    onAudiobooks = { shelfShown = true },
                                    onPodcasts = { podcastPage = it },
                                    onTailscale = { tailscaleShown = true })
                            }

                            item {
                                PluginSectionHeader(
                                    title = stringResource(Res.string.plugin_installed_title),
                                    open = installedOpen,
                                    onToggle = { prefs.toggleFold(FOLD_INSTALLED) },
                                    action = {
                                        MillenniumButton(
                                            onClick = { viewModel.showInstallSheet() },
                                            modifier = if (!onboarding) {
                                                Modifier.pluginTutorialTarget(PluginTutorialTarget.INSTALL_PLUGIN_BUTTON)
                                            } else {
                                                Modifier
                                            }) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                AppIcon(
                                                    Iconsax.IconsaxAdd,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp))
                                                Text(stringResource(Res.string.plugin_section_install))
                                            }
                                        }
                                    })
                            }

                            if (installedOpen) item {
                                PluginListPanel {
                                    if (data.plugins.isEmpty() && !holyArrsReady && !shelfReady && !tailnetJoined) {
                                        Column(
                                            modifier = Modifier.fillMaxWidth().padding(vertical = 36.dp, horizontal = 16.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            GelIconTile(Iconsax.IconsaxBox, size = 56.dp)
                                            Text(
                                                stringResource(Res.string.plugin_empty_title),
                                                style = AppTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold)
                                            Text(
                                                stringResource(Res.string.plugin_empty_subtitle),
                                                style = AppTheme.typography.bodySmall,
                                                color = AppTheme.colors.onSurfaceVariant)
                                        }
                                    }
                                    if (holyArrsReady) PluginCard(
                                        item = PluginListItem(
                                            plugin = HOLYARRS_PLUGIN,
                                            isSelected = false,
                                            authState = PluginAuthState(),
                                            logoPath = null,
                                            isBuiltIn = true),
                                        onInfo = { holyArrsShown = true },
                                        onRemove = {})
                                    if (shelfReady) {
                                        if (holyArrsReady) PluginRowSeparator()
                                        PluginCard(
                                            item = PluginListItem(
                                                plugin = AUDIOBOOKSHELF_PLUGIN,
                                                isSelected = false,
                                                authState = PluginAuthState(),
                                                logoPath = null,
                                                isBuiltIn = true),
                                            onInfo = { shelfShown = true },
                                            onRemove = {})
                                    }
                                    if (tailnetJoined) {
                                        if (holyArrsReady || shelfReady) PluginRowSeparator()
                                        PluginCard(
                                            item = PluginListItem(
                                                plugin = TAILSCALE_PLUGIN,
                                                isSelected = false,
                                                authState = PluginAuthState(),
                                                logoPath = null,
                                                isBuiltIn = true),
                                            onInfo = { tailscaleShown = true },
                                            onRemove = {})
                                    }
                                    if (aiDjReady) {
                                        if (holyArrsReady || shelfReady || tailnetJoined) PluginRowSeparator()
                                        PluginCard(
                                            item = PluginListItem(
                                                plugin = AI_DJ_PLUGIN,
                                                isSelected = false,
                                                authState = PluginAuthState(),
                                                logoPath = null,
                                                isBuiltIn = true),
                                            onInfo = { aiDjShown = true },
                                            onRemove = {})
                                    }
                                    val directories = listOfNotNull(APPLE_PODCASTS_PLUGIN, PODCAST_INDEX_PLUGIN.takeIf { indexReady })
                                    directories.forEachIndexed { index, directory ->
                                        if (index > 0 || holyArrsReady || shelfReady || tailnetJoined || aiDjReady) PluginRowSeparator()
                                        PluginCard(
                                            item = PluginListItem(
                                                plugin = directory,
                                                isSelected = false,
                                                authState = PluginAuthState(),
                                                logoPath = null,
                                                isBuiltIn = true),
                                            onInfo = { podcastPage = directory },
                                            onRemove = {})
                                    }
                                    data.plugins.forEachIndexed { index, item ->
                                        PluginRowSeparator()
                                        PluginCard(
                                            item = item,
                                            onInfo = { viewModel.showPluginInfo(item.plugin) },
                                            onRemove = { viewModel.removePlugin(item.plugin) })
                                    }
                                    // Without the Music Assistant plugin, its speakers still need somewhere to be set up.
                                    if (!onboarding && data.plugins.none { it.plugin.isMusicAssistant() }) {
                                        PluginRowSeparator()
                                        SettingCardItem(
                                            title = stringResource(Res.string.spottyfly_assistant_speakers),
                                            subtitle = stringResource(Res.string.spottyfly_assistant_speakers_help),
                                            onClick = { assistantShown = true })
                                    }
                                }
                            }
                        }
                        if (DISCOVERY_OFFERED && (!tabbed || !ordering) && (!onboarding || tabbed || data.onboardingDiscover) && (onboarding || data.discover.isLoading || data.discover.repos.isNotEmpty() || data.discover.error != null)) {
                            item {
                                PluginSectionHeader(
                                    title = stringResource(Res.string.welcome_plugins_discover),
                                    open = discoverOpen,
                                    onToggle = if (onboarding && !tabbed) null else ({ prefs.toggleFold(FOLD_DISCOVER) }),
                                    action = if (onboarding && !tabbed) {
                                        {
                                            MillenniumButton(
                                                onClick = viewModel::showInstallSheet,
                                                style = MillenniumButtonStyle.Secondary) {
                                                Text(stringResource(Res.string.plugin_section_install))
                                            }
                                        }
                                    } else null)
                            }
                            if (discoverOpen && data.discover.isLoading) {
                                item {
                                    Box(
                                        Modifier.fillMaxWidth().padding(16.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        MillenniumDotsLoader()
                                    }
                                }
                            }
                            if (discoverOpen && onboarding && data.discover.isInitialLoaded && !data.discover.isLoading && data.discover.repos.isEmpty() && data.discover.error == null) {
                                item {
                                    Text(
                                        stringResource(Res.string.welcome_plugins_discovery_empty),
                                        color = AppTheme.colors.onSurfaceVariant,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }
                            }
                            val featuredRepoIndex = findFeaturedPluginIndex(data.discover.repos)
                            val highlightedRepoId = when {
                                featuredRepoIndex >= 0 -> data.discover.repos[featuredRepoIndex].id
                                else -> data.discover.repos.firstOrNull()?.id
                            }
                            itemsIndexed(
                                if (discoverOpen) data.discover.repos.chunked(discoverColumns) else emptyList(),
                                key = { _, row -> row.first().id }
                            ) { _, row ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    row.forEach { repo ->
                                        DiscoverPluginCard(
                                            repo = repo,
                                            isInstalling = data.discover.installingRepoId == repo.id,
                                            onInstall = { viewModel.showInstallDialog(repo) },
                                            modifier = Modifier
                                                .weight(1f)
                                                .fillMaxHeight()
                                                .let {
                                                    if (!onboarding && repo.id == highlightedRepoId) {
                                                        it.pluginTutorialTarget(PluginTutorialTarget.DISCOVER_PLUGINS_SECTION)
                                                    } else {
                                                        it
                                                    }
                                                })
                                    }
                                    repeat(discoverColumns - row.size) {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }

                            if (discoverOpen && data.discover.isLoadingMore) {
                                item {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 16.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        MillenniumDotsLoader()
                                    }
                                }
                            }

                            data.discover.error?.takeIf { discoverOpen }?.let { error ->
                                item {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(
                                            stringResource(Res.string.welcome_plugins_discovery_error),
                                            style = AppTheme.typography.bodySmall,
                                            color = AppTheme.colors.error,
                                            modifier = Modifier.padding(
                                                horizontal = 4.dp,
                                                vertical = 8.dp
                                            )
                                        )
                                        MillenniumButton(
                                            onClick = viewModel::retryDiscovery,
                                            style = MillenniumButtonStyle.Secondary) {
                                            Text(stringResource(Res.string.welcome_plugins_retry))
                                        }
                                    }
                                }
                            }
                            if (onboarding && discoverOpen && data.discover.hasMore && !data.discover.isLoading && !data.discover.isLoadingMore && data.discover.error == null) {
                                item {
                                    MillenniumButton(
                                        onClick = viewModel::loadNextDiscoverPage,
                                        style = MillenniumButtonStyle.Secondary) {
                                        Text(stringResource(Res.string.welcome_plugins_more))
                                    }
                                }
                            }
                        }
                    }
                    }

                    val density = LocalDensity.current
                    val shouldLoadMore = remember(density) {
                        derivedStateOf {
                            val totalItems = discoverListState.layoutInfo.totalItemsCount
                            val lastVisibleIndex =
                                discoverListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index
                                    ?: 0
                            totalItems > 0 && lastVisibleIndex >= totalItems - 3
                        }
                    }

                    // Pagination trigger stays in the composable because it is driven by
                    // LazyList layout information, which only exists in UI scope.
                    // The actual loading call is forwarded to the ViewModel.
                    LaunchedEffect(shouldLoadMore.value, onboarding) {
                        if (!onboarding && shouldLoadMore.value) {
                            viewModel.loadNextDiscoverPage()
                        }
                    }

                    // Keep the active tutorial spotlight target scrolled into view.
                    val activeTutorialStep = tutorialState?.step
                    val featuredRepoIndex = remember(data.discover.repos) {
                        findFeaturedPluginIndex(data.discover.repos)
                    }
                    val hasDiscoverItems = data.discover.repos.isNotEmpty()
                    LaunchedEffect(activeTutorialStep, hasDiscoverItems, featuredRepoIndex, discoverColumns, ordering) {
                        if (onboarding || activeTutorialStep == null) return@LaunchedEffect
                        when (activeTutorialStep) {
                            PluginTutorialStep.SELECT_DEFAULTS -> discoverListState.animateScrollToItem(0)
                            // With tabs: the services, Discover's heading, then its cards. Without cards the
                            // button to point at is at the foot of the services.
                            PluginTutorialStep.DISCOVER_AND_INSTALL if tabbed ->
                                if (hasDiscoverItems) {
                                    val targetIndex = 2 + featuredRepoIndex.coerceAtLeast(0) / discoverColumns
                                    if (targetIndex < discoverListState.layoutInfo.totalItemsCount) {
                                        discoverListState.animateScrollToItem(targetIndex)
                                    }
                                } else discoverListState.animateScrollToItem(0, Int.MAX_VALUE / 2)
                            PluginTutorialStep.DISCOVER_AND_INSTALL -> {
                                val targetIndex = when {
                                    featuredRepoIndex >= 0 -> 5 + (featuredRepoIndex / discoverColumns)
                                    hasDiscoverItems -> 4
                                    else -> 2
                                }
                                if (targetIndex < discoverListState.layoutInfo.totalItemsCount) {
                                    discoverListState.animateScrollToItem(targetIndex)
                                }
                            }
                            else -> Unit
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UrlError.text(): String = when (this) {
    is UrlError.Empty -> stringResource(Res.string.plugin_error_enter_url)
    is UrlError.InvalidScheme -> stringResource(Res.string.plugin_error_url_scheme)
    is UrlError.DownloadFailed -> stringResource(Res.string.plugin_error_download_failed)
    is UrlError.Message -> message
}

@Composable
private fun InstallSheet(
    urlInput: String,
    urlError: UrlError?,
    isLoadingUrl: Boolean,
    isPreparingFile: Boolean,
    fileError: String?,
    onUrlChange: (String) -> Unit,
    onSubmitUrl: () -> Unit,
    onPickFile: () -> Unit,
    onDismiss: () -> Unit) {
    AdaptiveDialogBottomSheet(
        onDismiss = onDismiss,
        title = {
            PluginDialogTitle(
                title = stringResource(Res.string.plugin_install_section_title),
                icon = Iconsax.IconsaxBoxAdd)
        },
        dialogTitle = stringResource(Res.string.plugin_install_section_title)) {
        PluginDialogBody {
            Text(
                stringResource(Res.string.plugin_install_sheet_subtitle),
                style = AppTheme.typography.bodySmall,
                color = AppTheme.colors.onSurfaceVariant)

            val urlState = rememberTextFieldState(urlInput)
            LaunchedEffect(urlInput) {
                if (urlState.text.toString() != urlInput) {
                    urlState.edit { replace(0, length, urlInput) }
                }
            }
            LaunchedEffect(urlState) {
                snapshotFlow { urlState.text.toString() }.collect { value ->
                    if (value != urlInput) onUrlChange(value)
                }
            }

            PluginPanel {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        PluginIconTile(Iconsax.IconsaxLink)
                        Text(
                            stringResource(Res.string.plugin_section_url_title),
                            style = AppTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold)
                    }
                    MillenniumTextField(
                        state = urlState,
                        label = "",
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = stringResource(Res.string.plugin_url_placeholder),
                        error = urlError?.text())
                    MillenniumButton(
                        onClick = onSubmitUrl,
                        loading = isLoadingUrl,
                        modifier = Modifier.fillMaxWidth(),
                        style = MillenniumButtonStyle.Primary) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AppIcon(
                                Iconsax.IconsaxImportArrow2Bulk,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp))
                            Text(stringResource(Res.string.plugin_action_download))
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MillenniumSeparator(modifier = Modifier.weight(1f))
                Text(
                    stringResource(Res.string.plugin_install_or),
                    style = AppTheme.typography.labelSmall,
                    color = AppTheme.colors.onSurfaceVariant)
                MillenniumSeparator(modifier = Modifier.weight(1f))
            }

            PluginPanel(modifier = Modifier.clickable(enabled = !isPreparingFile, onClick = onPickFile)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PluginIconTile(Iconsax.IconsaxExportArrowBulk)
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            stringResource(Res.string.plugin_action_install_from_file),
                            style = AppTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold)
                        Text(
                            stringResource(Res.string.plugin_install_file_hint),
                            style = AppTheme.typography.labelSmall,
                            color = AppTheme.colors.onSurfaceVariant)
                    }
                    if (isPreparingFile) {
                        MillenniumSpokeSpinner(size = 18.dp)
                    } else {
                        AppIcon(
                            FeatherIcons.ChevronRight,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = AppTheme.colors.onSurfaceVariant)
                    }
                }
            }

            if (fileError != null) {
                Text(
                    fileError,
                    style = AppTheme.typography.bodySmall,
                    color = AppTheme.colors.error,
                    modifier = Modifier.padding(horizontal = 4.dp))
            }
        }
    }
}

@Composable
private fun PluginInfoDialog(
    plugin: PluginEntry,
    cookieDomains: List<String>,
    logoPath: Path?,
    supportText: String?,
    isLoadingSupport: Boolean,
    onRemove: (() -> Unit)?,
    account: PluginAuthState?,
    onAccount: (signedIn: Boolean) -> Unit,
    onDismiss: () -> Unit) {
    AdaptiveDialogBottomSheet(
        onDismiss = onDismiss,
        title = { PluginDialogTitle(stringResource(Res.string.plugin_info_dialog_title)) },
        dialogTitle = stringResource(Res.string.plugin_info_dialog_title),
        actions = {
            if (onRemove != null) {
                PluginDialogActions(
                    secondaryLabel = stringResource(Res.string.plugin_action_remove),
                    onSecondary = onRemove,
                    primaryLabel = stringResource(Res.string.common_close),
                    onPrimary = onDismiss)
            } else {
                PluginDialogActions(
                    secondaryLabel = stringResource(Res.string.common_close),
                    onSecondary = onDismiss)
            }
        }) {
        PluginDialogBody {
            PluginPanel {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    PluginLogoTile(plugin = plugin, logoPath = logoPath)
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            plugin.name,
                            style = AppTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            PluginPill(plugin.author, icon = Iconsax.User)
                            PluginPill(
                                stringResource(Res.string.plugin_version_label, plugin.version),
                                tint = AppTheme.colors.primary)
                        }
                    }
                }
                if (plugin.description.isNotBlank()) {
                    Text(
                        plugin.description,
                        modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                        style = AppTheme.typography.bodySmall,
                        color = AppTheme.colors.onSurfaceVariant)
                }
            }

            // SpottyFly: how it is doing, first.
            val manager: PluginManager = koinInject()
            val managed by manager.state.collectAsStateWithLifecycle()
            val switchedOff = plugin.id in (managed as? PluginManagerStates.Data)?.off.orEmpty()
            if (LocalSpottyFly.current != null) {
                SpottyFlyStatusCard(
                    plugin,
                    signInNeeded = account?.requiresAuth == true && !account.isLoggedIn,
                )
            }

            if (spottyFlyIncluded(plugin.id)) SpottyFlyPluginSwitch(plugin, enabled = !switchedOff)
            if (plugin.id == org.spotube.spotube.spottyfly.SOUNDCLOUD_AUDIO_ID) {
                org.spotube.spotube.spottyfly.SpottyFlySoundCloudSetting()
            }

            if (account?.requiresAuth == true && !switchedOff) {
                MillenniumButton(
                    onClick = { onAccount(account.isLoggedIn) },
                    modifier = Modifier.fillMaxWidth(),
                    style = if (account.isLoggedIn) MillenniumButtonStyle.Secondary else MillenniumButtonStyle.Primary) {
                    Text(stringResource(
                        if (account.isLoggedIn) Res.string.plugin_action_logout else Res.string.plugin_action_login))
                }
            }

            // SpottyFly: the speakers are set up from the plugin they belong with.
            if (plugin.isMusicAssistant()) PluginPanel {
                Column {
                    Text(
                        stringResource(Res.string.spottyfly_assistant_speakers),
                        Modifier.padding(start = 14.dp, end = 14.dp, top = 14.dp),
                        style = AppTheme.typography.titleSmall)
                    SpottyFlyAssistantFields()
                }
            }

            if (plugin.id == HOLYARRS_PLUGIN.id) SpottyFlyHolyArrsFields()
            if (plugin.id == TAILSCALE_PLUGIN.id) SpottyFlyTailnetFields()
            if (plugin.id == AI_DJ_PLUGIN.id) SpottyFlyAiFields()
            if (plugin.id == AUDIOBOOKSHELF_PLUGIN.id) SpottyFlyShelfFields()
            if (plugin.id == APPLE_PODCASTS_PLUGIN.id) SpottyFlyAppleFields()
            if (plugin.id == PODCAST_INDEX_PLUGIN.id) SpottyFlyPodcastIndexFields()

            // SpottyFly: nothing to show for a plugin that asks for nothing.
            if (!supportText.isNullOrBlank()) PluginSupportSection(supportText = supportText, isLoading = isLoadingSupport)

            PluginPanel {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    DetailRow(stringResource(Res.string.plugin_info_api_version), plugin.apiVersion)
                    if (plugin.license.isNotBlank()) {
                        DetailRow(stringResource(Res.string.plugin_info_license), plugin.license)
                    }
                    if (plugin.capabilities.isNotEmpty()) {
                        DetailChipsRow(
                            stringResource(Res.string.plugin_info_capabilities),
                            plugin.capabilities.map { it.name })
                    }
                    if (cookieDomains.isNotEmpty()) {
                        DetailChipsRow(
                            stringResource(Res.string.plugin_info_cookie_domains),
                            cookieDomains)
                    }
                    if (plugin.abilities.isNotEmpty()) {
                        DetailChipsRow(
                            stringResource(Res.string.plugin_info_abilities),
                            plugin.abilities.map { ability -> ability.displayLabel() })
                    }
                    if (plugin.repository.isNotBlank()) {
                        ClickableDetailRow(label = stringResource(Res.string.plugin_info_repository), value = plugin.repository) {
                            openUrlInBrowser(plugin.repository)
                        }
                    }
                    if (plugin.contact.isNotBlank()) {
                        DetailRow(stringResource(Res.string.plugin_info_contact), plugin.contact)
                    }
                    if (plugin.bugs.isNotBlank()) {
                        ClickableDetailRow(label = stringResource(Res.string.plugin_info_report_bugs), value = plugin.bugs) {
                            openUrlInBrowser(plugin.bugs)
                        }
                    }
                }
            }
        }
    }
}

/** The plugin's own support/donation text (markdown), shown inside the details sheet. */
@Composable
private fun PluginSupportSection(supportText: String?, isLoading: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PluginIconTile(Iconsax.IconsaxHeart, size = 28.dp, tint = AppTheme.colors.error)
            Text(
                stringResource(Res.string.plugin_action_support),
                style = AppTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = AppTheme.colors.onSurface)
        }
        PluginPanel {
            Box(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                contentAlignment = Alignment.CenterStart) {
                when {
                    isLoading -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        MillenniumDotsLoader()
                    }
                    supportText.isNullOrBlank() -> Text(
                        stringResource(Res.string.plugin_support_unavailable),
                        style = AppTheme.typography.bodySmall,
                        color = AppTheme.colors.onSurfaceVariant)
                    else -> SelectionContainer {
                        SpottyFlyMarkdown(content = supportText)
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            stringResource(Res.string.plugin_info_label_format, label),
            style = AppTheme.typography.labelMedium,
            color = AppTheme.colors.onSurfaceVariant,
            modifier = Modifier.widthIn(min = 90.dp)
        )
        Text(
            value,
            style = AppTheme.typography.bodyMedium,
            color = AppTheme.colors.onSurface
        )
    }
}

@Composable
private fun ClickableDetailRow(label: String, value: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            stringResource(Res.string.plugin_info_label_format, label),
            style = AppTheme.typography.labelMedium,
            color = AppTheme.colors.onSurfaceVariant,
            modifier = Modifier.widthIn(min = 90.dp)
        )
        Text(
            value,
            style = AppTheme.typography.bodyMedium,
            color = AppTheme.colors.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun DetailChipsRow(label: String, chips: List<String>) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            stringResource(Res.string.plugin_info_label_format, label),
            style = AppTheme.typography.labelMedium,
            color = AppTheme.colors.onSurfaceVariant,
            modifier = Modifier.widthIn(min = 90.dp)
        )
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            chips.forEach { chip ->
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(AppTheme.colors.secondaryContainer.copy(alpha = 0.6f))
                ) {
                    Text(
                        chip,
                        style = AppTheme.typography.labelSmall,
                        color = AppTheme.colors.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun DefaultAbilityPluginSelector(
    selection: AbilitySelection,
    onSelected: (PluginEntry?) -> Unit = { }) {
    val plugins = selection.plugins
    val selectedPlugin = selection.selectedPlugin
    val noPluginsText = stringResource(Res.string.settings_plugins_no_plugins)

    val menuItems = buildList {
        if (plugins.isNotEmpty()) {
            plugins.forEach { plugin ->
                val isSelected = selectedPlugin?.name == plugin.name
                add(
                    AdaptiveMenuItem(
                        label = plugin.name,
                        onClick = { onSelected(plugin) },
                        selected = isSelected)
                )
            }
        } else {
            add(
                AdaptiveMenuItem(
                    label = noPluginsText,
                    onClick = { },
                    enabled = false)
            )
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(selection.ability.accentColor().copy(alpha = 0.1f))
            ) {
                AppIcon(
                    imageVector = selection.ability.abilityIcon(),
                    contentDescription = stringResource(
                        Res.string.settings_plugins_plugin_content_description,
                        selection.ability.displayLabel()
                    ),
                    modifier = Modifier.padding(8.dp),
                    tint = selection.ability.accentColor()
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    stringResource(
                        Res.string.settings_plugins_default_ability_title,
                        selection.ability.displayLabel()
                    ),
                    style = AppTheme.typography.labelLarge,
                    color = AppTheme.colors.onSurface
                )
                if (selectedPlugin != null) {
                    Text(
                        selectedPlugin.name,
                        style = AppTheme.typography.bodySmall,
                        color = AppTheme.colors.primary,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                } else {
                    Text(
                        stringResource(Res.string.settings_plugins_no_selection),
                        style = AppTheme.typography.bodySmall,
                        color = AppTheme.colors.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
        }

        AdaptiveDropdownBottomSheet(
            items = menuItems,
            headerDisplayMode = HeaderDisplayMode.OnlyInBottomSheet,
            header = {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(selection.ability.accentColor().copy(alpha = 0.1f))
                    ) {
                        AppIcon(
                            imageVector = selection.ability.abilityIcon(),
                            contentDescription = null,
                            modifier = Modifier.padding(8.dp),
                            tint = selection.ability.accentColor()
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            stringResource(
                                Res.string.settings_plugins_default_ability_title,
                                selection.ability.displayLabel()
                            ),
                            style = AppTheme.typography.titleMedium)
                        selectedPlugin?.let {
                            Text(
                                it.name,
                                style = AppTheme.typography.bodyMedium,
                                color = AppTheme.colors.primary)
                        }
                    }
                }
            },
            trigger = { onClick ->
                MillenniumButton(
                    onClick = onClick,
                    style = MillenniumButtonStyle.Secondary) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            if (selectedPlugin != null) {
                                stringResource(Res.string.settings_plugins_action_change)
                            } else {
                                stringResource(Res.string.settings_plugins_action_select)
                            })
                        AppIcon(
                            imageVector = if (selectedPlugin != null) Iconsax.IconsaxEdit else Iconsax.IconsaxArrowDown4,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp))
                    }
                }
            })
    }
}

