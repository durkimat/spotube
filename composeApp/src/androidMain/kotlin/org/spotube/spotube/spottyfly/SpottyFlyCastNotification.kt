/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.SystemClock
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.spotube.spotube.MainActivity
import org.spotube.spotube.R
import org.spotube.spotube.spottyfly.cast.SpottyFlyRemotePlayback
import org.spotube.spotube.core.i18n.getString
import spotube.composeapp.generated.resources.Res
import spotube.composeapp.generated.resources.spottyfly_cast_channel
import java.net.URL

/**
 * While a song is on a speaker the phone's own player stands still, so there is nothing for the
 * notification shade, the lock screen or a maker's dock to show. This is a media notification for
 * the speaker: the song, its picture and controls.
 *
 * It is apart from [SpottyFlyVolumeKeys]' session, which has to say "playing" throughout for the
 * volume buttons to reach the speaker; this one says what is so.
 */
class SpottyFlyCastNotification(
    private val context: Context,
    private val speakers: SpottyFlySpeakers,
    private val volume: () -> VolumeProvider?,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private var session: MediaSession? = null
    private var art: Bitmap? = null

    /** What the notification on show says, so it is only put up again when that changes. */
    private var shown: Any? = null

    fun start() {
        // One left by a process that was ended while casting.
        notifications.cancel(ID)
        scope.launch {
            combine(speakers.nowPlaying, speakers.state.map { it.active }.distinctUntilChanged()) { song, active ->
                song.takeIf { active != null }
            }.distinctUntilChanged().collectLatest { song ->
                if (song == null) return@collectLatest release()
                art = null
                val channel = getString(Res.string.spottyfly_cast_channel)
                notifications.createNotificationChannel(
                    NotificationChannel(CHANNEL, channel, NotificationManager.IMPORTANCE_LOW),
                )
                show(song)
            }
        }
    }

    /** Keeps the notification with how the speaker is getting on, until another song takes over. */
    private suspend fun show(song: SpottyFlySong) = coroutineScope {
        launch { speakers.remote.collect { update(song, it) } }
        art = song.artwork?.let { picture(it) } ?: return@coroutineScope
        update(song, speakers.remote.value)
    }

    private fun update(song: SpottyFlySong, playback: SpottyFlyRemotePlayback?) {
        // Music Assistant doesn't say how its speakers are getting on.
        if (playback == null) return
        val session = session ?: open()
        val playing = playback.playing || playback.loading
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, song.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, song.artists.joinToString(", "))
                .putLong(MediaMetadata.METADATA_KEY_DURATION, if (song.live) -1 else playback.durationMs)
                .apply { art?.let { putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) } }
                .build()
        )
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                        PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                        PlaybackState.ACTION_SEEK_TO
                )
                .setState(
                    when {
                        playback.loading -> PlaybackState.STATE_BUFFERING
                        playback.playing -> PlaybackState.STATE_PLAYING
                        else -> PlaybackState.STATE_PAUSED
                    },
                    playback.positionMs,
                    if (playback.playing && !playback.loading) 1f else 0f,
                    SystemClock.elapsedRealtime(),
                )
                .build()
        )
        val now = listOf(song, playing, art != null)
        if (now == shown) return
        shown = now
        post(session, song)
    }

    private fun open(): MediaSession = MediaSession(context, "SpottyFly casting").also { made ->
        made.setCallback(object : MediaSession.Callback() {
            override fun onPlay() { speakers.launchPlayPause() }
            override fun onPause() { speakers.launchPlayPause() }
            override fun onSkipToNext() { scope.launch { speakers.next() } }
            override fun onSkipToPrevious() { scope.launch { speakers.previous() } }
            override fun onSeekTo(pos: Long) { speakers.launchSeek(pos) }
        })
        volume()?.let { made.setPlaybackToRemote(it) }
        made.isActive = true
        session = made
    }

    private fun post(session: MediaSession, song: SpottyFlySong) {
        val app = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_spotube)
            .setContentTitle(song.title)
            .setContentText(song.artists.joinToString(", "))
            .setContentIntent(app)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken))
            .apply { art?.let { setLargeIcon(it) } }
            .build()
        // Without permission to notify, the session still serves the lock screen.
        runCatching { notifications.notify(ID, notification) }
            .onFailure { Logger.withTag("SpottyFly").w(it) { "Couldn't show the speaker's notification" } }
    }

    private suspend fun picture(address: String): Bitmap? = withContext(Dispatchers.IO) {
        try {
            val bytes = if (address.startsWith("http")) {
                URL(address).openConnection().apply { connectTimeout = 5_000; readTimeout = 5_000 }
                    .getInputStream().use { it.readBytes() }
            } else {
                context.contentResolver.openInputStream(android.net.Uri.parse(address))?.use { it.readBytes() }
            } ?: return@withContext null
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
            var sample = 1
            while (maxOf(size.outWidth, size.outHeight) / sample > 640) sample *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    private fun release() {
        notifications.cancel(ID)
        session?.release()
        session = null
        shown = null
        art = null
    }

    private companion object {
        const val CHANNEL = "spottyfly_speaker"
        const val ID = 4207
    }
}
