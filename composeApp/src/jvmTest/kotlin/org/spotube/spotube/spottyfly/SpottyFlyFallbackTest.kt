package org.spotube.spotube.spottyfly

import co.touchlab.kermit.Logger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.spotube.plugin_interfaces.plugin_apis.audio.AudioSource
import org.spotube.plugin_interfaces.plugin_apis.audio.AudioStream
import org.spotube.spotube.core.server.FakeAudioAPI
import org.spotube.spotube.core.server.FakeAudioPluginService
import org.spotube.spotube.core.server.FakeAudioPluginSource
import org.spotube.spotube.core.server.FakeStreamingAudioPlayerQueue
import org.spotube.spotube.core.server.FakeTrackSourceRepository
import org.spotube.spotube.core.server.FakeUserSettingsSource
import org.spotube.spotube.core.server.StreamingUrlRepository
import org.spotube.spotube.core.ui.component.previewTracks
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SpottyFlyFallbackTest {
    private val track = previewTracks().first()

    private fun supplying(url: String) = FakeAudioAPI(
        onGetStreamsByTrack = {
            listOf(
                AudioSource.Streamed(
                    id = url, title = "t", artist = "a", album = null, thumbnails = emptyList(),
                    externalUri = null, confidence = 1f,
                    streams = listOf(AudioStream.Lossy(url = url, codec = "opus", bitrate = 160, container = "webm")),
                )
            )
        }
    )

    private val broken = FakeAudioPluginService("main", FakeAudioAPI(onGetStreamsByTrack = { error("down") }))
    private val main = FakeAudioPluginService("main", supplying("https://main"))
    private val second = FakeAudioPluginService("second", supplying("https://second"))
    private val third = FakeAudioPluginService("third", supplying("https://third"))
    private var time = 1_000_000_000L
    private val chosen = MutableStateFlow(listOf("second", "third"))
    private val fallback = SpottyFlyFallback(
        chosen, { ids -> ids.map { id -> listOf(second, third).first { it.pluginId == id } } }, now = { time },
    )
    private val matches = FakeTrackSourceRepository()

    private fun repository(mainPlugin: FakeAudioPluginService) = StreamingUrlRepository(
        pluginManager = FakeAudioPluginSource(mainPlugin),
        audioPlayerQueue = FakeStreamingAudioPlayerQueue(),
        matchedTracksRepository = matches,
        settingsRepository = FakeUserSettingsSource(),
        fallback = fallback,
    )

    @BeforeTest
    fun setup() {
        startKoin { modules(module { factory { (tag: String?) -> Logger.withTag(tag ?: "test") } }) }
    }

    @AfterTest
    fun teardown() = stopKoin()

    @Test
    fun usesTheMainSourceWhileItWorks() = runTest {
        assertEquals("https://main", repository(main).resolveStreamInfo(track)?.url)
        assertEquals(0, second.audioAPI.getStreamsByTrackCallCount)
    }

    @Test
    fun movesOnWhenTheMainSourceFailsWithoutSavingTheBackupsMatch() = runTest {
        matches.seed(track, AudioSource.Basic("chosen", "t", "a", null, emptyList(), null, 1f), "main")
        val repository = repository(broken)
        assertEquals("https://second", repository.resolveStreamInfo(track)?.url)
        assertEquals("main", matches.rawEntryFor(track.id)?.pluginId)
        // The next request is answered from the cache.
        repository.resolveStreamInfo(track)
        assertEquals(1, second.audioAPI.getStreamsByTrackCallCount)
    }

    @Test
    fun refusedAudioGoesToTheNextSourceAndRoundAgain() = runTest {
        val repository = repository(main)
        suspend fun next(): String? {
            time += 1
            return repository.resolveStreamInfo(track, forceRefresh = true)?.url
        }
        assertEquals("https://main", next())
        repository.sourceFailed(track.id)
        assertEquals("https://second", next())
        repository.sourceFailed(track.id)
        assertEquals("https://third", next())
        repository.sourceFailed(track.id)
        assertEquals("https://main", next())
        // Choosing another version by hand starts afresh.
        repository.sourceFailed(track.id)
        repository.invalidateCachedAlternatives(track.id)
        assertEquals("https://main", next())
    }

    @Test
    fun withoutBackupsOnlyTheMainSourceIsAsked() = runTest {
        chosen.value = emptyList()
        assertNull(repository(broken).resolveStreamInfo(track))
        assertEquals(0, second.audioAPI.getStreamsByTrackCallCount)
    }
}
