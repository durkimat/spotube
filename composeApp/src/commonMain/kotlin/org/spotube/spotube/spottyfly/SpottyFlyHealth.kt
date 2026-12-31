/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.time.Clock

/** What a source was asked to do. */
enum class HealthAspect { Search, Library, Playback, Lyrics, Server }

/** Why it couldn't, as far as the error says. */
enum class HealthCause { Refused, Unreachable, Busy, Other }

/** How the last try of one thing went. */
data class HealthOutcome(val failed: HealthCause?, val detail: String, val at: Long)

/** The light beside a source: green, amber or red. Grey is the screen's, as it isn't about how it did. */
enum class HealthLight { Working, Problem, Broken }

data class HealthVerdict(
    val light: HealthLight,
    /** The first thing that failed, and why. */
    val aspect: HealthAspect? = null,
    val cause: HealthCause? = null,
    val detail: String = "",
    val at: Long,
)

private val busy = Regex("""\b(429|503)\b|temporarily|not a bot|rate.?limit|too many requests""", RegexOption.IGNORE_CASE)
private val refused = Regex(
    """\b(401|403)\b|unauthori[sz]ed|not signed in|access token|login.required|refused the (key|token|sign)""",
    RegexOption.IGNORE_CASE,
)
private val unreachable = Regex(
    """unable to resolve|unknown ?host|tim(e|ed) ?out|failed to connect|no answer|connect(ion)? (reset|refused|closed|abort)|unreachable""",
    RegexOption.IGNORE_CASE,
)

/** A service that is only busy often says so with a "sign in", so that is looked for first. */
internal fun healthCause(message: String): HealthCause = when {
    busy.containsMatchIn(message) -> HealthCause.Busy
    refused.containsMatchIn(message) -> HealthCause.Refused
    unreachable.containsMatchIn(message) -> HealthCause.Unreachable
    else -> HealthCause.Other
}

internal fun healthVerdict(seen: Map<HealthAspect, HealthOutcome>): HealthVerdict? {
    if (seen.isEmpty()) return null
    val latest = seen.values.maxOf { it.at }
    val failures = seen.filterValues { it.failed != null }
    if (failures.isEmpty()) return HealthVerdict(HealthLight.Working, at = latest)
    // A refused sign-in explains whatever else failed.
    val (aspect, outcome) = failures.entries.firstOrNull { it.value.failed == HealthCause.Refused }
        ?: failures.entries.first()
    val light = when {
        outcome.failed == HealthCause.Refused -> HealthLight.Broken
        failures.size < seen.size || failures.values.all { it.failed == HealthCause.Busy } -> HealthLight.Problem
        // One song not playing says little about a whole source.
        failures.keys == setOf(HealthAspect.Playback) -> HealthLight.Problem
        else -> HealthLight.Broken
    }
    return HealthVerdict(light, aspect, outcome.failed, outcome.detail, latest)
}

/** How each source has done lately, from real use and from tests. Kept only while the app runs. */
class SpottyFlyHealth(
    private val online: () -> Boolean = { true },
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val seen = MutableStateFlow<Map<String, Map<HealthAspect, HealthOutcome>>>(emptyMap())
    val state: StateFlow<Map<String, Map<HealthAspect, HealthOutcome>>> = seen.asStateFlow()

    fun worked(id: String, aspect: HealthAspect) = note(id, aspect, HealthOutcome(null, "", now()))

    /** [message] is shown to the listener, so it is redacted here. With no connection nothing is blamed. */
    fun failed(id: String, aspect: HealthAspect, message: String) {
        if (!online()) return
        val detail = spottyFlyRedact(message.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().trim()).take(200)
        note(id, aspect, HealthOutcome(healthCause(message), detail, now()))
    }

    fun forget(id: String) = seen.update { it - id }

    /** When [id] was last heard from, or null. */
    fun heardAt(id: String): Long? = seen.value[id]?.values?.maxOfOrNull { it.at }

    private fun note(id: String, aspect: HealthAspect, outcome: HealthOutcome) =
        seen.update { it + (id to it[id].orEmpty() + (aspect to outcome)) }
}
