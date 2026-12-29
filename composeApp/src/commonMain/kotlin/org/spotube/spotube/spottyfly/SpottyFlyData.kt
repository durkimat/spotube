/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.koin.mp.KoinPlatform
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.spotube.spotube.core.paths.Paths
import org.spotube.spotube.core.server.CacheManager
import org.spotube.spotube.modules.plugin.PluginManager
import org.spotube.spotube.modules.settings.SettingsViewModel
import org.spotube.spotube.modules.settings.UserSettings
import org.spotube.spotube.modules.settings.components.SettingCardItem
import org.spotube.spotube.modules.settings.components.SwitchSettingCard
import org.spotube.spotube.modules.settings.downloadFolderPath
import org.spotube.spotube.modules.settings.sections.cacheSection
import org.spotube.spotube.modules.settings.sections.downloadsSection
import org.spotube.spotube.modules.settings.sections.settingsSectionCard
import org.spotube.spotube.modules.settings.sections.settingsSectionHeader
import org.spotube.spotube.spottyfly.library.SpottyFlyCollection
import spotube.composeapp.generated.resources.*
import kotlin.math.roundToInt

/** Everything kept on the phone: where, how much may be used and how much is. */
internal fun LazyListScope.spottyFlyDataSection(settings: UserSettings, settingsViewModel: SettingsViewModel) {
    settingsSectionHeader(Res.string.spottyfly_data_downloads)
    settingsSectionCard(
        items = listOf({
            val folder = settings.downloadFolderPath(koinInject<Paths>())
            UsageRow(stringResource(Res.string.spottyfly_data_downloaded), folder)
        }, {
            UsageRow(stringResource(Res.string.spottyfly_data_episodes), koinInject<SpottyFlyEpisodes>().folder.toString())
        }, { SpottyFlySpaceRow() }, {
            val prefs: SpottyFlyPrefs = koinInject()
            val mobile by prefs.mobileDownloads.collectAsState()
            SwitchSettingCard(
                title = stringResource(Res.string.spottyfly_mobile_title),
                subtitle = stringResource(Res.string.spottyfly_mobile_subtitle),
                checked = mobile,
                onCheckedChange = prefs::setMobileDownloads,
            )
        })
    )
    downloadsSection(settings, settingsViewModel, includeHeader = false)

    settingsSectionHeader(Res.string.spottyfly_quality_section)
    settingsSectionCard(items = listOf({ SpottyFlyQualityRows() }))

    settingsSectionHeader(Res.string.spottyfly_data_cache)
    settingsSectionCard(
        items = listOf({
            val folder = koinInject<CacheManager>().resolveCacheDir().toString()
            UsageRow(stringResource(Res.string.spottyfly_data_cached), folder)
        })
    )
    cacheSection(settings, settingsViewModel, includeHeader = false)

    KoinPlatform.getKoin().getOrNull<SpottyFlyBackup>()?.let { backup ->
        settingsSectionHeader(Res.string.spottyfly_backup_title)
        settingsSectionCard(items = listOf({ SpottyFlyBackupRows(backup) }))
    }

    settingsSectionHeader(Res.string.spottyfly_data_library)
    settingsSectionCard(items = listOf({ LibraryDetails() }))
}

@Composable
private fun UsageRow(title: String, folder: String) {
    // Read again whenever the page is opened or the folder is changed.
    val used by produceState<SpottyFlyUse?>(null, folder) {
        value = withContext(Dispatchers.IO) { audioUse(folder.toPath()) }
    }
    SettingCardItem(
        title = title,
        subtitle = used?.let { stringResource(Res.string.spottyfly_data_files, it.files, sizeText(it.bytes)) }
            ?: stringResource(Res.string.spottyfly_data_counting),
    )
}

@Composable
private fun LibraryDetails(collection: SpottyFlyCollection = koinInject(), plugins: PluginManager = koinInject()) {
    val status by collection.status.collectAsState()
    val installed by plugins.metadataPlugins.collectAsState()
    // HolyArrs' list is kept beside the others, whether or not it is part of the listener's library.
    val shelf = collection.shelf
    val shelved = shelf?.status?.collectAsState()?.value
    val sizes by produceState(emptyMap<String, Long>(), status, shelved) {
        value = withContext(Dispatchers.IO) {
            installed.associate { it.id to collection.sizeOnDisk(it.id) } +
                (HOLYARRS_ID to (shelf?.sizeOnDisk(HOLYARRS_ID) ?: 0L))
        }
    }
    val lines = (installed.map { Triple(it.id, it.name, status.sources[it.id]) } +
        Triple(HOLYARRS_ID, HOLYARRS_NAME, shelved?.sources?.get(HOLYARRS_ID))).mapNotNull { (id, name, source) ->
        if (source?.syncedAt == null) null
        else stringResource(Res.string.spottyfly_data_library_source, name, source.songs, sizeText(sizes[id] ?: 0))
    }
    SettingCardItem(
        title = lines.joinToString("\n").ifEmpty { stringResource(Res.string.spottyfly_data_library_none) },
        subtitle = stringResource(Res.string.spottyfly_data_library_help),
    )
}

internal data class SpottyFlyUse(val files: Int, val bytes: Long)

private val AUDIO_ENDINGS = setOf("mp3", "m4a", "mp4", "aac", "flac", "ogg", "opus", "wav", "webm", "weba")

/** The songs in a folder and the folders inside it. Other files, such as lists and pictures, are left out. */
internal fun audioUse(folder: Path, fileSystem: FileSystem = FileSystem.SYSTEM): SpottyFlyUse {
    var files = 0
    var bytes = 0L
    // A folder that isn't there yet, or can't be read, holds nothing we can report.
    runCatching {
        fileSystem.listRecursively(folder).forEach { path ->
            if (path.name.substringAfterLast('.', "").lowercase() !in AUDIO_ENDINGS) return@forEach
            val metadata = fileSystem.metadataOrNull(path) ?: return@forEach
            if (!metadata.isRegularFile) return@forEach
            files++
            bytes += metadata.size ?: 0L
        }
    }
    return SpottyFlyUse(files, bytes)
}

internal fun sizeText(bytes: Long): String {
    fun tenths(value: Double) = (value * 10).roundToInt().let { "${it / 10}.${it % 10}" }
    return when {
        bytes >= 1L shl 30 -> "${tenths(bytes.toDouble() / (1L shl 30))} GB"
        bytes >= 1L shl 20 -> "${tenths(bytes.toDouble() / (1L shl 20))} MB"
        bytes > 0 -> "${(bytes + 1023) / 1024} KB"
        else -> "0 MB"
    }
}
