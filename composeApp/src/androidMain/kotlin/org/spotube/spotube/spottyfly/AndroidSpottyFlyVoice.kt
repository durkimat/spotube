/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import android.content.Context
import android.media.AudioAttributes
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import co.touchlab.kermit.Logger
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/** The DJ's lines read by the phone's own speech engine, using a voice that needs no connection. */
class AndroidSpottyFlyVoice(private val context: Context) : SpottyFlyVoice {
    private var engine: TextToSpeech? = null
    private var ready = CompletableDeferred<Boolean>()
    private val waiting = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private var count = 0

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
                setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
                )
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
        // A sentence at a time, so that one that drifts can change sides.
        val parts = text.split(Regex("(?<=[.!?])\\s+")).filter { it.isNotBlank() }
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

    override fun stop() {
        engine?.stop()
        waiting.keys.toList().forEach { finish(it, true) }
    }
}
