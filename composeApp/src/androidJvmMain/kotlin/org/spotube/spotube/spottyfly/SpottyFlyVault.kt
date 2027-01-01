/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * What a backup holds: settings, sign-ins, plugins, playlists and which lists are downloaded. No music,
 * and nothing that can be fetched again. Android's own backup takes the same, listed in
 * `res/xml/spottyfly_backup_rules.xml` and `spottyfly_extraction_rules.xml`; a test keeps them in step.
 */
internal val SETTINGS_FILES = listOf(
    "spotube.preferences_pb", "spotube_plugins.preferences_pb", "spotube_cookies.preferences_pb",
    "spotube_matched_tracks.preferences_pb", "spotube_local_media.preferences_pb",
    "spotube_blacklist.preferences_pb", "spotube_local_playlists.preferences_pb",
) + listOf(
    "backup_sources", "broadcast.json", "calm_theme_installed", "calm_theme_version", "cast_formats",
    "download_on_mobile_data", "favourites.json", "folded_sections", "foryou.json", "library.json", "home.json", "played.json", "foreign.json", "library_grid", "library_order",
    "library_sources", "lyrics_sources", "playlists.json", "profile.json", "music_assistant", "no_online_info", "quality", "sources",
    "theme_installed", "use_standard_interface", "download_lists.json", "download_failures.json",
    "home_categories", "audiobookshelf.json", "holyarrs.json", "holyarrs_wishes.json", "podcastindex.json", "aidj.json", "source_choices", "download_copies", "history.json",
).map { "spottyfly/$it" }

/** Folders taken whole, and replaced whole. */
internal val FOLDERS = listOf("plugins", "themes") +
    listOf("own_covers", "profile", "source_icons").map { "spottyfly/$it" }

private val MAGIC = "SFB2".encodeToByteArray()

/** Earlier backups: the same zip, encrypted under a password. */
private val LOCKED = "SFB1".encodeToByteArray()
private const val SALT = 16
private const val IV = 12
private const val ROUNDS = 600_000
private const val MOST_BYTES = 200L * 1024 * 1024

/**
 * Puts the app's settings into one file, and puts them back. Restoring is done in two
 * steps, because the files are in use while the app runs: [stage] unpacks beside them, and [applyStaged]
 * moves them into place as the app next starts.
 */
class SpottyFlyVault(private val files: File) {
    private val staged = File(files, "restore_pending")
    private val ready = File(staged, ".ready")

    fun seal(): ByteArray {
        val zipped = ByteArrayOutputStream()
        zipped.write(MAGIC)
        ZipOutputStream(zipped).use { zip ->
            val folders = FOLDERS.flatMap { File(files, it).walkTopDown().filter(File::isFile).toList() }
            (SETTINGS_FILES.map { File(files, it) }.filter(File::isFile) + folders).forEach { file ->
                zip.putNextEntry(ZipEntry(file.relativeTo(files).invariantSeparatorsPath))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        return zipped.toByteArray()
    }

    /** Whether [sealed] is one of the earlier backups, which were locked with a password. */
    fun locked(sealed: ByteArray): Boolean = sealed.startsWith(LOCKED)

    private fun ByteArray.startsWith(magic: ByteArray) = size > magic.size && copyOf(magic.size).contentEquals(magic)

    /** The zip inside an earlier, locked backup, or null if [password] doesn't open it. */
    private fun open(sealed: ByteArray, password: String): ByteArray? {
        val start = LOCKED.size + SALT + IV
        if (sealed.size <= start) return null
        val salt = sealed.copyOfRange(LOCKED.size, LOCKED.size + SALT)
        val iv = sealed.copyOfRange(LOCKED.size + SALT, start)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(password.toCharArray(), salt, ROUNDS, 256)).encoded
        return try {
            Cipher.getInstance("AES/GCM/NoPadding").run {
                init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
                updateAAD(sealed, 0, start)
                doFinal(sealed, start, sealed.size - start)
            }
        } catch (e: AEADBadTagException) {
            null
        }
    }

    /** False when [sealed] isn't a backup, or is a locked one that [password] doesn't open. */
    fun stage(sealed: ByteArray, password: String = ""): Boolean {
        val zipped = when {
            sealed.startsWith(MAGIC) -> sealed.copyOfRange(MAGIC.size, sealed.size)
            locked(sealed) -> open(sealed, password) ?: return false
            else -> return false
        }
        staged.deleteRecursively()
        var written = 0L
        ZipInputStream(ByteArrayInputStream(zipped)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory || !allowed(entry.name)) continue
                val target = File(staged, entry.name)
                target.parentFile?.mkdirs()
                target.outputStream().use { written += zip.copyTo(it) }
                check(written <= MOST_BYTES) { "The backup is too large" }
            }
        }
        ready.parentFile?.mkdirs()
        ready.writeText("")
        return true
    }

    fun applyStaged() {
        // Half an unpacked backup is thrown away rather than used.
        if (ready.isFile) {
            FOLDERS.forEach { name ->
                val from = File(staged, name)
                if (!from.isDirectory) return@forEach
                File(files, name).deleteRecursively()
                from.renameTo(File(files, name).apply { parentFile?.mkdirs() })
            }
            SETTINGS_FILES.forEach { name ->
                val from = File(staged, name)
                if (!from.isFile) return@forEach
                val to = File(files, name)
                to.parentFile?.mkdirs()
                from.copyTo(to, overwrite = true)
            }
        }
        staged.deleteRecursively()
    }

    private fun allowed(name: String) = name in SETTINGS_FILES ||
        (FOLDERS.any { name.startsWith("$it/") } && '\\' !in name && name.split('/').none { it.isEmpty() || it == "." || it == ".." })
}
