/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import io.ktor.client.HttpClient
import org.spotube.spotube.spottyfly.cast.SpottyFlyCastPlatform
import org.spotube.spotube.spottyfly.cast.SpottyFlyDlnaFinder
import org.spotube.spotube.spottyfly.cast.SpottyFlyGoogleCastFinder
import org.spotube.spotube.spottyfly.cast.SpottyFlyReceiver
import org.spotube.spotube.spottyfly.cast.SpottyFlyReceiverFinder
import org.spotube.spotube.spottyfly.cast.SpottyFlyWholeFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.Path.Companion.toPath

@SuppressLint("WakelockTimeout")
class AndroidSpottyFlyCast(context: Context, client: HttpClient) : SpottyFlyCastPlatform {
    private val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager

    /** Android drops the answers to a network search unless this is held. */
    private val multicast = wifi.createMulticastLock("spottyfly:find").apply { setReferenceCounted(true) }

    @Suppress("DEPRECATION")
    private val wifiLock = wifi.createWifiLock(
        if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF,
        "spottyfly:cast",
    ).apply { setReferenceCounted(false) }
    private val wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "spottyfly:cast")
        .apply { setReferenceCounted(false) }

    override val finders: List<SpottyFlyReceiverFinder> =
        listOf(SpottyFlyDlnaFinder(client), SpottyFlyGoogleCastFinder(), SpottyFlyAirPlayFinder(context.getSharedPreferences("spottyfly-airplay", Context.MODE_PRIVATE))).map(::listening)

    private fun listening(finder: SpottyFlyReceiverFinder) = object : SpottyFlyReceiverFinder by finder {
        override suspend fun find(): List<SpottyFlyReceiver> {
            multicast.acquire()
            return try {
                finder.find()
            } finally {
                multicast.release()
            }
        }
    }

    private val preparing = context.cacheDir.resolve("spottyfly-cast").absolutePath

    override fun wholeFiles(client: HttpClient) = SpottyFlyWholeFiles(client, preparing.toPath(), convert = { input, output, format ->
        withContext(Dispatchers.IO) { convertSong(input.toString(), output.toString(), format) }
    })

    override fun keepAwake(on: Boolean) {
        if (on) {
            wifiLock.acquire()
            wakeLock.acquire()
        } else {
            if (wifiLock.isHeld) wifiLock.release()
            if (wakeLock.isHeld) wakeLock.release()
        }
    }
}
