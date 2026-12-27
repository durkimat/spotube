package org.spotube.spotube.core.db

import androidx.datastore.preferences.core.Preferences

/**
 * What the preferences file at [path] holds, read on the calling thread with no [androidx.datastore.core.DataStore]
 * involved. Empty when there is no file yet; null when this platform has no direct reader.
 */
internal expect suspend fun readPreferencesFile(path: String): Preferences?
