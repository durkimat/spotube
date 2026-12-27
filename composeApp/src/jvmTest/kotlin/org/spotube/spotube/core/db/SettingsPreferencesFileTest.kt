package org.spotube.spotube.core.db

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toOkioPath
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SettingsPreferencesFileTest {
    @Test
    fun readsWhatDataStoreWrote() = runBlocking {
        val folder = Files.createTempDirectory("settings").toFile()
        val file = folder.resolve("spotube.preferences_pb")
        val job = Job()
        try {
            assertTrue(readPreferencesFile(file.path)!!.asMap().isEmpty())
            val store = PreferenceDataStoreFactory.createWithPath(
                scope = CoroutineScope(Dispatchers.IO + job),
                produceFile = { file.toOkioPath() },
            )
            val key = stringPreferencesKey("user_settings")
            store.edit { it[key] = "{\"volume\":0.5}" }
            assertEquals("{\"volume\":0.5}", readPreferencesFile(file.path)!![key])
        } finally {
            job.cancelAndJoin()
            folder.deleteRecursively()
        }
        Unit
    }
}
