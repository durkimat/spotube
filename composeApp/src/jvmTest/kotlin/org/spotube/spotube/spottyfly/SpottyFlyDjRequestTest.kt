package org.spotube.spotube.spottyfly

import java.lang.reflect.Proxy
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toPath
import org.spotube.plugin_interfaces.plugin_apis.metadata.artist.MetadataArtist
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.audioplayer.AudioPlayerQueue
import org.spotube.spotube.core.audioplayer.QueueEntry

class SpottyFlyDjRequestTest {
    /** A queue that only does what the DJ asks of it. */
    private class Queue {
        val entries = MutableStateFlow<List<QueueEntry>>(emptyList())
        val current = MutableStateFlow<QueueEntry?>(null)
        @Suppress("UNCHECKED_CAST")
        val queue = Proxy.newProxyInstance(
            AudioPlayerQueue::class.java.classLoader, arrayOf(AudioPlayerQueue::class.java),
        ) { _, method, args ->
            when (method.name) {
                "getQueueFlow" -> entries
                "getCurrentQueueEntryFlow" -> current
                "load" -> { entries.value = args!![0] as List<QueueEntry>; current.value = entries.value.first(); Unit }
                "addAllToQueue" -> { entries.value += args!![0] as List<QueueEntry>; Unit }
                "getQueue" -> entries.value
                "getCurrentQueueEntry" -> current.value
                else -> Unit
            }
        } as AudioPlayerQueue

        val titles get() = entries.value.map { (it as QueueEntry.StreamingTrack).track.title }
    }

    private fun track(name: String) = MetadataTrack(
        id = name, title = name, durationMs = 200_000, trackNumber = null, discNumber = null,
        artists = listOf(MetadataArtist.Basic(id = "A", name = "A", thumbnails = emptyList(), externalUri = "")),
        album = null, thumbnails = null, explicit = null, popularity = null, isrcCode = null, externalUri = null,
    )

    private fun dj(
        queue: Queue,
        answer: AiAnswer,
        scope: CoroutineScope,
        find: suspend (Wanted) -> MetadataTrack? = { track(it.title) },
    ) = SpottyFlyDj(
        dir = createTempDirectory("dj").toString().toPath(),
        queue = queue.queue,
        pool = { emptyList() },
        fresh = { emptyList() },
        playable = { it.title != "Silent" },
        pools = { emptyMap() },
        voice = null,
        duck = {},
        elsewhere = { false },
        notChosen = {},
        tempos = { emptyMap() },
        blend = SpottyFlyBlend(),
        playOrPause = {},
        scope = scope,
        ai = { answer },
        find = find,
    )

    private fun songs(vararg names: String) = AiAnswer.Songs(names.map { Wanted(it, "A") })

    private fun run(block: suspend CoroutineScope.(CoroutineScope) -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + kotlinx.coroutines.Job(coroutineContext.job))
        block(scope)
        scope.coroutineContext.job.cancel()
    }

    private suspend fun settle() = repeat(200) { kotlinx.coroutines.yield() }

    @Test
    fun playsWhatCanBeFoundAndPlayed() = run { scope ->
        val queue = Queue()
        val dj = dj(queue, songs("One", "Two", "Silent", "Missing", "Five", "Six"), scope) {
            if (it.title == "Missing") null else track(it.title)
        }
        dj.request("songs for the shower")
        settle()
        assertEquals(listOf("One", "Two", "Five", "Six"), queue.titles)
        assertTrue(dj.state.value.on)
        assertFalse(dj.state.value.asking)
        assertEquals(DjTheme.Asked, dj.state.value.theme)
        dj.stop()
    }

    @Test
    fun saysWhyNothingCameOfIt() = run { scope ->
        val queue = Queue()
        val refused = dj(queue, AiAnswer.Failed(AiProblem.Refused), scope)
        refused.request("anything")
        settle()
        assertEquals(AiProblem.Refused, refused.state.value.askProblem)
        val none = dj(queue, songs("Silent"), scope)
        none.request("anything")
        settle()
        assertTrue(none.state.value.askEmpty)
        assertFalse(none.state.value.on)
        assertTrue(queue.titles.isEmpty())
    }
}
