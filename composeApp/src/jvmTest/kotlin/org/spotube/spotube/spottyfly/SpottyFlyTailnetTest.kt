/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import io.ktor.client.HttpClient
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

class SpottyFlyTailnetTest {
    private class Engine(var works: Boolean = true) : SpottyFlyTailnetEngine {
        override var joined = false
        val starts = mutableListOf<String>()
        val targets = mutableListOf<String>()
        var stops = 0

        override fun start(authKey: String): SpottyFlyTailnetEngine.Link {
            starts += authKey
            check(works)
            joined = true
            return object : SpottyFlyTailnetEngine.Link {
                override fun proxy(target: String) = 1234.also { targets += target }
                override fun stop() { stops++ }
            }
        }

        override fun forget() { joined = false }
    }

    private val engine = Engine()
    private val tailnet = SpottyFlyTailnet(engine) { HttpClient() }

    @Test
    fun nothingIsStartedUntilItIsNeeded() = runBlocking {
        engine.joined = true
        val later = SpottyFlyTailnet(engine) { HttpClient() }
        assertEquals(emptyList(), engine.starts)
        val client = assertNotNull(later.client("http://10.1.2.3:6262"))
        assertSame(client, later.client("http://10.1.2.3:6262"))
        assertEquals(listOf(""), engine.starts)
        assertEquals(listOf("10.1.2.3:6262"), engine.targets)
        later.rest()
        assertEquals(1, engine.stops)
    }

    @Test
    fun anAccessTokenIsNeverUsed() = runBlocking {
        assertEquals(TailnetCheck.ApiKey, tailnet.join("tskey-api-abc"))
        assertEquals(emptyList(), engine.starts)
        assertNull(tailnet.client("http://holyarrs:6262"))
    }

    @Test
    fun aKeyThatFailsLeavesNothingBehind() = runBlocking {
        engine.works = false
        assertEquals(TailnetCheck.Failed, tailnet.join("tskey-auth-abc"))
        assertEquals(false, tailnet.joined.value)
        engine.works = true
        assertEquals(TailnetCheck.Joined, tailnet.join(" tskey-auth-abc "))
        assertEquals("tskey-auth-abc", engine.starts.last())
        tailnet.leave()
        assertEquals(false, engine.joined)
    }
}
