/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.widget.RemoteViews
import co.touchlab.kermit.Logger
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.spotube.spotube.MainActivity
import org.spotube.spotube.R
import org.spotube.spotube.core.audioplayer.AudioPlayerInterface
import org.spotube.spotube.core.audioplayer.AudioPlayerQueue
import org.spotube.spotube.core.audioplayer.PlayerState
import org.spotube.spotube.core.audioplayer.QueueEntry

private const val PREVIOUS = "org.spotube.spotube.spottyfly.PREVIOUS"
private const val TOGGLE = "org.spotube.spotube.spottyfly.TOGGLE"
private const val NEXT = "org.spotube.spotube.spottyfly.NEXT"

/** The home screen controls: what is playing, with previous, play and next. */
class SpottyFlyWidget : AppWidgetProvider(), KoinComponent {
    private val player: AudioPlayerInterface by inject()

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        SpottyFlyWidgetUpdates.redraw()
        manager.updateAppWidget(ids, views(context, null, "", null, false))
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val action = intent.action
        if (action != PREVIOUS && action != TOGGLE && action != NEXT) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.Main).launch {
            try {
                when (action) {
                    PREVIOUS -> player.skipToPrevious()
                    NEXT -> player.skipToNext()
                    else -> if (player.playerStateFlow.value == PlayerState.PLAYING) player.pause() else player.play()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.withTag("SpottyFly").w(e) { "The widget button didn't work" }
            } finally {
                pending.finish()
            }
        }
    }
}

private fun button(context: Context, action: String): PendingIntent = PendingIntent.getBroadcast(
    context, 0, Intent(context, SpottyFlyWidget::class.java).setAction(action),
    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
)

private fun views(context: Context, title: String?, artist: String, cover: Bitmap?, playing: Boolean) =
    RemoteViews(context.packageName, R.layout.spottyfly_widget).apply {
        setTextViewText(R.id.spottyfly_widget_title, title ?: "SpottyFly")
        setTextViewText(R.id.spottyfly_widget_artist, artist)
        if (cover != null) setImageViewBitmap(R.id.spottyfly_widget_cover, cover)
        else setImageViewResource(R.id.spottyfly_widget_cover, R.drawable.spottyfly_widget_note)
        setImageViewResource(
            R.id.spottyfly_widget_play,
            if (playing) R.drawable.spottyfly_widget_pause else R.drawable.spottyfly_widget_play,
        )
        setOnClickPendingIntent(R.id.spottyfly_widget_previous, button(context, PREVIOUS))
        setOnClickPendingIntent(R.id.spottyfly_widget_play, button(context, TOGGLE))
        setOnClickPendingIntent(R.id.spottyfly_widget_next, button(context, NEXT))
        setOnClickPendingIntent(
            R.id.spottyfly_widget_root,
            PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ),
        )
    }

/** Keeps any widget on the home screen in step with the player. */
class SpottyFlyWidgetUpdates(
    private val context: Context,
    private val queue: AudioPlayerQueue,
    private val player: AudioPlayerInterface,
) {
    fun start() {
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            combine(
                queue.currentQueueEntryFlow,
                player.playerStateFlow.map { it == PlayerState.PLAYING }.distinctUntilChanged(),
                redraws,
            ) { entry, playing, _ -> entry to playing }.collectLatest { (entry, playing) ->
                try {
                    draw(entry, playing)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.withTag("SpottyFly").d(e) { "Couldn't update the widget" }
                }
            }
        }
    }

    private suspend fun draw(entry: QueueEntry?, playing: Boolean) {
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(ComponentName(context, SpottyFlyWidget::class.java))
        if (ids.isEmpty()) return
        val title: String?
        val artist: String
        val model: Any?
        when (entry) {
            is QueueEntry.StreamingTrack -> {
                title = entry.track.title
                artist = entry.track.artists.joinToString { it.name }
                model = entry.artworkUrl?.let(SpottyFlyCovers::localOr)
            }
            is QueueEntry.LocalTrack -> {
                title = entry.name
                artist = entry.artists.joinToString()
                model = entry.artworkModel
            }
            null -> {
                title = null
                artist = ""
                model = null
            }
        }
        // Without the picture first, so the words don't wait for it.
        manager.updateAppWidget(ids, views(context, title, artist, null, playing))
        if (model == null) return
        val result = SingletonImageLoader.get(context)
            .execute(ImageRequest.Builder(context).data(model).size(168).allowHardware(false).build())
        val cover = (result as? SuccessResult)?.image?.toBitmap() ?: return
        manager.updateAppWidget(ids, views(context, title, artist, cover, playing))
    }

    companion object {
        private val redraws = kotlinx.coroutines.flow.MutableStateFlow(0)

        /** A widget has just been added. */
        fun redraw() {
            redraws.value++
        }
    }
}
