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
