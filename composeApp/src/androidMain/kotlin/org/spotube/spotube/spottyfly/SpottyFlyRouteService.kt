/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import android.content.Context
import android.media.MediaRoute2Info
import android.media.MediaRoute2ProviderService
import android.media.MediaRouter2
import android.media.RouteDiscoveryPreference
import android.media.RoutingSessionInfo
import android.os.Build
import android.os.Bundle
import androidx.annotation.RequiresApi

private const val FEATURE = "org.spotube.spotube.spottyfly.SPEAKER"
private const val ROUTE = "speaker"
private const val SESSION = "spottyfly-speaker"

/**
 * Tells Android that a speaker elsewhere is in use. Android 14 ignores the volume buttons of a
 * session playing elsewhere unless its app has a route like this as well.
 */
@RequiresApi(30)
class SpottyFlyRouteService : MediaRoute2ProviderService() {
    override fun onCreate() {
        super.onCreate()
        publish()
    }

    private fun publish() = notifyRoutes(
        listOf(
            MediaRoute2Info.Builder(ROUTE, "SpottyFly speaker")
                .addFeature(FEATURE)
                .setVolumeHandling(MediaRoute2Info.PLAYBACK_VOLUME_VARIABLE)
                .setVolumeMax(100)
                .build()
        )
    )

    override fun onDiscoveryPreferenceChanged(preference: RouteDiscoveryPreference) = publish()

    override fun onCreateSession(requestId: Long, packageName: String, routeId: String, sessionHints: Bundle?) {
        if (packageName != this.packageName) return notifyRequestFailed(requestId, REASON_REJECTED)
        notifySessionCreated(
            requestId,
            RoutingSessionInfo.Builder(SESSION, packageName)
                .addSelectedRoute(routeId)
                .setVolumeHandling(MediaRoute2Info.PLAYBACK_VOLUME_VARIABLE)
                .setVolumeMax(100)
                .build(),
        )
    }

    override fun onReleaseSession(requestId: Long, sessionId: String) = notifySessionReleased(sessionId)

    // The volume itself goes by way of the media session in SpottyFlyVolumeKeys.
    override fun onSetRouteVolume(requestId: Long, routeId: String, volume: Int) = Unit
    override fun onSetSessionVolume(requestId: Long, sessionId: String, volume: Int) = Unit
    override fun onSelectRoute(requestId: Long, sessionId: String, routeId: String) = Unit
    override fun onDeselectRoute(requestId: Long, sessionId: String, routeId: String) = Unit
    override fun onTransferToRoute(requestId: Long, sessionId: String, routeId: String) = Unit
}

/** Takes the route above while a speaker is in use. */
@RequiresApi(30)
internal class SpottyFlyRoute(private val context: Context) {
    private var callback: MediaRouter2.RouteCallback? = null

    fun take() {
        if (callback != null) return
        val router = MediaRouter2.getInstance(context)
        val found = object : MediaRouter2.RouteCallback() {
            private var taken = false

            @Deprecated("Android 14 has onRoutesUpdated as well")
            override fun onRoutesAdded(routes: List<MediaRoute2Info>) = choose(routes)

            @RequiresApi(34)
            override fun onRoutesUpdated(routes: List<MediaRoute2Info>) = choose(routes)

            private fun choose(routes: List<MediaRoute2Info>) {
                if (taken) return
                val route = routes.firstOrNull { FEATURE in it.features } ?: return
                taken = true
                router.transferTo(route)
            }
        }
        callback = found
        router.registerRouteCallback(context.mainExecutor, found, RouteDiscoveryPreference.Builder(listOf(FEATURE), true).build())
    }

    fun leave() {
        val found = callback ?: return
        callback = null
        val router = MediaRouter2.getInstance(context)
        router.stop()
        router.unregisterRouteCallback(found)
    }
}
