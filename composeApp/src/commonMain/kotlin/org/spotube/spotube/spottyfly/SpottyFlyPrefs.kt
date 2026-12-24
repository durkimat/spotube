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

    /** Ids of the audio plugins to try when the main one fails, in the order to try them. */
    val backupSources: StateFlow<List<String>> = _backupSources.asStateFlow()

    fun setBackupSource(id: String, on: Boolean) {
        val value = _backupSources.value - id + (if (on) listOf(id) else emptyList())
        fileSystem.createDirectories(dir)
        fileSystem.write(backups) { writeUtf8(value.joinToString("\n")) }
        _backupSources.value = value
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

    private fun mark(file: Path) {
        fileSystem.createDirectories(dir)
        fileSystem.write(file) {}
    }
}
