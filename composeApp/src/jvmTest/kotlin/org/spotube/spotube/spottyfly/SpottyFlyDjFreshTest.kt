/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.content.TextContent
import java.lang.reflect.Proxy
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okio.Path.Companion.toPath
import org.spotube.plugin_interfaces.plugin_apis.metadata.artist.MetadataArtist
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.core.audioplayer.AudioPlayerQueue
import org.spotube.spotube.core.audioplayer.QueueEntry

class SpottyFlyDjFreshTest {
    private fun track(name: String) = MetadataTrack(
        id = name, title = name, durationMs = 200_000, trackNumber = null, discNumber = null,
        artists = listOf(MetadataArtist.Basic(id = "A", name = "The Killers", thumbnails = emptyList(), externalUri = "")),
        album = null, thumbnails = null, explicit = null, popularity = null, isrcCode = null, externalUri = null,
    )

    @Test
    fun onlyFitLinesAreSpoken() {
        val names = listOf("Sex on Fire", "Kings of Leon", "The Killers")
        assertTrue(fitToSay("Och, here's Sex on Fire from Kings of Leon, after The Killers!", names))
        assertTrue(fitToSay("A class act next: hello, Scunthorpe.", emptyList()))
        listOf(
            "What a bloody good tune.", "Damn, that was nice.", "This one is sexy.", "Grab a beer for this one.",
            "SHIT, sorry.", "This one will kill you.", "", "Listen at www.example.com", "*buzzes* Here we go",
            "Party time 🎉", "la ".repeat(100),
        ).forEach { assertFalse(fitToSay(it, names), it) }
    }

    @Test
    fun theRequestAsksForCleanGentleLinesAndNamesNoListener() {
        val writing = DjWriting(
            DjCharacter.Hamish, "spotlight",
            listOf(DjChange(DjSong(track("One")), DjSong(track("Two")), listOf("faster", "newer"))),
            listOf("Said before."), hour = 20,
        )
        val prompt = freshPrompt(writing)
        assertTrue("Hamish" in prompt && "evening" in prompt && "Said before." in prompt)
        assertTrue("1. from \"One\" by \"The Killers\" to \"Two\" by \"The Killers\"" in prompt)
        assertTrue("faster and newer" in prompt)
        listOf("gently funny", "No swearing", "Nothing sexual").forEach { assertTrue(it in FRESH_SYSTEM) }
        assertEquals(listOf("a", "", "b"), parseLines("```json\n{\"lines\": [\"a\", 3, \" b \"]}\n```"))
        assertTrue(parseLines("no").isEmpty())
    }

    @Test
    fun writesOnlyWithTheSwitchOnWhichStartsOn() = runBlocking {
        var sent = ""
        val ai = SpottyFlyAi(
            HttpClient(MockEngine { request ->
                (request.body as? TextContent)?.let { sent = it.text }
                respond("""{"choices":[{"message":{"content":"{\"lines\":[\"Next up\"]}"}}]}""")
            }),
            createTempDirectory("ai").toString().toPath() / "aidj.json",
        )
        val writing = DjWriting(DjCharacter.Fly, "mix", emptyList(), emptyList())
        assertEquals(AiAnswer.Failed(AiProblem.NotSetUp), ai.write(writing))
        ai.connect(AiService.Gemini, "key")
        assertEquals(AiAnswer.Lines(listOf("Next up")), ai.write(writing))
        assertTrue("No swearing" in sent)
        ai.freshLines(false)
        sent = ""
        assertEquals(AiAnswer.Failed(AiProblem.NotSetUp), ai.write(writing))
        assertEquals("", sent)
    }

    @Test
    fun saysTheWrittenLineAtAChangeAndABuiltInOneForAnUnfitOne() = runBlocking {
        val scope = CoroutineScope(coroutineContext + Job(coroutineContext.job))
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
        var asked: DjWriting? = null
        val dj = SpottyFlyDj(
            dir = createTempDirectory("dj").toString().toPath(),
            queue = queue,
            pool = { emptyList() },
            fresh = { emptyList() },
            playable = { true },
            pools = { mapOf("next_fly" to listOf("Built in: {song}.")) },
            voice = object : SpottyFlyVoice {
                override suspend fun say(text: String, style: SpottyFlyVoiceStyle) = true
                override fun stop() {}
            },
            duck = {},
            elsewhere = { false },
            notChosen = {},
            tempos = { emptyMap() },
            blend = SpottyFlyBlend(),
            playOrPause = {},
            scope = scope,
            ai = { AiAnswer.Songs(listOf("One", "Two", "Three").map { Wanted(it, "The Killers") }) },
            find = { track(it.title) },
            writer = { writing ->
                asked = writing
                AiAnswer.Lines(listOf("Fresh as a daisy, here's Two.", "Damn, here's Three."))
            },
        )
        suspend fun until(condition: () -> Boolean) = withTimeout(5_000) { while (!condition()) delay(10) }
        dj.request("anything")
        until { dj.state.value.on && asked != null }
        delay(100)
        current.value = entries.value[1]
        until { dj.state.value.line == "Fresh as a daisy, here's Two." }
        current.value = entries.value[2]
        until { dj.state.value.line.startsWith("Built in: Three.") }
        assertEquals(2, asked!!.changes.size)
        scope.coroutineContext.job.cancel()
    }
}
