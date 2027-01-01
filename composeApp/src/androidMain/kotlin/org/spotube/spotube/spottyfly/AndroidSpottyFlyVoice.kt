/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import co.touchlab.kermit.Logger
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The DJ's lines read by the phone's own speech engine, using a voice that needs no connection. */
class AndroidSpottyFlyVoice(private val context: Context) : SpottyFlyVoice {
    private var engine: TextToSpeech? = null
    private var ready = CompletableDeferred<Boolean>()
    private val waiting = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private var count = 0
    private val stopped = AtomicInteger()
    private val speaking = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()

    private suspend fun engine(): TextToSpeech? {
        if (engine == null) {
            ready = CompletableDeferred()
            engine = TextToSpeech(context) { status -> ready.complete(status == TextToSpeech.SUCCESS) }.apply {
                setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String) = Unit
                    override fun onDone(id: String) = finish(id, true)
                    @Deprecated("Deprecated in Java")
                    override fun onError(id: String) = finish(id, false)
                    override fun onStop(id: String, interrupted: Boolean) = finish(id, true)
                })
                setAudioAttributes(speaking)
            }
        }
        if (withTimeoutOrNull(8_000) { ready.await() } == true) return engine
        // Tried again next time: the engine may have been installed or switched on since.
        engine?.shutdown()
        engine = null
        return null
    }

    private fun finish(id: String, said: Boolean) {
        waiting.remove(id)?.complete(said)
    }

    /** English voices on the phone itself, British first. */
    private fun voices(speech: TextToSpeech): List<Voice> = runCatching {
        speech.voices.orEmpty()
            .filter {
                it.locale.language == Locale.ENGLISH.language && !it.isNetworkConnectionRequired &&
                    TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features
            }
            .sortedWith(compareBy<Voice> { it.locale.country != "GB" }.thenBy { it.name })
    }.getOrDefault(emptyList())

    override suspend fun say(text: String, style: SpottyFlyVoiceStyle): Boolean {
        val speech = engine() ?: return false
        val choice = voices(speech)
        val wanted = choice.filter { it.locale.country == style.country }.ifEmpty { choice }
        if (wanted.isNotEmpty()) speech.voice = wanted[style.variant % wanted.size]
        else speech.language = Locale.UK
        if (style.windUp != 1f) sayWoundUp(speech, text, style)?.let { return it }
        // A sentence at a time, so that one that drifts can change sides.
        val parts = sentences(text)
        var last: CompletableDeferred<Boolean>? = null
        parts.forEachIndexed { at, part ->
            val id = "dj${count++}"
            val done = CompletableDeferred<Boolean>().also { waiting[id] = it }
            // Each sentence its own pitch and pace; both are taken up when the sentence is queued.
            val swing = style.swing[at % style.swing.size]
            speech.setPitch(style.pitch * swing)
            speech.setSpeechRate(style.speed * (1 + (swing - 1) / 2))
            val extras = Bundle().apply {
                if (style.drifts) putFloat(TextToSpeech.Engine.KEY_PARAM_PAN, if (at % 2 == 0) -0.8f else 0.8f)
            }
            val queued = speech.speak(part, if (at == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, extras, id)
            if (queued != TextToSpeech.SUCCESS) finish(id, false)
            last = done
        }
        val said = last?.let { withTimeoutOrNull(60_000) { it.await() } }
        if (said != true) Logger.withTag("SpottyFly").w { "The phone's voice didn't finish a line" }
        return said == true
    }

    private fun sentences(text: String) = text.split(Regex("(?<=[.!?])\\s+")).filter { it.isNotBlank() }

    /**
     * The line spoken slowly into a file, then played fast and with a wingbeat in it: high the way a sped up tape
     * is, which asking the engine for a high voice isn't. Null if this phone can't, to say it the plain way.
     */
    private suspend fun sayWoundUp(speech: TextToSpeech, text: String, style: SpottyFlyVoiceStyle): Boolean? {
        val turn = stopped.get()
        val files = mutableListOf<File>()
        return try {
            val spoken = sentences(text).mapIndexed { at, part ->
                val id = "dj${count++}"
                val file = File(context.cacheDir, "$id.wav").also(files::add)
                val done = CompletableDeferred<Boolean>().also { waiting[id] = it }
                val swing = style.swing[at % style.swing.size]
                speech.setPitch(style.pitch * swing)
                speech.setSpeechRate(style.speed / style.windUp * (1 + (swing - 1) / 2))
                if (speech.synthesizeToFile(part, Bundle(), file, id) != TextToSpeech.SUCCESS) finish(id, false)
                val made = withTimeoutOrNull(20_000) { done.await() }
                if (turn != stopped.get()) return true
                val sound = if (made == true) withContext(Dispatchers.IO) { readWav(file.readBytes()) } else null
                sound ?: return null
            }
            spoken.forEachIndexed { at, sound ->
                if (turn != stopped.get()) return true
                val rate = (sound.sampleRate * style.windUp).toInt()
                val pan = if (style.drifts) (if (at % 2 == 0) -0.8f else 0.8f) else 0f
                play(wingbeat(sound.samples, rate), rate, pan, turn)
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.withTag("SpottyFly").w(e) { "Couldn't wind up the DJ's voice" }
            null
        } finally {
            files.forEach { it.delete() }
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun play(samples: ShortArray, rate: Int, pan: Float, turn: Int) {
        val track = AudioTrack.Builder()
            .setAudioAttributes(speaking)
            .setAudioFormat(
                AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(samples.size * 2)
            .build()
        try {
            track.write(samples, 0, samples.size)
            track.setStereoVolume(minOf(1f, 1f - pan), minOf(1f, 1f + pan))
            track.play()
            // A second over what it should take, in case the position never gets there.
            withTimeoutOrNull(samples.size * 1_000L / rate + 1_000) {
                while (turn == stopped.get() && track.playbackHeadPosition < samples.size) delay(40)
            }
        } finally {
            track.release()
        }
    }

    override fun stop() {
        stopped.incrementAndGet()
        engine?.stop()
        waiting.keys.toList().forEach { finish(it, true) }
    }
}
