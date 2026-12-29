/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import okio.FileSystem
import okio.Path
import okio.SYSTEM
import org.spotube.plugin_interfaces.plugin_apis.audio.AudioQuality

/** What to do with a song that can only be had without loss, when downloads aren't set to Lossless. */
enum class SpottyFlyLossless { Convert, Keep, Skip }

/** The part of making files smaller that only the platform can do. Absent on desktop. */
interface SpottyFlyConverter {
    /** Whether the audio in the file at [location] is stored without loss. Judged on the file itself. */
    fun isLossless(location: String): Boolean
    /** The picture held in the file, if it has one. */
    fun cover(location: String): ByteArray?
    /** Writes the song at [input] to the M4A file [output] as AAC at [bitrate]. Throws if it can't. */
    suspend fun toAac(input: String, output: String, bitrate: Int)
}

/** A lossless file from a source the listener doesn't want one from. */
class SpottyFlyUnwanted : Exception("Only there in lossless")

/** The bit rate a level asks for, or null for Lossless. */
internal val SpottyFlyLevel.bitrate: Int? get() = (nominal as? AudioQuality.Lossy)?.bitrate

/** What [SpottyFlyShrink.apply] left: the file to keep, and whether it was made smaller. */
class SpottyFlyShrunk(val file: Path, val converted: Boolean, val bitrate: Int? = null, val cover: ByteArray? = null)

/** Holds a download that has just arrived to the listener's rules about lossless files. */
class SpottyFlyShrink(
    private val converter: SpottyFlyConverter?,
    private val level: () -> SpottyFlyLevel,
    private val choice: () -> SpottyFlyLossless,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
) {
    /**
     * The file to keep in place of [staged]. A new one is named after it, in the same folder, and
     * [staged] is deleted. A file that can't be converted is kept as it is.
     * Throws [SpottyFlyUnwanted] if it is lossless and the listener doesn't want that.
     */
    suspend fun apply(staged: Path): SpottyFlyShrunk {
        val asIs = SpottyFlyShrunk(staged, false)
        val converter = converter ?: return asIs
        val bitrate = level().bitrate ?: return asIs
        val choice = choice()
        if (choice == SpottyFlyLossless.Keep || !converter.isLossless(staged.toString())) return asIs
        if (choice == SpottyFlyLossless.Skip) throw SpottyFlyUnwanted()
        val smaller = staged.parent!! / "${staged.name.substringBeforeLast('.')}_small.m4a"
        return try {
            val cover = converter.cover(staged.toString())
            converter.toAac(staged.toString(), smaller.toString(), bitrate)
            fileSystem.delete(staged, mustExist = false)
            SpottyFlyShrunk(smaller, true, bitrate, cover)
        } catch (e: CancellationException) {
            fileSystem.delete(smaller, mustExist = false)
            throw e
        } catch (e: Exception) {
            Logger.withTag("SpottyFly").w(e) { "Couldn't convert a download, so it stays lossless" }
            fileSystem.delete(smaller, mustExist = false)
            asIs
        }
    }
}
