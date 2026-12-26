/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import co.touchlab.kermit.Logger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path
import kotlin.time.Clock

/** Who is using this phone. It has nothing to do with any account signed in to. */
@Serializable
data class OwnProfile(val name: String = "", val picture: String = "")

class SpottyFlyProfile(
    private val directory: Path,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val file = directory / "profile.json"
    private val pictures = directory / "profile"
    private val json = Json { ignoreUnknownKeys = true }

    private val _profile = MutableStateFlow(load())
    val profile: StateFlow<OwnProfile> = _profile.asStateFlow()

    fun picturePath(profile: OwnProfile): String? =
        profile.picture.takeIf { it.isNotBlank() }?.let { (pictures / it).toString() }

    fun setName(name: String) = store(_profile.value.copy(name = name.trim()))

    /** Null takes the picture away. */
    fun setPicture(bytes: ByteArray?) {
        val old = _profile.value.picture
        val name = bytes?.let {
            val name = "${now()}.jpg"
            fileSystem.createDirectories(pictures)
            fileSystem.write(pictures / name) { write(it) }
            name
        }.orEmpty()
        store(_profile.value.copy(picture = name))
        if (old.isNotBlank() && old != name) runCatching { fileSystem.delete(pictures / old) }
    }

    private fun store(value: OwnProfile) {
        fileSystem.createDirectories(directory)
        val part = directory / "profile.json.part"
        fileSystem.write(part) { writeUtf8(json.encodeToString(OwnProfile.serializer(), value)) }
        fileSystem.atomicMove(part, file)
        _profile.value = value
    }

    private fun load(): OwnProfile = try {
        if (fileSystem.exists(file)) json.decodeFromString(OwnProfile.serializer(), fileSystem.read(file) { readUtf8() })
        else OwnProfile()
    } catch (e: Exception) {
        Logger.withTag("SpottyFly").w(e) { "Couldn't read the profile" }
        OwnProfile()
    }
}

/** Pictures the listener chose to mark a source with, one PNG each. */
class SpottyFlySourcePictures(
    private val directory: Path,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val folder = directory / "source_icons"

    private val _paths = MutableStateFlow(load())

    /** The picture's path, by source id. */
    val paths: StateFlow<Map<String, String>> = _paths.asStateFlow()

    /** False when [bytes] isn't a PNG, or is too big for an icon. */
    fun set(sourceId: String, bytes: ByteArray): Boolean {
        if (bytes.size > MOST_BYTES || bytes.size < PNG.size || !bytes.copyOf(PNG.size).contentEquals(PNG)) return false
        reset(sourceId)
        fileSystem.createDirectories(folder)
        fileSystem.write(folder / "${safe(sourceId)}@${now()}.png") { write(bytes) }
        _paths.value = load()
        return true
    }

    fun reset(sourceId: String) {
        files().filter { it.name.substringBeforeLast('@') == safe(sourceId) }.forEach { fileSystem.delete(it) }
        _paths.value = load()
    }

    /** The map is keyed as the files are named, so look up through this. */
    fun pathFor(paths: Map<String, String>, sourceId: String): String? = paths[safe(sourceId)]

    private fun files() = if (fileSystem.exists(folder)) fileSystem.list(folder) else emptyList()

    private fun load(): Map<String, String> =
        files().filter { it.name.endsWith(".png") }.associate { it.name.substringBeforeLast('@') to it.toString() }

    private fun safe(id: String) = id.map { if (it.isLetterOrDigit() || it == '-' || it == '.') it else '_' }.joinToString("")

    private companion object {
        const val MOST_BYTES = 2 * 1024 * 1024
        val PNG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    }
}
