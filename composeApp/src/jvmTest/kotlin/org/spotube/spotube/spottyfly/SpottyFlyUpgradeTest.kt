/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.SYSTEM
import org.spotube.plugin_interfaces.plugin_apis.metadata.artist.MetadataArtist
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack
import org.spotube.spotube.modules.downloads.DownloadedTrack

private const val MINUTES = 200_000L

private fun song(id: String) = MetadataTrack(
    id = id, title = id, durationMs = MINUTES, trackNumber = null, discNumber = null,
    artists = listOf(MetadataArtist.Basic("a", "Band", emptyList(), null)), album = null,
    thumbnails = null, explicit = null, popularity = null, isrcCode = null, externalUri = null,
)

/** A file of [kbps] running for as long as the songs here. */
private fun file(kbps: Int, type: String = "audio/mp4") =
    DownloadedTrack("/music/a.m4a", kbps * MINUTES / 8, type)

private fun owned(kbps: Int, codec: String = "mp3") = SpottyFlyOwnedSong(
    "http://127.0.0.1/x", SpottyFlyCopy(HOLYARRS_ID, kbps.takeUnless { codec == "flac" }, codec), codec,
    kbps * MINUTES / 8,
)

private class Phone : SpottyFlyUpgradePorts {
    var songs = listOf(song("one"), song("two"))
    val sources = HashMap<String, String>()
    var held: Map<String, SpottyFlyOwnedSong> = mapOf("one" to owned(900, "flac"), "two" to owned(900, "flac"))
    var ready = true
    var unmetered = true
    var playing = emptySet<String>()
    var free = 100_000_000_000L
    val replaced = ArrayList<String>()
    val wished = ArrayList<String>()

    override fun downloads() = songs
    override suspend fun have(track: MetadataTrack) = file(128)
    override fun source(trackId: String) = sources[trackId]
    override suspend fun owned(track: MetadataTrack) = held[track.id]
    override fun holyReady() = ready
    override fun mayRun() = unmetered
    override fun inUse() = playing
    override fun freeBytes(location: String) = free
    var saving = false
    override fun savingData() = saving
    override suspend fun replace(
        track: MetadataTrack, have: DownloadedTrack, owned: SpottyFlyOwnedSong, mayPlace: () -> Boolean,
    ): Boolean {
        if (!mayPlace()) return false
        replaced += track.id
        sources[track.id] = HOLYARRS_ID
        return true
    }

    override suspend fun wish(track: MetadataTrack) {
        wished += track.id
    }
}

class SpottyFlyUpgradeTest {
    private val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "spottyfly-upgrade-${kotlin.random.Random.nextLong()}"
    private val automatic = MutableStateFlow(true)
    private val phone = Phone()

    private fun upgrader() = SpottyFlyUpgrader(phone, dir, automatic, CoroutineScope(Dispatchers.Default))

    @Test
    fun onlyAClearlyBetterCopyCounts() {
        assertTrue(spottyFlyIsBetter(file(128), owned(320), MINUTES))
        assertTrue(spottyFlyIsBetter(file(320, "audio/mpeg"), owned(900, "flac"), MINUTES))
        assertFalse(spottyFlyIsBetter(file(256), owned(320), MINUTES))
        assertFalse(spottyFlyIsBetter(file(900, "audio/flac"), owned(1000, "flac"), MINUTES))
        assertFalse(spottyFlyIsBetter(file(128), owned(96), MINUTES))
        // With no length there is no telling one lossy file from another.
        assertFalse(spottyFlyIsBetter(file(128), owned(320), 0))
    }

    @Test
    fun replacesByItselfAndSaysWhatItCost() = runTest {
        val upgrader = upgrader()
        upgrader.pass()
        assertEquals(listOf("one", "two"), phone.replaced)
        assertEquals(2, upgrader.state.value.replaced)
        assertEquals(2 * (900 - 128) * MINUTES / 8, upgrader.state.value.extraBytes)
        // Kept for after a restart.
        assertEquals(2, upgrader().state.value.replaced)
    }

    @Test
    fun leavesAloneWhatIsPlayingOrOnMobileData() = runTest {
        val upgrader = upgrader()
        phone.unmetered = false
        upgrader.pass()
        assertTrue(phone.replaced.isEmpty())
        phone.unmetered = true
        phone.playing = setOf("one")
        upgrader.pass()
        assertEquals(listOf("two"), phone.replaced)
        phone.playing = emptySet()
        upgrader.pass()
        assertEquals(listOf("two", "one"), phone.replaced)
    }

    @Test
    fun stopsWhenThePhoneIsNearlyFull() = runTest {
        val upgrader = upgrader()
        phone.free = 500_000_000
        upgrader.pass()
        assertTrue(phone.replaced.isEmpty())
        assertTrue(upgrader.state.value.lowSpace)
        phone.free = 100_000_000_000
        upgrader.pass()
        assertFalse(upgrader.state.value.lowSpace)
        assertEquals(2, phone.replaced.size)
    }

    @Test
    fun dataSaverDownloadsAreNotMadeLargerByThemselves() = runTest {
        phone.saving = true
        upgrader().pass()
        assertTrue(phone.replaced.isEmpty())
    }

    @Test
    fun withTheSwitchOffOnlyWhatIsAskedFor() = runTest {
        automatic.value = false
        phone.held = mapOf("one" to owned(900, "flac"))
        val upgrader = upgrader()
        upgrader.pass()
        assertTrue(phone.replaced.isEmpty())

        val look = upgrader.look(phone.songs)
        assertEquals(listOf("one"), look.better.map { it.id })
        assertEquals(listOf("two"), look.missing.map { it.id })
        upgrader.take(look)
        assertEquals(listOf("two"), phone.wished)
        upgrader.pass()
        assertEquals(listOf("one"), phone.replaced)

        // It arrives later, and is taken although the switch is still off.
        phone.held = mapOf("two" to owned(320))
        upgrader.take(SpottyFlyUpgradeLook(emptyList(), listOf(song("two"))))
        upgrader.pass()
        assertEquals("two", phone.replaced.last())
    }
}
