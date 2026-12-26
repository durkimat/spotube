/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.SecureRandom
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** What a backup holds: settings, sign-ins, plugins and playlists. No music, and nothing that can be fetched again. */
private val SETTINGS_FILES = listOf(
    "spotube.preferences_pb", "spotube_plugins.preferences_pb", "spotube_cookies.preferences_pb",
    "spotube_matched_tracks.preferences_pb", "spotube_local_media.preferences_pb",
    "spotube_blacklist.preferences_pb", "spotube_local_playlists.preferences_pb",
) + listOf(
    "backup_sources", "broadcast.json", "calm_theme_installed", "calm_theme_version", "cast_formats",
    "download_on_mobile_data", "favourites.json", "folded_sections", "foryou.json", "library.json", "library_grid", "library_order",
    "library_sources", "lyrics_sources", "playlists.json", "profile.json", "music_assistant", "no_online_info", "quality", "sources",
    "theme_installed", "use_standard_interface",
).map { "spottyfly/$it" }

/** Folders taken whole, and replaced whole. */
private val FOLDERS = listOf("plugins", "themes") +
    listOf("own_covers", "profile", "source_icons").map { "spottyfly/$it" }

private val MAGIC = "SFB1".encodeToByteArray()
private const val SALT = 16
private const val IV = 12
private const val ROUNDS = 600_000
private const val MOST_BYTES = 200L * 1024 * 1024

/**
 * Seals the app's settings into one password-protected file, and puts them back. Restoring is done in two
 * steps, because the files are in use while the app runs: [stage] unpacks beside them, and [applyStaged]
 * moves them into place as the app next starts.
 */
class SpottyFlyVault(private val files: File) {
    private val staged = File(files, "restore_pending")
    private val ready = File(staged, ".ready")

    fun seal(password: String): ByteArray {
        val zipped = ByteArrayOutputStream()
        ZipOutputStream(zipped).use { zip ->
            val folders = FOLDERS.flatMap { File(files, it).walkTopDown().filter(File::isFile).toList() }
            (SETTINGS_FILES.map { File(files, it) }.filter(File::isFile) + folders).forEach { file ->
                zip.putNextEntry(ZipEntry(file.relativeTo(files).invariantSeparatorsPath))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        val random = SecureRandom()
        val salt = ByteArray(SALT).also(random::nextBytes)
        val iv = ByteArray(IV).also(random::nextBytes)
        val head = MAGIC + salt + iv
        return head + cipher(Cipher.ENCRYPT_MODE, password, salt, iv).run {
            updateAAD(head)
            doFinal(zipped.toByteArray())
        }
    }

    /** False when [sealed] isn't a backup, or [password] doesn't open it. */
    fun stage(sealed: ByteArray, password: String): Boolean {
        val start = MAGIC.size + SALT + IV
        if (sealed.size <= start || !sealed.copyOf(MAGIC.size).contentEquals(MAGIC)) return false
        val salt = sealed.copyOfRange(MAGIC.size, MAGIC.size + SALT)
        val iv = sealed.copyOfRange(MAGIC.size + SALT, start)
        val zipped = try {
            cipher(Cipher.DECRYPT_MODE, password, salt, iv).run {
                updateAAD(sealed, 0, start)
                doFinal(sealed, start, sealed.size - start)
            }
        } catch (e: AEADBadTagException) {
            return false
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

    private fun cipher(mode: Int, password: String, salt: ByteArray, iv: ByteArray): Cipher {
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(password.toCharArray(), salt, ROUNDS, 256)).encoded
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        }
    }
}
