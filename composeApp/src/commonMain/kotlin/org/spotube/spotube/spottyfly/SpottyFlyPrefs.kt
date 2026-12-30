/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okio.FileSystem
import okio.Path
import okio.SYSTEM

/**
 * SpottyFly's own settings, kept out of `UserSettings` so upstream changes to that model never
 * clash with ours. Each switch is a marker file in [dir].
 */
class SpottyFlyPrefs(private val dir: Path, private val fileSystem: FileSystem = FileSystem.SYSTEM) {
    private val standard = dir / "use_standard_interface"
    private val themed = dir / "theme_installed"

    private val _enabled = MutableStateFlow(!fileSystem.exists(standard))
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    fun setEnabled(value: Boolean) {
        if (value) fileSystem.delete(standard) else mark(standard)
        _enabled.value = value
    }

    private val foldFile = dir / "folded_sections"
    private val _folds = MutableStateFlow(
        if (fileSystem.exists(foldFile)) fileSystem.read(foldFile) { readUtf8() }.lines().filter { it.isNotBlank() }.toSet()
        else emptySet()
    )

    /** The sections the user has folded or unfolded away from how they start. */
    val folds: StateFlow<Set<String>> = _folds.asStateFlow()

    fun toggleFold(key: String) {
        val next = _folds.value.let { if (key in it) it - key else it + key }
        fileSystem.createDirectories(dir)
        fileSystem.write(foldFile) { writeUtf8(next.joinToString("\n")) }
        _folds.value = next
    }

    private val homeFile = dir / "home_categories"
    private val _homeCategories = MutableStateFlow(
        if (!fileSystem.exists(homeFile)) emptyList()
        else fileSystem.read(homeFile) { readUtf8() }.lines().filter { '\t' in it }
            .map { it.substringBefore('\t') to it.substringAfter('\t') }
    )

    /** The categories the user has put on Home, as id and name, in the order they were added. */
    val homeCategories: StateFlow<List<Pair<String, String>>> = _homeCategories.asStateFlow()

    fun toggleHomeCategory(id: String, name: String) {
        val now = _homeCategories.value
        val next = if (now.any { it.first == id }) now.filterNot { it.first == id } else now + (id to name)
        fileSystem.createDirectories(dir)
        fileSystem.write(homeFile) {
            writeUtf8(next.joinToString("\n") { (one, called) -> "$one\t${called.replace('\n', ' ')}" })
        }
        _homeCategories.value = next
    }

    private val mobile = dir / "download_on_mobile_data"
    private val _mobileDownloads = MutableStateFlow(fileSystem.exists(mobile))

    /** Off unless the user turns it on. */
    val mobileDownloads: StateFlow<Boolean> = _mobileDownloads.asStateFlow()

    fun setMobileDownloads(value: Boolean) {
        if (value) mark(mobile) else fileSystem.delete(mobile)
        _mobileDownloads.value = value
    }

    private val backups = dir / "backup_sources"
    private val _backupSources = MutableStateFlow(
        if (fileSystem.exists(backups)) fileSystem.read(backups) { readUtf8() }.lines().filter { it.isNotBlank() }
        else emptyList()
    )

    /** The backup sources chosen in builds before the ordered list; they seed it. */
    val backupSources: StateFlow<List<String>> = _backupSources.asStateFlow()

    private val sourceList = dir / "sources"
    private val _sources = MutableStateFlow(
        if (fileSystem.exists(sourceList)) fileSystem.read(sourceList) { readUtf8() }.lines()
            .filter { it.isNotBlank() }
            .map { SpottyFlySource(it.removePrefix("-"), !it.startsWith("-")) }
        else null
    )

    /** The music sources in order of preference, or null if the list has never been changed. */
    val sources: StateFlow<List<SpottyFlySource>?> = _sources.asStateFlow()

    fun setSources(value: List<SpottyFlySource>) {
        fileSystem.createDirectories(dir)
        fileSystem.write(sourceList) { writeUtf8(value.joinToString("\n") { if (it.on) it.id else "-" + it.id }) }
        _sources.value = value
    }

    private val castFormats = dir / "cast_formats"

    private fun readCastFormats(): Map<String, String> =
        if (!fileSystem.exists(castFormats)) emptyMap()
        else fileSystem.read(castFormats) { readUtf8() }.lines()
            .filter { '\t' in it }
            .associate { it.substringBefore('\t') to it.substringAfter('\t') }

    /** The form of song that worked on a DLNA player, by name of the form. */
    fun castFormat(player: String): String? = readCastFormats()[player]

    fun setCastFormat(player: String, format: String) {
        val all = readCastFormats() + (player to format)
        fileSystem.createDirectories(dir)
        fileSystem.write(castFormats) { writeUtf8(all.entries.joinToString("\n") { "${it.key}\t${it.value}" }) }
    }

    private val lyricsList = dir / "lyrics_sources"
    private val _lyricsSources = MutableStateFlow(
        if (fileSystem.exists(lyricsList)) fileSystem.read(lyricsList) { readUtf8() }.lines()
            .filter { it.isNotBlank() }
            .map { SpottyFlySource(it.removePrefix("-"), !it.startsWith("-")) }
        else null
    )

    /** The lyrics sources in order of preference, or null if the list has never been changed. */
    val lyricsSources: StateFlow<List<SpottyFlySource>?> = _lyricsSources.asStateFlow()

    fun setLyricsSources(value: List<SpottyFlySource>) {
        fileSystem.createDirectories(dir)
        fileSystem.write(lyricsList) { writeUtf8(value.joinToString("\n") { if (it.on) it.id else "-" + it.id }) }
        _lyricsSources.value = value
    }

    private val radioList = dir / "radio_sources"
    private val _radioSources = MutableStateFlow(
        if (fileSystem.exists(radioList)) fileSystem.read(radioList) { readUtf8() }.lines()
            .filter { it.isNotBlank() }
            .map { SpottyFlySource(it.removePrefix("-"), !it.startsWith("-")) }
        else null
    )

    /** Who is asked for a song radio, in order, or null if the list has never been changed. */
    val radioSources: StateFlow<List<SpottyFlySource>?> = _radioSources.asStateFlow()

    fun setRadioSources(value: List<SpottyFlySource>) {
        fileSystem.createDirectories(dir)
        fileSystem.write(radioList) { writeUtf8(value.joinToString("\n") { if (it.on) it.id else "-" + it.id }) }
        _radioSources.value = value
    }

    private val libraryList = dir / "library_sources"
    private val _librarySources = MutableStateFlow(
        if (fileSystem.exists(libraryList)) fileSystem.read(libraryList) { readUtf8() }.lines()
            .filter { it.isNotBlank() }
            .map { SpottyFlySource(it.removePrefix("-"), !it.startsWith("-")) }
        else null
    )

    /** The services whose libraries are combined, in order, or null if the list has never been changed. */
    val librarySources: StateFlow<List<SpottyFlySource>?> = _librarySources.asStateFlow()

    fun setLibrarySources(value: List<SpottyFlySource>) {
        fileSystem.createDirectories(dir)
        fileSystem.write(libraryList) { writeUtf8(value.joinToString("\n") { if (it.on) it.id else "-" + it.id }) }
        _librarySources.value = value
    }

    private val libraryOrderFile = dir / "library_order"

    /** The order last used, for the moment at start-up before the plugins are known. */
    var libraryOrder: List<String>
        get() = if (fileSystem.exists(libraryOrderFile)) {
            fileSystem.read(libraryOrderFile) { readUtf8() }.lines().filter { it.isNotBlank() }
        } else emptyList()
        set(value) {
            fileSystem.createDirectories(dir)
            fileSystem.write(libraryOrderFile) { writeUtf8(value.joinToString("\n")) }
        }

    private val offlineFlag = dir / "offline"
    private val _offline = MutableStateFlow(fileSystem.exists(offlineFlag))

    /** Offline mode: behave as though there were no connection. */
    val offline: StateFlow<Boolean> = _offline.asStateFlow()

    fun setOffline(value: Boolean) {
        setFlag(offlineFlag, value)
        _offline.value = value
    }

    private val noTuningFlag = dir / "no_tuning_noise"
    private val _tuningNoise = MutableStateFlow(!fileSystem.exists(noTuningFlag))

    /** Whether changing station sounds like turning an old radio's dial. */
    val tuningNoise: StateFlow<Boolean> = _tuningNoise.asStateFlow()

    fun setTuningNoise(value: Boolean) {
        setFlag(noTuningFlag, !value)
        _tuningNoise.value = value
    }

    private val noUpgradeFlag = dir / "no_holyarrs_upgrades"
    private val _holyUpgrades = MutableStateFlow(!fileSystem.exists(noUpgradeFlag))

    /** Whether downloads are replaced by HolyArrs' copies when those are clearly better. */
    val holyUpgrades: StateFlow<Boolean> = _holyUpgrades.asStateFlow()

    fun setHolyUpgrades(value: Boolean) {
        setFlag(noUpgradeFlag, !value)
        _holyUpgrades.value = value
    }

    private val noInfoFlag = dir / "no_online_info"
    private val _onlineInfo = MutableStateFlow(!fileSystem.exists(noInfoFlag))

    /** Whether the player looks up artists and songs on Wikipedia and MusicBrainz. */
    val onlineInfo: StateFlow<Boolean> = _onlineInfo.asStateFlow()

    fun setOnlineInfo(value: Boolean) {
        setFlag(noInfoFlag, !value)
        _onlineInfo.value = value
    }

    private val gridFlag = dir / "library_grid"
    private val _libraryGrid = MutableStateFlow(fileSystem.exists(gridFlag))

    /** Whether the library shows covers in a grid rather than a list. */
    val libraryGrid: StateFlow<Boolean> = _libraryGrid.asStateFlow()

    fun setLibraryGrid(value: Boolean) {
        setFlag(gridFlag, value)
        _libraryGrid.value = value
    }

    private fun setFlag(flag: Path, on: Boolean) {
        fileSystem.createDirectories(dir)
        if (on) fileSystem.write(flag) {} else fileSystem.delete(flag, mustExist = false)
    }

    private val levelsFile = dir / "quality"
    private val _levels = MutableStateFlow(
        (if (fileSystem.exists(levelsFile)) fileSystem.read(levelsFile) { readUtf8() }.lines() else emptyList()).let { lines ->
            List(3) { at -> SpottyFlyLevel.entries.firstOrNull { it.name == lines.getOrNull(at) } ?: SpottyFlyLevel.High }
        }
    )

    /** Quality for streaming on Wi-Fi, streaming on mobile data, and downloads. */
    val levels: StateFlow<List<SpottyFlyLevel>> = _levels.asStateFlow()

    fun setLevel(at: Int, level: SpottyFlyLevel) {
        val value = _levels.value.toMutableList().also { it[at] = level }
        fileSystem.createDirectories(dir)
        fileSystem.write(levelsFile) { writeUtf8(value.joinToString("\n") { it.name }) }
        _levels.value = value
    }

    private val losslessFile = dir / "lossless_downloads"
    private val _lossless = MutableStateFlow(
        readText(losslessFile).let { saved -> SpottyFlyLossless.entries.firstOrNull { it.name == saved } }
            ?: SpottyFlyLossless.Convert
    )

    /** What is done with a song that only comes in lossless, when downloads aren't set to Lossless. */
    val lossless: StateFlow<SpottyFlyLossless> = _lossless.asStateFlow()

    fun setLossless(value: SpottyFlyLossless) {
        writeText(losslessFile, value.name)
        _lossless.value = value
    }

    private val spaceFile = dir / "download_space"
    private val _downloadSpace = MutableStateFlow(readText(spaceFile).toLongOrNull() ?: 0L)

    /** The most that downloads may take, in bytes, or 0 for no limit. */
    val downloadSpace: StateFlow<Long> = _downloadSpace.asStateFlow()

    fun setDownloadSpace(bytes: Long) {
        writeText(spaceFile, bytes.toString())
        _downloadSpace.value = bytes
    }

    private fun readText(file: Path): String =
        if (fileSystem.exists(file)) fileSystem.read(file) { readUtf8() }.trim() else ""

    private fun writeText(file: Path, text: String) {
        fileSystem.createDirectories(dir)
        fileSystem.write(file) { writeUtf8(text) }
    }

    private val assistant = dir / "music_assistant"
    private val _musicAssistant = MutableStateFlow(
        if (fileSystem.exists(assistant)) {
            val lines = fileSystem.read(assistant) { readUtf8() }.lines()
            lines.getOrElse(0) { "" } to lines.getOrElse(1) { "" }
        } else "" to ""
    )

    /** Music Assistant's address and sign-in token, as typed. */
    val musicAssistant: StateFlow<Pair<String, String>> = _musicAssistant.asStateFlow()

    fun setMusicAssistant(address: String, token: String) {
        val value = address.trim() to token.trim()
        fileSystem.createDirectories(dir)
        fileSystem.write(assistant) { writeUtf8(value.first + "\n" + value.second) }
        _musicAssistant.value = value
    }

    /** Whether the bundled theme has been applied once; afterwards the user's choice wins. */
    var themeInstalled: Boolean
        get() = fileSystem.exists(themed)
        set(value) {
            if (value) mark(themed) else fileSystem.delete(themed)
        }

    /** Whether the start-up request for the home network has been made. */
    var askedForNetwork: Boolean
        get() = fileSystem.exists(dir / "asked_for_network")
        set(value) {
            if (value) mark(dir / "asked_for_network") else fileSystem.delete(dir / "asked_for_network")
        }

    /** Whether a plugin that comes with the app has been added; one removed since stays removed. */
    fun bundledAdded(marker: String) = fileSystem.exists(dir / marker)

    fun noteBundled(marker: String) = mark(dir / marker)

    private val calm = dir / "calm_theme_installed"
    private val calmAt = dir / "calm_theme_version"

    /** The version of the Calm Glass theme last added to the theme list; 0 if it never was. */
    var calmVersion: Int
        get() = when {
            fileSystem.exists(calmAt) -> fileSystem.read(calmAt) { readUtf8() }.trim().toIntOrNull() ?: 0
            // Build 18 only noted that it had added it.
            fileSystem.exists(calm) -> 1
            else -> 0
        }
        set(value) {
            fileSystem.createDirectories(dir)
            fileSystem.write(calmAt) { writeUtf8(value.toString()) }
        }

    private fun mark(file: Path) {
        fileSystem.createDirectories(dir)
        fileSystem.write(file) {}
    }
}
