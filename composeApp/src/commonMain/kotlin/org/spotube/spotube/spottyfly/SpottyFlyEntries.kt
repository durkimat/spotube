/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.ui.Modifier
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import org.spotube.spotube.core.navigation.Routes

/**
 * Lets SpottyFly decorate or replace screens without editing upstream's navigation module.
 * Screens it doesn't list are passed through untouched.
 */
fun spottyFlyEntries(base: (NavKey) -> NavEntry<NavKey>): (NavKey) -> NavEntry<NavKey> = { key ->
    val entry = base(key)
    when (key) {
        Routes.Home, Routes.Search, Routes.Library -> withHeader(key, entry)
        else -> entry
    }
}

private fun withHeader(key: NavKey, entry: NavEntry<NavKey>) =
    NavEntry(key, contentKey = entry.contentKey, metadata = entry.metadata) {
        val active = LocalSpottyFly.current != null
        Column {
            SpottyFlyHeader()
            // The header has already taken the status bar, so the screen below mustn't again.
            Box(if (active) Modifier.weight(1f).consumeWindowInsets(WindowInsets.statusBars) else Modifier.weight(1f)) {
                entry.Content()
            }
        }
    }
