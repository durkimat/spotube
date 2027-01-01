/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import co.touchlab.kermit.Logger
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What the download may contain. Anything else in it is left where it is. */
private val PACKED = Regex("""model\.onnx|tokens\.txt|MODEL_CARD|NOTICE\.txt|espeak-ng-data/(lang/gmw/)?[A-Za-z0-9_-]+""")

/**
 * The downloaded voice, kept under [dir]. It is a zip, taken only if it is exactly the one expected ([sha256]).
 * [fetch] saves the file at a web address, saying how far it has got.
 */
class FileVoicePacks(
    private val dir: File,
    private val url: String,
    private val sha256: String,
    override val megabytes: Int,
    private val fetch: suspend (url: String, into: File, progress: (Float) -> Unit) -> Unit,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
) : SpottyFlyVoicePacks {
    /** Where the voice is once it has arrived. */
    val folder = File(dir, "scots")
    private val used = File(folder, "used")
    private val part = File(dir, "scots.zip.part")
    private val unpacking = File(dir, "scots.new")
    private var downloading: Job? = null

    private val _state = MutableStateFlow(PackState(ready = present()))
    override val state: StateFlow<PackState> = _state.asStateFlow()

    // The marker is written last, so a voice cut short on the way isn't taken for a whole one.
    private fun present() = used.isFile && File(folder, "model.onnx").isFile

    @Synchronized
    override fun download() {
        if (present() || downloading?.isActive == true) return
        _state.value = PackState(fraction = 0f)
        downloading = scope.launch(Dispatchers.IO) {
            try {
                dir.mkdirs()
                fetch(url, part) { _state.value = PackState(fraction = it) }
                check(digest(part) == sha256) { "The voice that arrived isn't the one expected" }
                unpack()
                _state.value = PackState(ready = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.withTag("SpottyFly").w(e) { "Couldn't get the DJ's voice" }
                _state.value = PackState(failed = true)
            } finally {
                part.delete()
                unpacking.deleteRecursively()
            }
        }
    }

    private fun unpack() {
        unpacking.deleteRecursively()
        ZipFile(part).use { zip ->
            for (entry in zip.entries()) {
                if (entry.isDirectory || !PACKED.matches(entry.name)) continue
                val file = File(unpacking, entry.name)
                file.parentFile?.mkdirs()
                zip.getInputStream(entry).use { from -> file.outputStream().use { from.copyTo(it) } }
            }
        }
        check(File(unpacking, "model.onnx").isFile) { "The voice is missing from its download" }
        File(unpacking, "used").writeText(now().toString())
        folder.deleteRecursively()
        check(unpacking.renameTo(folder)) { "Couldn't put the voice in place" }
    }

    private fun digest(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    override fun touch() {
        if (present()) runCatching { used.writeText(now().toString()) }
    }

    @Synchronized
    override fun tidy(wanted: Boolean) {
        // A download that has put its voice in place is over, even if its job has yet to end.
        if (downloading?.isActive == true && !present()) return
        part.delete()
        unpacking.deleteRecursively()
        if (!folder.exists()) return
        if (wanted && present()) return touch()
        // A folder without its marker is no use to anyone.
        val last = runCatching { used.readText().toLong() }.getOrNull()
        if (last == null || isStaleVoice(last, now(), wanted)) {
            folder.deleteRecursively()
            _state.value = PackState()
        }
    }
}
