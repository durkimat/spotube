/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.koin.compose.getKoin
import org.spotube.spotube.modules.settings.components.SettingCardItem
import org.spotube.spotube.spottyfly.library.SpottyFlyCollection
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import org.spotube.millennium.theme.MillenniumTheme
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
import compose.icons.FeatherIcons
import compose.icons.feathericons.ChevronDown
import compose.icons.feathericons.ChevronUp
import org.spotube.spotube.core.ui.theming.AppIcon
import org.jetbrains.compose.resources.StringResource
import org.spotube.spotube.core.ui.theming.AppTheme
import com.composeunstyled.Text
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.github.vinceglb.filekit.dialogs.FileKitDialogSettings
import io.github.vinceglb.filekit.dialogs.compose.rememberFileSaverLauncher
import io.github.vinceglb.filekit.writeString
import org.spotube.spotube.getPlatform
import org.spotube.spotube.modules.settings.components.SelectionSettingCard
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.spotube.spotube.modules.plugin.PluginAbility
import org.spotube.spotube.modules.plugin.PluginManager
import org.spotube.spotube.modules.plugin.PluginManagerStates
import org.jetbrains.compose.resources.stringResource
import org.spotube.millennium.composables.MillenniumButton
import org.spotube.spotube.modules.plugin.PluginEntry
import org.spotube.spotube.modules.plugin.PluginListItem
import spotube.composeapp.generated.resources.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import org.koin.compose.koinInject
import org.spotube.spotube.modules.settings.components.SwitchSettingCard
import org.spotube.spotube.modules.settings.sections.settingsSectionCard

/** SpottyFly's own playback choices, at the head of the playback settings. */
internal fun LazyListScope.spottyFlyPlaybackSection() {
    settingsSectionCard(
        items = listOf({
            val prefs: SpottyFlyPrefs = koinInject()
            val offline by prefs.offline.collectAsState()
            SwitchSettingCard(
                title = stringResource(Res.string.spottyfly_offline_mode),
                subtitle = stringResource(Res.string.spottyfly_offline_mode_help),
                checked = offline,
                onCheckedChange = prefs::setOffline,
            )
        }, { QualityChoice(0, stringResource(Res.string.spottyfly_quality_wifi)) },
            { QualityChoice(1, stringResource(Res.string.spottyfly_quality_mobile)) },
            {
                val prefs: SpottyFlyPrefs = koinInject()
                val info by prefs.onlineInfo.collectAsState()
                SwitchSettingCard(
                    title = stringResource(Res.string.spottyfly_info_title),
                    subtitle = stringResource(Res.string.spottyfly_info_help),
                    checked = info,
                    onCheckedChange = prefs::setOnlineInfo,
                )
            }, {
                val prefs: SpottyFlyPrefs = koinInject()
                val noise by prefs.tuningNoise.collectAsState()
                SwitchSettingCard(
                    title = stringResource(Res.string.spottyfly_tuning_noise),
                    subtitle = stringResource(Res.string.spottyfly_tuning_noise_about),
                    checked = noise,
                    onCheckedChange = prefs::setTuningNoise,
                )
            })
    )
    settingsSectionCard(items = listOf({ DjWho() }, { DjOwnVoice() }, { DjTalk() }, { DjVisits() }))
}

@Composable
private fun DjWho(dj: SpottyFlyDj = koinInject()) {
    val state by dj.state.collectAsState()
    SelectionSettingCard(
        title = stringResource(Res.string.spottyfly_dj_who),
        selectedOption = state.character,
        options = DjCharacter.entries,
        optionLabel = { stringResource(it.label) },
        optionHelp = { stringResource(it.about) },
        onOptionSelected = dj::choose,
    )
}

/** Shown only while the DJ chosen has a voice of its own. */
@Composable
private fun DjOwnVoice(dj: SpottyFlyDj = koinInject()) {
    val voices = getKoin().getOrNull<SpottyFlyVoicePacks>() ?: return
    val state by dj.state.collectAsState()
    if (state.character.own == null) return
    val pack by voices.state.collectAsState()
    SettingCardItem(
        title = stringResource(Res.string.spottyfly_dj_own_voice, stringResource(state.character.label)),
        subtitle = ownVoiceDetail(pack, voices.megabytes),
        onClick = { if (pack.ready) dj.choose(state.character) else voices.download() },
    )
}

@Composable
private fun DjTalk(dj: SpottyFlyDj = koinInject()) {
    val state by dj.state.collectAsState()
    SelectionSettingCard(
        title = stringResource(Res.string.spottyfly_dj_talk),
        selectedOption = state.brief,
        options = listOf(false, true),
        optionLabel = {
            stringResource(if (it) Res.string.spottyfly_dj_talk_less else Res.string.spottyfly_dj_talk_usual)
        },
        onOptionSelected = dj::setBrief,
    )
}

@Composable
private fun DjVisits(dj: SpottyFlyDj = koinInject()) {
    val state by dj.state.collectAsState()
    SwitchSettingCard(
        title = stringResource(Res.string.spottyfly_dj_visits),
        subtitle = stringResource(Res.string.spottyfly_dj_visits_about),
        checked = state.visits,
        onCheckedChange = dj::setVisits,
    )
}

/** Where to find the server whose speakers can be played on. */
@Composable
internal fun SpottyFlyAssistantFields(prefs: SpottyFlyPrefs = koinInject()) {
    val server by prefs.musicAssistant.collectAsState()
    var editing by remember { mutableStateOf(server.first.isBlank() || server.second.isBlank()) }
    if (!editing) {
        SpottyFlyConfigured(
            listOf(
                stringResource(Res.string.spottyfly_assistant_address) to server.first,
                stringResource(Res.string.spottyfly_assistant_token) to stringResource(Res.string.spottyfly_status_saved),
            ),
        ) { editing = true }
        return
    }
    Column {
        SpottyFlyEntry(
            title = stringResource(Res.string.spottyfly_assistant_address),
            help = stringResource(Res.string.spottyfly_assistant_address_help),
            value = server.first,
            onChange = { prefs.setMusicAssistant(it, prefs.musicAssistant.value.second) },
            placeholder = "192.168.1.10",
        )
        SpottyFlyEntry(
            title = stringResource(Res.string.spottyfly_assistant_token),
            help = stringResource(
                if (server.second.isBlank()) Res.string.spottyfly_assistant_token_help
                else Res.string.spottyfly_assistant_token_saved
            ),
            value = server.second,
            onChange = { prefs.setMusicAssistant(prefs.musicAssistant.value.first, it) },
            secret = true,
        )
        // Saved as it is typed, so this only puts the boxes away.
        if (server.first.isNotBlank() && server.second.isNotBlank()) MillenniumButton(
            onClick = { editing = false },
            modifier = Modifier.fillMaxWidth().padding(14.dp),
        ) { Text(stringResource(Res.string.spottyfly_status_done)) }
    }
}

/** The ordered sources on the plugins page, folded away, with a sign-in button for any that needs one. */
@Composable
internal fun SpottyFlyOrderedSources(
    ability: PluginAbility,
    installed: List<PluginListItem>,
    onLogin: (PluginEntry) -> Unit,
    open: Boolean,
    onToggle: () -> Unit,
) {
    Column {
        OrderedSources(ability, open, onToggle)
        val prefs: SpottyFlyPrefs = koinInject()
        val on = when (ability) {
            PluginAbility.LYRICS -> prefs.lyricsSources
            PluginAbility.METADATA -> prefs.librarySources
            else -> prefs.sources
        }.collectAsState().value
        // Those in use: one that only waits to be set up is left to the Services tab.
        val state by koinInject<PluginManager>().state.collectAsState()
        val main = (state as? PluginManagerStates.Data)?.selectedPlugins?.get(ability)?.id
        val off = (state as? PluginManagerStates.Data)?.off.orEmpty()
        installed.filter { item ->
            item.plugin.id !in off && item.authState.requiresAuth && !item.authState.isLoggedIn && ability in item.plugin.abilities &&
                (item.plugin.id == main || on.orEmpty().any { it.id == item.plugin.id && it.on })
        }.forEach { item ->
            MillenniumButton(
                onClick = { onLogin(item.plugin) },
                loading = item.isAuthInProgress,
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            ) { Text(stringResource(Res.string.spottyfly_sign_in_to, item.plugin.name)) }
        }
    }
}

/** What is held on the phone from each library, and a way to read them again now. */
@Composable
private fun LibraryState(collection: SpottyFlyCollection = koinInject(), plugins: PluginManager = koinInject()) {
    val status by collection.status.collectAsState()
    val installed by plugins.metadataPlugins.collectAsState()
    val shelf = collection.shelf?.status?.collectAsState()?.value
    val saved by koinInject<SpottyFlyPrefs>().librarySources.collectAsState()
    val scope = rememberCoroutineScope()
    val used = saved.orEmpty().any { it.id == HOLYARRS_ID && it.on }
    Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
        (installed.map { it.name to status.sources[it.id] } +
            (HOLYARRS_NAME to shelf?.sources?.get(HOLYARRS_ID).takeIf { used })).forEach { (name, source) ->
            if (source == null) return@forEach
            Text(
                if (source.syncedAt == null) stringResource(Res.string.spottyfly_library_unread, name)
                else stringResource(
                    if (source.failed) Res.string.spottyfly_library_stale else Res.string.spottyfly_library_songs,
                    name, source.songs,
                ),
                style = AppTheme.typography.bodySmall,
                color = AppTheme.colors.onSurfaceVariant,
            )
        }
        MillenniumButton(
            onClick = { scope.launch { collection.sync(force = true) } },
            loading = status.syncing || (used && shelf?.syncing == true),
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        ) { Text(stringResource(Res.string.spottyfly_library_sync)) }
    }
}

/** Who is asked for songs like another, for "Start a radio" and endless playback. */
@Composable
internal fun SpottyFlyRadioSources(serviceId: String, serviceName: String, open: Boolean, onToggle: () -> Unit) {
    val prefs: SpottyFlyPrefs = koinInject()
    val saved by prefs.radioSources.collectAsState()
    val rows = radioOrder(saved).sortedByDescending { it.on }
    fun nameOf(id: String) = if (id == RADIO_SERVICE) serviceName else BRAINZ_NAME
    fun save(value: List<SpottyFlySource>) {
        if (value.any { it.on }) prefs.setRadioSources(value)
    }
    var explain by remember { mutableStateOf(false) }
    Column {
        SpottyFlyFoldHeader(
            title = stringResource(Res.string.spottyfly_song_radio_title),
            summary = if (open) null else rows.filter { it.on }.joinToString(", ") { nameOf(it.id) },
            open = open,
            onToggle = onToggle,
            action = { SpottyFlyExplain(open) { explain = !explain } },
        )
        if (!open) return@Column
        if (explain) Text(
            stringResource(Res.string.spottyfly_song_radio_help),
            Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            style = AppTheme.typography.bodySmall,
            color = AppTheme.colors.onSurfaceVariant,
        )
        SpottyFlyDragList(
            rows,
            key = { it.id },
            onMoved = { moved -> save(moved.sortedByDescending { it.on }) },
        ) { source ->
            SwitchSettingCard(
                title = nameOf(source.id),
                subtitle = if (!source.on) stringResource(Res.string.spottyfly_sources_off)
                else stringResource(Res.string.spottyfly_sources_position, rows.filter { it.on }.indexOf(source) + 1),
                checked = source.on,
                icon = { SpottyFlySourceBadge(if (source.id == RADIO_SERVICE) serviceId else source.id, size = 26.dp) },
                onCheckedChange = { on ->
                    save(rows.map { if (it.id == source.id) it.copy(on = on) else it }.sortedByDescending { it.on })
                },
            )
        }
    }
}

private const val BRAINZ_NAME = "ListenBrainz"

/** The sources for the library, music or lyrics, dragged into order of preference. */
@Composable
private fun OrderedSources(ability: PluginAbility, open: Boolean, onToggle: () -> Unit) {
    val lyrics = ability == PluginAbility.LYRICS
    val library = ability == PluginAbility.METADATA
    val prefs: SpottyFlyPrefs = koinInject()
    val plugins: PluginManager = koinInject()
    val installed by when {
        library -> plugins.metadataPlugins
        lyrics -> plugins.lyricsPlugins
        else -> plugins.audioPlugins
    }.collectAsState()
    val state by plugins.state.collectAsState()
    val saved by when {
        library -> prefs.librarySources
        lyrics -> prefs.lyricsSources
        else -> prefs.sources
    }.collectAsState()
    val musicBackups by prefs.backupSources.collectAsState()
    val backups = if (ability == PluginAbility.AUDIO) musicBackups else emptyList()
    val main = (state as? PluginManagerStates.Data)?.selectedPlugins?.get(ability)?.id

    val account by koinInject<SpottyFlyHolyArrs>().account.collectAsState()
    val holyArrs = account.ready && !lyrics
    fun nameOf(id: String) = if (id == HOLYARRS_ID) HOLYARRS_NAME else installed.firstOrNull { it.id == id }?.name

    val listed = saved ?: (listOfNotNull(main) + backups).map { SpottyFlySource(it, true) }
    val known = listed.filter { source -> installed.any { it.id == source.id } }.distinctBy { it.id }
    var rows = known + installed.filter { plugin -> known.none { it.id == plugin.id } }
        .map { SpottyFlySource(it.id, false) }
    // A source picked on the plugins page leads the list.
    rows.firstOrNull { it.id == main }?.let { rows = listOf(it.copy(on = true)) + (rows - it) }
    // It isn't a plugin, so it may come before the one picked, which still leads the plugins.
    if (holyArrs) rows = placeHolyArrs(rows, saved, first = !library).sortedByDescending { it.on }

    // With nothing selected (the first source was removed, say) the list's first one takes over.
    val lead = rows.firstOrNull { it.on && it.id != HOLYARRS_ID }?.id
    LaunchedEffect(ability, main, lead) {
        if (main == null) installed.firstOrNull { it.id == lead }?.let {
            plugins.setSelectedPlugin(ability, it)
        }
    }

    fun save(value: List<SpottyFlySource>) {
        // One plugin always stays on: HolyArrs can't search or fill Home, or find what it doesn't hold.
        val first = value.firstOrNull { it.on && it.id != HOLYARRS_ID }?.id
        if (first == null && installed.isNotEmpty()) return
        when {
            library -> prefs.setLibrarySources(value)
            lyrics -> prefs.setLyricsSources(value)
            else -> prefs.setSources(value)
        }
        if (first != main) installed.firstOrNull { it.id == first }?.let {
            plugins.setSelectedPlugin(ability, it)
        }
    }

    var explain by remember { mutableStateOf(false) }
    Column {
        SpottyFlyFoldHeader(
            title = stringResource(when {
                library -> Res.string.spottyfly_library_title
                lyrics -> Res.string.spottyfly_lyrics_title
                else -> Res.string.spottyfly_sources_title
            }),
            summary = if (open) null else rows.filter { it.on }.mapNotNull { nameOf(it.id) }.joinToString(", "),
            open = open,
            onToggle = onToggle,
            action = { SpottyFlyExplain(open) { explain = !explain } },
        )
        if (!open) return@Column
        if (explain) Text(
            stringResource(when {
                library -> Res.string.spottyfly_library_help
                lyrics -> Res.string.spottyfly_lyrics_help
                else -> Res.string.spottyfly_sources_help
            }),
            Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            style = AppTheme.typography.bodySmall,
            color = AppTheme.colors.onSurfaceVariant,
        )
        if (explain && holyArrs) Text(
            stringResource(if (library) Res.string.spottyfly_library_help_holyarrs else Res.string.spottyfly_sources_help_holyarrs),
            Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            style = AppTheme.typography.bodySmall,
            color = AppTheme.colors.onSurfaceVariant,
        )
        SpottyFlyDragList(
            rows,
            key = { it.id },
            // Switched-off sources drop to the bottom, so the order shown is the order used.
            onMoved = { moved -> save(moved.sortedByDescending { it.on }) },
        ) { source ->
            SwitchSettingCard(
                title = nameOf(source.id) ?: source.id,
                subtitle = if (!source.on) stringResource(Res.string.spottyfly_sources_off)
                else stringResource(Res.string.spottyfly_sources_position, rows.filter { it.on }.indexOf(source) + 1),
                checked = source.on,
                icon = { SpottyFlySourceBadge(source.id, size = 26.dp) },
                onCheckedChange = { on ->
                    save(rows.map { if (it.id == source.id) it.copy(on = on) else it }.sortedByDescending { it.on })
                },
            )
        }
        if (library) LibraryState()
    }
}

/** A heading that opens and shuts what is under it. */
@Composable
internal fun SpottyFlyFoldHeader(
    title: String, summary: String?, open: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier,
    /** Something to do with the whole section, beside the arrow. */
    action: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = AppTheme.typography.titleSmall)
            if (!summary.isNullOrBlank()) Text(
                summary,
                style = AppTheme.typography.bodySmall,
                color = AppTheme.colors.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        action?.invoke()
        AppIcon(
            if (open) FeatherIcons.ChevronUp else FeatherIcons.ChevronDown, null,
            Modifier.size(20.dp), tint = AppTheme.colors.onSurfaceVariant,
        )
    }
}

@Composable
internal fun spottyFlyLevelNames(): Map<SpottyFlyLevel, String> = mapOf(
    SpottyFlyLevel.DataSaver to stringResource(Res.string.spottyfly_level_saver),
    SpottyFlyLevel.High to stringResource(Res.string.spottyfly_level_high),
    SpottyFlyLevel.Lossless to stringResource(Res.string.spottyfly_level_lossless),
)

@Composable
internal fun QualityChoice(at: Int, title: String) {
    val prefs: SpottyFlyPrefs = koinInject()
    val levels by prefs.levels.collectAsState()
    val names = spottyFlyLevelNames()
    SelectionSettingCard(
        title = title,
        selectedOption = levels[at],
        options = SpottyFlyLevel.entries,
        optionLabel = { names.getValue(it) },
        onOptionSelected = { prefs.setLevel(at, it) },
    )
}
