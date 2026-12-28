package org.spotube.spotube.spottyfly

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.concurrent.thread

internal actual fun playTuningSound(sound: TuningSound) {
    thread(name = "tuning-noise") {
        runCatching {
            val format = AudioFormat.Builder().setSampleRate(TUNING_RATE)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
            val least = AudioTrack.getMinBufferSize(TUNING_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            // No audio focus is asked for: that would pause the station being tuned to.
            val track = AudioTrack.Builder().setAudioFormat(format).setBufferSizeInBytes(maxOf(least, 4096))
                .setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
                ).setTransferMode(AudioTrack.MODE_STREAM).build()
            try {
                val chunk = ShortArray(TUNING_RATE / 50)
                track.play()
                var more = true
                while (more) {
                    more = sound.fill(chunk)
                    if (track.write(chunk, 0, chunk.size) < 0) break
                }
                track.stop()
            } finally {
                track.release()
            }
        }
    }
}
