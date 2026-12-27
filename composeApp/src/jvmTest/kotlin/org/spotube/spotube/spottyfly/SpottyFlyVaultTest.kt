package org.spotube.spotube.spottyfly

import java.io.File
import java.nio.file.Files
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SpottyFlyVaultTest {
    private fun folder() = Files.createTempDirectory("vault").toFile()
    private fun File.put(name: String, text: String) = File(this, name).apply { parentFile.mkdirs() }.writeText(text)

    @Test
    fun settingsAndSignInsComeBackButNotWhatCanBeFetchedAgain() {
        val old = folder()
        old.put("spotube_plugins.preferences_pb", "sign-ins")
        old.put("plugins/abc/plugin.json", "plugin")
        old.put("spottyfly/sources", "mine")
        old.put("spottyfly/covers/a.jpg", "art")
        old.put("spottyfly/playlists.json", "lists")
        old.put("spottyfly/profile.json", "me")
        old.put("spottyfly/own_covers/b.jpg", "picture")
        val sealed = SpottyFlyVault(old).seal()

        val new = folder()
        new.put("plugins/stale/plugin.json", "other")
        val vault = SpottyFlyVault(new)
        assertFalse(vault.stage("not a backup".encodeToByteArray()))
        assertFalse(vault.locked(sealed))
        assertTrue(vault.stage(sealed))
        // Nothing moves until the next start.
        assertFalse(File(new, "spottyfly/sources").exists())
        vault.applyStaged()

        assertEquals("sign-ins", File(new, "spotube_plugins.preferences_pb").readText())
        assertEquals("plugin", File(new, "plugins/abc/plugin.json").readText())
        assertEquals("mine", File(new, "spottyfly/sources").readText())
        assertFalse(File(new, "plugins/stale").exists())
        assertFalse(File(new, "spottyfly/covers").exists())
        assertEquals("lists", File(new, "spottyfly/playlists.json").readText())
        assertEquals("me", File(new, "spottyfly/profile.json").readText())
        assertEquals("picture", File(new, "spottyfly/own_covers/b.jpg").readText())
        assertFalse(File(new, "restore_pending").exists())
    }

    @Test
    fun anEarlierLockedBackupStillOpensWithItsPassword() {
        val old = folder()
        old.put("spottyfly/sources", "mine")
        val zip = SpottyFlyVault(old).seal().let { it.copyOfRange(4, it.size) }
        val salt = ByteArray(16) { 1 }
        val iv = ByteArray(12) { 2 }
        val head = "SFB1".encodeToByteArray() + salt + iv
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec("a long password".toCharArray(), salt, 600_000, 256)).encoded
        val sealed = head + Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            updateAAD(head)
            doFinal(zip)
        }

        val new = folder()
        val vault = SpottyFlyVault(new)
        assertTrue(vault.locked(sealed))
        assertFalse(vault.stage(sealed, "the wrong one"))
        assertTrue(vault.stage(sealed, "a long password"))
        vault.applyStaged()
        assertEquals("mine", File(new, "spottyfly/sources").readText())
    }

    /** Android's backup is told in XML what the app's own backup takes, so the two can drift apart. */
    @Test
    fun androidBacksUpTheSameThings() {
        val expected = (SETTINGS_FILES + FOLDERS).toSet()
        val path = Regex("""<include domain="file" path="([^"]+)"""")
        fun listed(name: String) = path.findAll(File("src/androidMain/res/xml/$name.xml").readText())
            .map { it.groupValues[1] }.toList()
        assertEquals(expected, listed("spottyfly_backup_rules").toSet())
        val newer = listed("spottyfly_extraction_rules")
        assertEquals(expected, newer.toSet())
        // Once for the cloud, once for moving to a new phone.
        assertEquals(expected.size * 2, newer.size)
    }
}
