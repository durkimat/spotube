/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import org.spotube.spotube.MainActivity

/**
 * What the home screen icons open. It only passes on to the app: when an icon is switched off, Android
 * closes any window started by it, and with the app's own window that stopped the music.
 */
class SpottyFlyEntry : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }
}
