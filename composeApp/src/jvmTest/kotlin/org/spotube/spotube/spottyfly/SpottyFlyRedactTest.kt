/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import org.spotube.spotube.core.diagnostics.LogRedactor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertContains
import kotlin.test.assertFalse

class SpottyFlyRedactTest {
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
    fun savedLogsDoNotNameYourServers() {
        val redactor = LogRedactor(hideServers = true)
        val clean = redactor.redact(
            "Request failed host=music.example.org error=ConnectException at https://music.example.org:8920/Items"
        )
        assertFalse("example.org" in clean, clean)
        assertContains(clean, "https://<server>:8920/Items")
        assertContains(redactor.redact("Request failed host=localhost"), "host=localhost")
    }

    @Test
    fun `the private part of a relay address is hidden`() {
        val key = "0123456789abcdef".repeat(2)
        assertEquals("url=127.0.0.1/<token>/song/1", spottyFlyRedact("url=127.0.0.1/$key/song/1"))
        assertEquals("http://127.0.0.1:14791/<token>/song/1/2", spottyFlyRedact("http://127.0.0.1:14791/$key/song/1/2"))
    }
}
