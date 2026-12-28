package org.spotube.spotube.spottyfly

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.spotube.spotube.core.audioplayer.PlayerState
import org.spotube.spotube.core.audioplayer.QueueEntry
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

internal const val TUNING_RATE = 44_100

/**
 * The sound of a dial being turned on an old radio, made here rather than recorded: hiss that swells and
 * sinks, the whistle of one carrier beating against another as it slides past, and the odd crackle.
 * It plays until [release]d and has then faded away.
 */
internal class TuningSound(private val random: Random = Random.Default, private val rate: Int = TUNING_RATE) {
    private var made = 0L
    private var releasedAt = -1L
    private var releaseSamples = 1
    private var low = 0.0
    private var slow = 0.0
    private var phase = 0.0
    private var other = 0.0
    private var pitch = 900.0
    private var target = 2200.0
    private var turnIn = 0
    private var swell = 0.5
    private var swellTo = 0.8
    private var crackle = 0.0

    /** Start fading out over [millis]. The first call counts. */
    fun release(millis: Int = 600) {
        if (releasedAt >= 0) return
        releaseSamples = (rate.toLong() * millis / 1000).toInt().coerceAtLeast(1)
        releasedAt = made
    }

    /** Fills [into] with the next of it; false once there is nothing left to play. */
    fun fill(into: ShortArray): Boolean {
        val attack = rate / 8.0
        for (i in into.indices) {
            val gone = if (releasedAt < 0) 0.0 else (made - releasedAt).toDouble() / releaseSamples
            // It gives up by itself in the end, in case nothing ever releases it.
            if (gone >= 1.0 || made > rate * MOST_SECONDS) {
                into.fill(0, i)
                return false
            }
            if (--turnIn <= 0) {
                turnIn = random.nextInt(rate / 12, rate / 4)
                target = 250.0 + random.nextDouble() * random.nextDouble() * 3200.0
                swellTo = 0.25 + random.nextDouble() * 0.75
            }
            pitch += (target - pitch) * (12.0 / rate)
            swell += (swellTo - swell) * (20.0 / rate)
            phase += 2 * PI * pitch / rate
            other += 2 * PI * (pitch * 1.013 + 7) / rate
            // Noise with the very top and very bottom taken off, as through a small speaker.
            val white = random.nextDouble() * 2 - 1
            low += (white - low) * 0.35
            slow += (low - slow) * 0.03
            val hiss = (low - slow) * (0.55 + 0.45 * (1 - swell))
            val whistle = (sin(phase) + 0.6 * sin(other)) * 0.11 * swell
            if (random.nextInt(rate / 9) == 0) crackle = random.nextDouble() - 0.5
            crackle *= 0.96
            val envelope = minOf(1.0, made / attack) * (1.0 - gone)
            val value = ((hiss * 0.5 + whistle + crackle * 0.35) * envelope).coerceIn(-1.0, 1.0)
            into[i] = (value * Short.MAX_VALUE * LOUDNESS).toInt().toShort()
            made++
        }
        return true
    }

    private companion object {
        const val MOST_SECONDS = 12
        const val LOUDNESS = 0.6
    }
}

/** Plays [sound] on the phone's media volume until it says it has finished. */
internal expect fun playTuningSound(sound: TuningSound)

private const val STEP = 50L

/**
 * Changes station as an old radio does: what was playing fades down under the noise of the dial, and the
 * new station fades up out of it. The noise lasts a second and a half at the least.
 */
internal class SpottyFlyTuner(
    private val state: StateFlow<PlayerState>,
    private val duck: suspend (Float) -> Unit,
    private val load: suspend (QueueEntry) -> Unit,
    /** The address of what is in the player now. */
    private val current: () -> String?,
    private val enabled: () -> Boolean,
    /** Whether the sound is coming out of something other than this phone, which the noise can't join. */
    private val elsewhere: () -> Boolean,
    private val scope: CoroutineScope,
    private val play: (TuningSound) -> Unit = ::playTuningSound,
) {
    private var job: Job? = null
    private var level = 1f

    fun tune(station: QueueEntry) {
        job?.cancel()
        job = scope.launch {
            if (!enabled() || elsewhere()) {
                load(station)
                return@launch
            }
            val noise = TuningSound()
            try {
                play(noise)
                var waited = 0L
                if (state.value == PlayerState.PLAYING) waited += fade(0f, 500)
                else set(0f)
                load(station)
                // The state is still the old station's for a moment.
                delay(400)
                waited += 400
                while (waited < 9_000) {
                    val now = state.value
                    val changed = current() != station.url
                    val given = waited > 2_500 && now == PlayerState.PAUSED
                    if (now == PlayerState.PLAYING || changed || given) break
                    delay(STEP)
                    waited += STEP
                }
                // Released no sooner than this, and faded over 600 ms: over a second and a half in all.
                if (waited < 1_100) delay(1_100 - waited)
                noise.release(600)
                fade(1f, 700)
            } finally {
                noise.release(300)
                // A newer change of station takes the volume over from where this one left it.
                if (job === coroutineContext.job) withContext(NonCancellable) { set(1f) }
            }
        }
    }

    private suspend fun set(to: Float) {
        level = to
        duck(to)
    }

    private suspend fun fade(to: Float, millis: Long): Long {
        val from = level
        val steps = (millis / STEP).toInt()
        for (step in 1..steps) {
            delay(STEP)
            set(from + (to - from) * step / steps)
        }
        return millis
    }
}
