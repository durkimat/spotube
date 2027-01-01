/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import kotlin.random.Random

/**
 * Who is on. Pitch, speed, accent and how much they move from sentence to sentence ([swing], multiplying both) tell
 * the characters apart, whatever voices the phone has.
 */
internal enum class DjCharacter(
    val key: String, val pitch: Float, val speed: Float, val country: String,
    val swing: List<Float> = listOf(1f), val drifts: Boolean = false, val windUp: Float = 1f,
    val own: OwnVoice? = null,
) {
    Fly("fly", 1.25f, 1.02f, "GB", listOf(1f, 1.12f, 0.9f), drifts = true, windUp = 1.5f),
    Honey("honey", 1.12f, 0.92f, "GB", listOf(1f, 1.08f)),
    Host("host", 1.05f, 1f, "US", listOf(1.3f, 0.75f, 1.45f, 1f)),
    Zip("zip", 1.15f, 1.08f, "US", listOf(1f, 1.05f, 0.95f)),
    Glo("glo", 1.35f, 1.05f, "AU", listOf(1f, 1.25f, 1.1f)),
    Dot("dot", 1.08f, 0.88f, "GB", listOf(1f, 0.92f)),
    Flutter("flutter", 1.2f, 0.82f, "US", listOf(1f, 1.1f, 0.94f)),
    Deadpan("deadpan", 0.65f, 0.82f, "GB"),
    // Speaker p284 of the VCTK voice (id 20), a man from Fife: the owner picked him by ear as the livelier one.
    Hamish("hamish", 0.9f, 1.02f, "GB", listOf(1f, 1.2f, 0.9f), own = OwnVoice(20, 1.3f, 0.333f, 0.5f)),
    Intern("intern", 1.5f, 1.1f, "AU", listOf(1f, 1.15f, 1.3f, 0.9f)),
}

private const val REMEMBERED = 400
private val PLACE = Regex("""\{(\w+)\}""")

/** What the DJ knows about the song it is about to name. */
internal data class DjFacts(val song: String, val artist: String, val plays: Int, val months: Int, val liked: Boolean)

/**
 * Puts what the DJ says together from pools of lines, not saying one again until the rest of its pool has had a
 * turn (or been forgotten). [pools] is a plain map so that lines from elsewhere can be added to it later.
 */
internal class DjLines(
    private val pools: Map<String, List<String>>,
    used: List<String> = emptyList(),
    private val random: Random = Random.Default,
) {
    private val said = ArrayList(used)

    /** What has been said, oldest first, to be kept for next time. */
    val used: List<String> get() = said.toList()

    fun pick(pool: String, values: Map<String, String> = emptyMap()): String? {
        // Only lines whose every gap can be filled.
        val usable = pools[pool].orEmpty().filter { line -> PLACE.findAll(line).all { it.groupValues[1] in values } }
        if (usable.isEmpty()) return null
        val fresh = usable.filterNot { key(pool, it) in said }
        val line = if (fresh.isNotEmpty()) fresh.random(random) else usable.minBy { said.lastIndexOf(key(pool, it)) }
        said.remove(key(pool, line))
        said.add(key(pool, line))
        while (said.size > REMEMBERED) said.removeAt(0)
        return PLACE.replace(line) { values.getValue(it.groupValues[1]) }
    }

    // By the words, so that editing the pools doesn't muddle what has been said.
    private fun key(pool: String, line: String) = "$pool:${line.hashCode()}"

    private fun chance(of: Double) = random.nextDouble() < of

    private fun fact(facts: DjFacts): String? {
        val values = mapOf(
            "song" to facts.song, "artist" to facts.artist,
            "count" to facts.plays.toString(), "months" to facts.months.toString(),
        )
        val kinds = buildList {
            if (facts.plays >= 3) add("fact_count")
            if (facts.months >= 2) add("fact_old")
            if (facts.liked) add("fact_liked")
            if (facts.plays == 0) add("fact_new")
        }
        val kind = if (kinds.isNotEmpty() && chance(0.7)) kinds.random(random) else "fact_first"
        return pick(kind, values)
    }

    /**
     * What is said before a run. [hello] for the first of a session, [brief] when asked to talk less, [preface] for
     * an answer already given (to "Something else"), which takes the place of the opening words.
     */
    fun link(
        run: DjRun, character: DjCharacter, facts: DjFacts,
        hello: Boolean = false, brief: Boolean = false, preface: String? = null,
    ): String {
        val who = character.key
        return buildList {
            when {
                preface != null -> add(preface)
                hello -> add(pick("${who}_hello"))
                !brief && chance(0.6) -> add(pick("${who}_intro"))
            }
            add(pick("theme_${run.theme.key}", run.values))
            add(pick("plain_${run.theme.key}", run.values))
            if (hello || brief || chance(0.65)) add(if (brief) pick("fact_first", mapOf("song" to facts.song, "artist" to facts.artist)) else fact(facts))
            if (!brief && chance(0.6)) add(pick(if (chance(0.7)) "${who}_aside" else "aside_shared"))
        }.filterNotNull().joinToString(" ")
    }

    /** What is said between two songs of a run: short, as it is said over the start of the next one. */
    fun between(character: DjCharacter, song: String, artist: String, last: String?, lastArtist: String?): String {
        val before = buildMap {
            last?.let { put("last", it) }
            lastArtist?.let { put("lastartist", it) }
        }
        val back = if (before.isNotEmpty() && chance(0.35)) pick("back_shared", before) else null
        val next = pick("next_${character.key}", mapOf("song" to song, "artist" to artist))
        val aside = if (back == null && chance(0.25)) pick("${character.key}_aside") else null
        return listOfNotNull(back, next, aside).joinToString(" ")
    }
}
