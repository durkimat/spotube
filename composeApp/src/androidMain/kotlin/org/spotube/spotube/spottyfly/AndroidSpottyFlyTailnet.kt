/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import org.spotube.spotube.spottyfly.tailnet.Phone
import org.spotube.spotube.spottyfly.tailnet.Tailnet
import java.io.File
import java.net.NetworkInterface

/** Tailscale's own library, built from `tailnet/` in the repository. */
internal class AndroidSpottyFlyTailnet(context: Context) : SpottyFlyTailnetEngine {
    // Never backed up: a phone's place on a network is its own, and two phones can't share one.
    private val state = File(context.noBackupFilesDir, "tailnet")

    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    override val joined get() = File(state, "tailscaled.state").exists()

    override fun start(authKey: String): SpottyFlyTailnetEngine.Link {
        // An empty control address means Tailscale's own service.
        val node = Tailnet.start(state.path, "spottyfly", authKey, "", Phone { interfaces() })
        return object : SpottyFlyTailnetEngine.Link {
            override fun proxy(target: String) = node.proxy(target).toInt()
            override fun stop() = node.stop()
        }
    }

    override fun watch(then: () -> Unit) {
        runCatching {
            connectivity.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = then()
            })
        }
    }

    override fun forget() {
        state.deleteRecursively()
    }

    /** Android won't let native code list these, so they are listed here. See `tailnet/tailnet.go`. */
    private fun interfaces(): String = runCatching {
        NetworkInterface.getNetworkInterfaces().asSequence().joinToString("\n") { one ->
            val flags = listOfNotNull(
                "up".takeIf { one.isUp }, "loopback".takeIf { one.isLoopback },
                "pointtopoint".takeIf { one.isPointToPoint },
            )
            val addresses = one.interfaceAddresses.mapNotNull { address ->
                val host = address.address.hostAddress?.substringBefore('%') ?: return@mapNotNull null
                "$host/${address.networkPrefixLength}"
            }
            "${one.name}|${one.index}|${one.mtu}|${flags.joinToString(",")}|${addresses.joinToString(",")}"
        }
    }.getOrDefault("")
}
