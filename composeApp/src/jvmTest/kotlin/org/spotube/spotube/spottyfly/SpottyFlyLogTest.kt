/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import co.touchlab.kermit.Severity
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.SYSTEM
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SpottyFlyLogTest {
    @Test
    fun secretsAndServerNamesAreTakenOut() {
        val clean = spottyFlyRedact(
            """
            GET https://someone:pw1@music.example.org:8920/Audio/abc/stream?api_key=KEY11111&x=1
            Authorization: Bearer KEY22222222
            MediaBrowser Client="a", Token="KEY33333"
            {"access_token":"KEY44444","password": "KEY55555"}
            Unable to resolve host "nas.example.org": No address
            Failed to connect to nas.example.org/203.0.113.9:8096
            signed in as person@example.org, saving to /home/someone/x
            http://192.168.1.20:49152/cast/KEY66666.mp3 file:///storage/KEY77777
            jwt eyJhbGciOi.eyJzdWIiOiJ4.c2lnbmF0dXJl
            """.trimIndent(),
        )
        for (secret in listOf("KEY", "pw1", "example.org", "203.0.113.9", "someone", "person@", "eyJ")) {
            assertFalse(secret in clean, "$secret left in:\n$clean")
        }
        assertContains(clean, "https://<server>:8920/Audio/abc/stream?<removed>")
        assertContains(clean, "http://192.168.1.20:49152/cast/<token>")
    }

    @Test
    fun localAddressesStay() {
        val line = "failed to connect to /10.0.2.2 (port 8096); http://127.0.0.1:14769/stream/521b82f9676123d93b2dbf237c30abdb"
        assertContains(spottyFlyRedact(line), line)
    }

    @Test
    fun exportHasMessagesAndTheCrashButNotDebugChatter() = runBlocking {
        val dir = createTempDirectory("spottyfly-log").toString().toPath()
        val log = SpottyFlyLog(dir, limit = 200)
        assertFalse(log.isLoggable("x", Severity.Debug))
        repeat(10) { log.log(Severity.Warn, "message number $it token=KEY12345", "SpottyFly", null) }
        log.crash(IllegalStateException("it broke"))
        val text = log.export("header line")
        assertTrue(text.startsWith("header line"))
        assertContains(text, "message number 9 token=<removed>")
        assertContains(text, "it broke")
        assertFalse("KEY12345" in text)
        // Old messages are dropped rather than growing for ever.
        assertFalse("message number 0" in text)
        FileSystem.SYSTEM.deleteRecursively(dir)
    }
}
