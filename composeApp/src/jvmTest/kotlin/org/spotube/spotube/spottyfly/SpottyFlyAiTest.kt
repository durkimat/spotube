package org.spotube.spotube.spottyfly

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toPath

class SpottyFlyAiTest {
    private fun file() = createTempDirectory("ai").toString().toPath() / "aidj.json"
    private val ask = AiAsk("songs for the shower", listOf("Queen - Don't Stop Me Now"), 8)

    @Test
    fun readsASetHoweverItIsWrapped() {
        val text = "Here you go:\n```json\n{\"songs\": [{\"artist\": \"Queen\", \"title\": \"Don't Stop Me Now\"}," +
            "{\"artist\": \"\", \"title\": \"Nameless\"}, 3]}\n```"
        assertEquals(listOf(Wanted("Don't Stop Me Now", "Queen")), parseSet(text))
        assertTrue(parseSet("I can't help with that").isEmpty())
        assertTrue(parseSet("{\"songs\": \"none\"}").isEmpty())
    }

    @Test
    fun asksEachServiceItsOwnWayAndKeepsOnlyAKeyThatIsTaken() = runBlocking {
        val seen = mutableListOf<Pair<String, String?>>()
        val client = HttpClient(MockEngine { request ->
            val url = request.url.toString()
            seen += url to (request.headers["Authorization"] ?: request.headers["x-api-key"])
            val bad = (request.headers["Authorization"] ?: request.headers["x-api-key"]).orEmpty().contains("wrong")
            val song = "{\\\"songs\\\":[{\\\"artist\\\":\\\"A\\\",\\\"title\\\":\\\"B\\\"}]}"
            when {
                bad -> respond("{}", HttpStatusCode.Unauthorized)
                url.endsWith("/chat/completions") -> respond("""{"choices":[{"message":{"content":"$song"}}]}""")
                url.endsWith("/messages") ->
                    respond("""{"content":[{"type":"thinking","thinking":""},{"type":"text","text":"$song"}]}""")
                else -> respond("{}")
            }
        })
        val file = file()
        val ai = SpottyFlyAi(client, file)
        assertEquals(AiAnswer.Failed(AiProblem.NotSetUp), ai.ask(ask))
        assertEquals(AiProblem.Refused, ai.connect(AiService.Gemini, "wrong"))
        assertEquals("", ai.account.value.geminiKey)

        assertNull(ai.connect(AiService.Gemini, " g-key "))
        assertEquals(AiAnswer.Songs(listOf(Wanted("B", "A"))), ai.ask(ask))
        assertEquals("Bearer g-key", seen.last().second)

        assertNull(ai.connect(AiService.Claude, "c-key"))
        ai.choose(AiService.Claude)
        assertEquals(AiAnswer.Songs(listOf(Wanted("B", "A"))), ai.ask(ask))
        assertEquals("c-key", seen.last().second)
        assertTrue(seen.last().first.startsWith("https://api.anthropic.com/"))

        // Kept for next time, and one key can go without the other.
        ai.forget(AiService.Claude)
        val again = SpottyFlyAi(client, file).account.value
        assertEquals("g-key" to "", again.geminiKey to again.claudeKey)
        assertEquals(AiService.Claude, again.chosen)
    }

    @Test
    fun saysWhatWentWrong() {
        assertEquals(AiProblem.Refused, aiProblem(400, "API key not valid"))
        assertEquals(AiProblem.NoCredit, aiProblem(400, "Your credit balance is too low"))
        assertEquals(AiProblem.Busy, aiProblem(529, ""))
        assertEquals(AiProblem.Unreachable, aiProblem(500, ""))
    }

    @Test
    fun theRequestCarriesSongsAndTimeButNoAge() {
        val prompt = aiPrompt(ask.copy(words = "x".repeat(500)))
        assertTrue("Queen - Don't Stop Me Now" in prompt && "morning" in prompt && "30 years" in prompt)
        assertTrue("x".repeat(200) in prompt && "x".repeat(201) !in prompt)
        assertTrue("born in 2012" in aiPrompt(ask.copy(born = 2012)))
    }
}
