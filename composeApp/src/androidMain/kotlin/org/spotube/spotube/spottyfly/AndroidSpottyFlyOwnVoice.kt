/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import co.touchlab.kermit.Logger
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Whether this phone can run a downloaded voice: the app carries the engine for some processors only. */
val canRunOwnVoices: Boolean by lazy {
    runCatching { System.loadLibrary("sherpa-onnx-jni") }.isSuccess
}

private const val PEAK = 0.9f

/** Lines spoken by the downloaded voice. One at a time: the engine can't do two at once. */
class SherpaVoice {
    private val busy = Mutex()
    private var engine: OfflineTts? = null
    private var engineFor: OwnVoice? = null

    suspend fun speak(folder: File, voice: OwnVoice, text: String): Pair<ShortArray, Int> = busy.withLock {
        withContext(Dispatchers.Default) {
            val from = System.currentTimeMillis()
            val audio = engine(folder, voice).generate(text, voice.speaker, 1f)
            val samples = audio.samples
            check(samples.isNotEmpty()) { "Nothing was said" }
            // Brought up to one loudness, as the raw output varies from line to line.
            val gain = PEAK * Short.MAX_VALUE / samples.maxOf { abs(it) }.coerceAtLeast(0.05f)
            Logger.withTag("SpottyFly").i {
                "Own voice: ${samples.size * 1000L / audio.sampleRate} ms of speech in ${System.currentTimeMillis() - from} ms"
            }
            ShortArray(samples.size) { (samples[it] * gain).toInt().toShort() } to audio.sampleRate
        }
    }

    private fun engine(folder: File, voice: OwnVoice): OfflineTts {
        engine?.let { if (engineFor == voice) return it }
        engine?.release()
        engine = null
        val vits = OfflineTtsVitsModelConfig().apply {
            model = File(folder, "model.onnx").path
            tokens = File(folder, "tokens.txt").path
            dataDir = File(folder, "espeak-ng-data").path
            noiseScale = voice.noise
            noiseScaleW = voice.noiseWidth
            lengthScale = voice.lengthScale
        }
        val model = OfflineTtsModelConfig().apply {
            this.vits = vits
            numThreads = 2
        }
        return OfflineTts(null, OfflineTtsConfig().apply { this.model = model }).also {
            engine = it
            engineFor = voice
        }
    }

    suspend fun release() = busy.withLock {
        engine?.release()
        engine = null
    }
}
