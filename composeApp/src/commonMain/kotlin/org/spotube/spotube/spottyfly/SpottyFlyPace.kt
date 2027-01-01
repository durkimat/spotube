/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

// How fast the DJ talks. Synthetic speech is followed less well as it speeds up, more so over noise (here, the
// music), and comprehension holds at about 150 to 180 words a minute. A phone's voice at 1.0 is near the top of
// that, so no sentence goes much over it, the ones that carry a name or a spelled out word go slower, and there is
// a breath between sentences.

/** One sentence as it is to be said: how fast, at what [swing] of pitch, and the silence after it. */
data class SpokenPhrase(val text: String, val rate: Float, val swing: Float, val pauseMs: Long)

private const val SLOWEST = 0.75f
private const val FASTEST = 1.08f
private const val WITH_A_NAME = 0.9f
private const val SPELLED_OUT = 0.84f
private const val BREATH = 280L
private const val AFTER_A_NAME = 430L

private val SENTENCE_END = Regex("(?<=[.!?…])\\s+")
/** Letters said one at a time ("M, E, E, E"), or one held down ("HELLOOOO"). */
private val DRAWN_OUT = Regex("""(\b\p{Lu}, ){2,}\p{Lu}\b|(\p{L})\2{2,}""")

fun spokenPhrases(text: String, style: SpottyFlyVoiceStyle): List<SpokenPhrase> {
    val sentences = text.split(SENTENCE_END).filter { it.isNotBlank() }
    return sentences.mapIndexed { at, sentence ->
        val swing = style.swing[at % style.swing.size]
        val named = style.names.any { it.length > 1 && sentence.contains(it, ignoreCase = true) }
        var rate = (style.speed * (1 + (swing - 1) / 2)).coerceIn(SLOWEST, FASTEST)
        if (named) rate *= WITH_A_NAME
        if (DRAWN_OUT.containsMatchIn(sentence)) rate *= SPELLED_OUT
        val pause = when {
            at == sentences.lastIndex -> 0L
            named -> AFTER_A_NAME
            else -> BREATH
        }
        SpokenPhrase(sentence, rate.coerceAtLeast(SLOWEST), swing, pause)
    }
}
