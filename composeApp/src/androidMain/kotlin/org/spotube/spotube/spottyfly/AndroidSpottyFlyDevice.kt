/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import android.content.ComponentName
import android.content.pm.PackageManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Environment
import android.net.Uri
import android.provider.MediaStore
import android.os.StatFs
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import co.touchlab.kermit.Logger
import java.io.File
import kotlinx.coroutines.runBlocking
import org.spotube.spotube.core.i18n.getString
import org.spotube.spotube.R
import spotube.composeapp.generated.resources.*

private const val CHANNEL = "spottyfly_downloads"
private const val NOTIFICATION = 7301
private const val DONE = "done"
private const val TOTAL = "total"

/** The colours there is an icon for, the manifest's own first. */
private val ICON_COLOURS = listOf("green", "red", "orange", "teal", "blue", "purple", "pink")

class AndroidSpottyFlyDevice(private val context: Context) : SpottyFlyDevice {
    private var shown: Pair<Int, Int>? = null

    override fun isMetered(): Boolean =
        context.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered

    override fun freeBytes(location: String): Long? = runCatching {
        // A folder the listener picked has no path to measure: it is on the phone's shared storage, or taken to be.
        val folder = if (location.startsWith("content:")) Environment.getExternalStorageDirectory()
        else File(location).parentFile
        StatFs(folder!!.path).availableBytes
    }.getOrNull()

    // A download saved through Android's media library isn't a document, and can't be deleted as one.
    override suspend fun deleteContent(location: String): Boolean {
        val uri = Uri.parse(location)
        if (uri.authority != MediaStore.AUTHORITY) return false
        context.contentResolver.delete(uri, null, null)
        return true
    }

    override fun wearIcon(colour: String) {
        val packages = context.packageManager
        val wanted = colour.takeIf { it in ICON_COLOURS } ?: ICON_COLOURS.first()
        fun entry(name: String) = ComponentName(context.packageName, "org.spotube.spotube.Icon_$name")
        fun on(name: String) = when (packages.getComponentEnabledSetting(entry(name))) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> name == ICON_COLOURS.first()
            else -> false
        }
        if (on(wanted) && ICON_COLOURS.none { it != wanted && on(it) }) return
        // The new one first, so there is never a moment with no icon to open the app from.
        (listOf(wanted) + (ICON_COLOURS - wanted)).forEach { name ->
            packages.setComponentEnabledSetting(
                entry(name),
                if (name == wanted) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP,
            )
        }
    }

    override fun openBluetoothSettings() {
        try {
            context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            Logger.withTag("SpottyFly").w(e) { "Couldn't open Bluetooth settings" }
        }
    }

    override fun install(file: String) {
        try {
            val uri = FileProvider.getUriForFile(context, context.packageName + ".spottyfly.updates", File(file))
            context.startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
        } catch (e: Exception) {
            Logger.withTag("SpottyFly").w(e) { "Couldn't open the installer" }
        }
    }

    override fun showWork(done: Int, total: Int?) {
        val service = Intent(context, SpottyFlyDownloadService::class.java)
        try {
            if (total == null) {
                // Stopping a service before it has shown its notification crashes the app.
                if (SpottyFlyDownloadService.foreground) context.stopService(service)
                return
            }
            if (shown == done to total && SpottyFlyDownloadService.foreground) return
            service.putExtra(DONE, done).putExtra(TOTAL, total)
            if (SpottyFlyDownloadService.foreground) context.startService(service)
            else ContextCompat.startForegroundService(context, service)
            shown = done to total
        } catch (e: Exception) {
            // Android won't start this from the background; it is tried again when the app is open.
            Logger.withTag("SpottyFly").w(e) { "Couldn't show the download notification" }
        }
    }
}

/** Holds the phone awake, with a notification, while there are songs to fetch. */
class SpottyFlyDownloadService : Service() {
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val notifications = getSystemService(NotificationManager::class.java)
        val name = runBlocking { getString(Res.string.spottyfly_downloads) }
        notifications.createNotificationChannel(NotificationChannel(CHANNEL, name, NotificationManager.IMPORTANCE_LOW))
        wake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "spottyfly:downloads")
            .apply { acquire(6 * 60 * 60_000L) }
        @Suppress("DEPRECATION")
        wifi = applicationContext.getSystemService(WifiManager::class.java)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "spottyfly:downloads")
            .apply { acquire() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val done = intent?.getIntExtra(DONE, 0) ?: 0
        val total = intent?.getIntExtra(TOTAL, 0) ?: 0
        val title = runBlocking { getString(Res.string.spottyfly_downloading_count, done, total) }
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_spotube)
            .setContentTitle(title)
            .setProgress(total, done, total == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        try {
            val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
            ServiceCompat.startForeground(this, NOTIFICATION, notification, type)
            foreground = true
        } catch (e: Exception) {
            Logger.withTag("SpottyFly").w(e) { "Couldn't keep downloading in the background" }
            stopSelf()
        }
        return START_NOT_STICKY
    }

    /** Android 15 limits how long this may run in a day. */
    override fun onTimeout(startId: Int, fgsType: Int) = stopSelf()

    override fun onDestroy() {
        foreground = false
        wake?.takeIf { it.isHeld }?.release()
        wifi?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    companion object {
        @Volatile
        var foreground = false
            private set
    }
}
