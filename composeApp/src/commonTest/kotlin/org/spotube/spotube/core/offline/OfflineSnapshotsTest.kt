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

package org.spotube.spotube.core.offline

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.serializer
import okio.FileSystem
import okio.Path
import okio.SYSTEM
import org.spotube.spotube.core.network.connectivity.NetworkMonitor
import org.spotube.spotube.core.network.connectivity.NetworkStatus
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlinx.coroutines.delay
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class OfflineSnapshotsTest {
    private val directory: Path =
        FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "snapshots-test-${Random.nextLong()}"
    private val network = object : NetworkMonitor {
        override val status = MutableStateFlow(NetworkStatus.Online)
    }
    private val snapshots = OfflineSnapshots(directory, network)

    private suspend fun fetch(load: suspend () -> String, plugin: String = "p") =
        snapshots.fetch(plugin, "key", String.serializer(), load)

    @AfterTest
    fun cleanUp() {
        FileSystem.SYSTEM.deleteRecursively(directory)
    }

    @Test
    fun savedCopyIsUsedOfflineWithoutAskingTheNetwork() = runTest {
        fetch({ "first" })
        network.status.value = NetworkStatus.Offline

        assertEquals("first", fetch({ error("must not be called") }))
    }

    @Test
    fun freshAnswerReplacesTheSavedCopy() = runTest {
        fetch({ "first" })

        assertEquals("second", fetch({ "second" }))
        assertEquals("second", fetch({ error("down") }))
    }

    @Test
    fun savedCopyIsUsedWhenTheNetworkNeverAnswers() = runTest {
        fetch({ "first" })

        assertEquals("first", fetch({ awaitCancellation() }))
    }

    @Test
    fun aSlowAnswerStillRenewsTheSavedCopy() = runTest {
        fetch({ "first" })

        assertEquals("first", fetch({ delay(20_000); "second" }))
        delay(30_000)

        assertEquals("second", fetch({ error("down") }))
    }

    @Test
    fun failureWithNothingSavedIsStillAFailure() = runTest {
        assertFailsWith<IllegalStateException> { fetch({ error("down") }) }
    }

    @Test
    fun clearingOnePluginLeavesTheOthers() = runTest {
        fetch({ "mine" })
        fetch({ "theirs" }, plugin = "other")

        snapshots.clear("p")

        assertFailsWith<IllegalStateException> { fetch({ error("down") }) }
        assertEquals("theirs", fetch({ error("down") }, plugin = "other"))
    }
}
