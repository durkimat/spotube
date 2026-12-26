package org.spotube.spotube.spottyfly

import java.io.File
import java.nio.file.Files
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
        val sealed = SpottyFlyVault(old).seal("a long password")

        val new = folder()
        new.put("plugins/stale/plugin.json", "other")
        val vault = SpottyFlyVault(new)
        assertFalse(vault.stage(sealed, "the wrong one"))
        assertFalse(vault.stage("not a backup".encodeToByteArray(), "a long password"))
        assertTrue(vault.stage(sealed, "a long password"))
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
}
