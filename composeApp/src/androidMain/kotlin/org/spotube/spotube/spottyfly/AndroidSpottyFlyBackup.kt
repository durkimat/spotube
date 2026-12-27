/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import org.spotube.spotube.MainActivity

class AndroidSpottyFlyBackup(private val context: Context) : SpottyFlyBackup {
    private val vault = SpottyFlyVault(context.filesDir)

    override fun seal() = vault.seal()

    override fun locked(sealed: ByteArray) = vault.locked(sealed)

    override fun stage(sealed: ByteArray, password: String) = vault.stage(sealed, password)

    override fun restart() {
        context.startActivity(Intent.makeRestartActivityTask(ComponentName(context, MainActivity::class.java)))
        Runtime.getRuntime().exit(0)
    }
}
