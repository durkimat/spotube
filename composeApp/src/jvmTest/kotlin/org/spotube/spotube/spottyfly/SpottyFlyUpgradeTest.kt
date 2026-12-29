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
    override suspend fun have(track: MetadataTrack) = files[track.id] ?: file(128)
    override fun source(trackId: String) = sources[trackId]
    override suspend fun owned(track: MetadataTrack) = held[track.id]
    override fun holyReady() = ready
    override fun mayRun() = unmetered
    override fun inUse() = playing
    override fun freeBytes(location: String) = free
    var quality = SpottyFlyLevel.High
    var rule = SpottyFlyLossless.Convert
    var noRoom = false
    var files = mutableMapOf<String, DownloadedTrack>()
    val converted = ArrayList<String>()
    override fun level() = quality
    override fun lossless() = rule
    override suspend fun full() = noRoom
    override fun isLossless(have: DownloadedTrack, durationMs: Long) = have.contentType == "audio/flac"
    override suspend fun convert(
        track: MetadataTrack, have: DownloadedTrack, bitrate: Int, mayPlace: () -> Boolean,
    ): Boolean {
        converted += track.id
        files[track.id] = DownloadedTrack("/music/${track.id}.m4a", bitrate / 8L * MINUTES / 1000, "audio/mp4", true)
        return true
    }
    override suspend fun replace(
        track: MetadataTrack, have: DownloadedTrack, owned: SpottyFlyOwnedSong, mayPlace: () -> Boolean,
    ): Long? {
        if (!mayPlace()) return null
        replaced += track.id
        sources[track.id] = HOLYARRS_ID
        return spottyFlyExpectedBytes(owned, track.durationMs, quality)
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
        assertTrue(spottyFlyIsBetter(file(320, "audio/mpeg"), owned(900, "flac"), MINUTES, SpottyFlyLevel.Lossless))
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
        // Converted on arrival, so it costs what a 320 kbps file does.
        assertEquals(2 * (320 - 128) * MINUTES / 8, upgrader.state.value.extraBytes)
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
        phone.quality = SpottyFlyLevel.DataSaver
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

    @Test
    fun aLosslessCopyIsJudgedOnWhatItWouldBecome() {
        val flac = owned(900, "flac")
        fun better(kbps: Int, level: SpottyFlyLevel, choice: SpottyFlyLossless = SpottyFlyLossless.Convert) =
            spottyFlyIsBetter(file(kbps), flac, MINUTES, level, choice)
        assertTrue(better(128, SpottyFlyLevel.High))
        assertFalse(better(256, SpottyFlyLevel.High))
        assertTrue(better(256, SpottyFlyLevel.Lossless))
        assertFalse(better(128, SpottyFlyLevel.High, SpottyFlyLossless.Keep))
        assertFalse(better(128, SpottyFlyLevel.High, SpottyFlyLossless.Skip))
        assertTrue(better(128, SpottyFlyLevel.Lossless, SpottyFlyLossless.Skip))
    }

    @Test
    fun aConvertedFileIsFetchedAgainOnceLosslessIsWanted() = runTest {
        phone.songs = listOf(song("one"))
        phone.sources["one"] = HOLYARRS_ID
        phone.files["one"] = DownloadedTrack("/music/a.m4a", 320 * MINUTES / 8, "audio/mp4", true)
        upgrader().pass()
        assertTrue(phone.replaced.isEmpty())
        phone.quality = SpottyFlyLevel.Lossless
        upgrader().pass()
        assertEquals(listOf("one"), phone.replaced)
    }

    @Test
    fun nothingIsSwappedWithNoRoom() = runTest {
        phone.noRoom = true
        upgrader().pass()
        assertTrue(phone.replaced.isEmpty())
    }

    @Test
    fun theLosslessDownloadsCanBeMadeSmaller() = runTest {
        phone.files["one"] = file(900, "audio/flac")
        val upgrader = upgrader()
        val found = upgrader.convertible()!!
        assertEquals(listOf("one"), found.tracks.map { it.id })
        assertEquals((900 - 320) * MINUTES / 8, found.frees)
        upgrader.convert(found)
        assertEquals(listOf("one"), phone.converted)
        assertEquals(0, upgrader.converting.value?.left)
        phone.quality = SpottyFlyLevel.Lossless
        assertEquals(null, upgrader.convertible())
    }
}
