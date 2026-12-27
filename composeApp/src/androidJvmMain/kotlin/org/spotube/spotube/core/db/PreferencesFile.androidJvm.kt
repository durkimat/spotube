package org.spotube.spotube.core.db

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.datastore.preferences.core.emptyPreferences
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.buffer
import okio.use

internal actual suspend fun readPreferencesFile(path: String): Preferences? {
    val file = path.toPath()
    if (!FileSystem.SYSTEM.exists(file)) return emptyPreferences()
    return FileSystem.SYSTEM.source(file).buffer().use { PreferencesSerializer.readFrom(it) }
}
