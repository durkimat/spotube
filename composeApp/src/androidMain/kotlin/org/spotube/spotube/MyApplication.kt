/*
 * Copyright (C) 2026 Kingkor Roy Tirtho and Spotube Contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package org.spotube.spotube

import org.spotube.spotube.spottyfly.SpottyFlyVault
import android.app.Application
import org.spotube.spotube.core.di.initKoin
import org.spotube.spotube.core.diagnostics.AndroidDiagnostics
import org.spotube.spotube.core.diagnostics.RustLogBridge
import org.spotube.spotube.core.paths.Paths
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.koin.android.ext.koin.androidContext
import org.koin.core.component.KoinComponent
import org.spotube.spotube.spottyfly.SpottyFlyLog

class MyApplication : Application(), KoinComponent {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        Paths.init(this)
        // SpottyFly: a restored backup goes into place before anything opens the files.
        SpottyFlyVault(filesDir).applyStaged()
        // Before anything else, so that startup crashes are recorded
        AndroidDiagnostics.install(this)
        RustLogBridge.start()
        initKoin {
            androidContext(this@MyApplication)
        }
        noteCrashes(getKoin().get())
    }

    /** Keeps the reason for a crash for the troubleshooting log, then lets Android carry on as usual. */
    private fun noteCrashes(log: SpottyFlyLog) {
        val next = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            log.crash(error)
            next?.uncaughtException(thread, error)
        }
    }

    override fun onTerminate() {
        appScope.cancel()
        super.onTerminate()
    }
}