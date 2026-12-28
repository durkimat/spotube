package org.spotube.spotube.spottyfly

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toOkioPath
import org.spotube.plugin_interfaces.plugin_apis.scrobble.ScrobbleAPI
import org.spotube.plugin_interfaces.plugin_apis.scrobble.ScrobbleTrack
import org.spotube.spotube.core.network.connectivity.NetworkStatus
import org.spotube.spotube.core.zipline.PluginService
import org.spotube.spotube.core.zipline.PluginServiceScope

@OptIn(ExperimentalCoroutinesApi::class)
class SpottyFlyListensTest {
    private class Service(override val pluginId: String = "listens") : PluginService {
        val taken = mutableListOf<ScrobbleTrack>()
        var down = false
        var refuses: String? = null
        override val loggedInFlow: StateFlow<Boolean> = MutableStateFlow(true)
        override suspend fun start() = Unit
        override suspend fun stop() = Unit
        override suspend fun <T> use(block: suspend PluginServiceScope.() -> T): T {
            val api = object : ScrobbleAPI {
                override suspend fun scrobble(track: ScrobbleTrack) {
                    check(!down && track.trackName != refuses) { "HTTP 503" }
                    taken += track
                }
            }
            return PluginServiceScope(mapOf(ScrobbleAPI::class to api)).block()
        }
    }

    private val file = java.nio.file.Files.createTempDirectory("listens").toFile().resolve("unsent.json").toOkioPath()
    private val status = MutableStateFlow(NetworkStatus.Online)
    private val service = Service()
    private val plugin = MutableStateFlow<PluginService?>(service)

    private fun TestScope.listens() = SpottyFlyListens(
        file, { status.value == NetworkStatus.Online }, status, plugin, backgroundScope,
    )

    private fun track(name: String, at: Long = 1_700_000_000) = ScrobbleTrack(
        timestamp = at, trackId = name, artistId = "a", albumId = null, trackName = name, artistName = "Artist",
        albumName = null, streamingProvider = "unknown", durationMs = 200_000,
    )

    @Test
    fun aListenHeardOfflineGoesWhenBackOnlineWithItsOwnTime() = runTest {
        status.value = NetworkStatus.Offline
        val listens = listens().also { it.start() }
        listens.add("listens", track("one", 100))
        listens.add("listens", track("two", 200))
        runCurrent()
        assertEquals(0, service.taken.size)

        status.value = NetworkStatus.Online
        runCurrent()
        assertEquals(listOf(100L, 200L), service.taken.map { it.timestamp })
        assertEquals(0, listens.waiting())
    }

    @Test
    fun aFailedSendSurvivesARestartAndIsTriedAgainLater() = runTest {
        service.down = true
        listens().add("listens", track("one"))

        val again = listens().also { it.start() }
        runCurrent()
        assertEquals(1, again.waiting())

        service.down = false
        advanceTimeBy(11.minutes)
        assertEquals(listOf("one"), service.taken.map { it.trackName })
        assertEquals(0, again.waiting())
    }

    @Test
    fun aListenAlwaysRefusedIsGivenUpButNeverWhileNothingGetsThrough() = runTest {
        val listens = listens()
        service.down = true
        listens.add("listens", track("bad"))
        repeat(20) { listens.flush() }
        assertEquals(1, listens.waiting())

        service.down = false
        service.refuses = "bad"
        repeat(5) { listens.add("listens", track("good $it")) }
        assertEquals(5, service.taken.size)
        assertEquals(0, listens.waiting())
    }

    @Test
    fun aListenForAnotherServiceWaitsForIt() = runTest {
        val listens = listens()
        listens.add("other", track("one"))
        assertEquals(1, listens.waiting())
        assertEquals(0, service.taken.size)
    }
}
