package org.spotube.spotube.core.db

import androidx.datastore.preferences.core.Preferences

internal actual suspend fun readPreferencesFile(path: String): Preferences? = null
