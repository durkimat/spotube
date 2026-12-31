package org.spotube.spotube.spottyfly

import java.io.File
import java.util.zip.ZipFile
import kotlin.test.Test
import kotlin.test.assertEquals

class SpottyFlyBundledTest {
    @Test
    fun oneOnceRemovedComesBackSwitchedOff() {
        assertEquals(Bundled.ADD, bundledStep(null, addedBefore = false, bundled = "1.0.0"))
        assertEquals(Bundled.ADD_OFF, bundledStep(null, addedBefore = true, bundled = "1.0.0"))
    }

    @Test
    fun onlyAnOlderCopyIsReplaced() {
        assertEquals(Bundled.UPDATE, bundledStep("1.1.0", addedBefore = false, bundled = "1.1.1"))
        assertEquals(Bundled.LEAVE, bundledStep("1.1.1", addedBefore = true, bundled = "1.1.1"))
        assertEquals(Bundled.LEAVE, bundledStep("1.2.0", addedBefore = true, bundled = "1.1.1"))
        assertEquals(Bundled.LEAVE, bundledStep("odd", addedBefore = true, bundled = "1.1.1"))
    }

    @Test
    fun onlySpotifyTakesJobsByItself() {
        assertEquals(listOf("Spotify"), BUNDLED.filter { it.takesJobs }.map { it.name })
    }

    /** The id and version written here must be the file's own, or it is added again at every start. */
    @Test
    fun eachIsTheFileItNames() {
        BUNDLED.forEach { plugin ->
            val file = File("src/commonMain/composeResources/files/${plugin.file}")
            val json = ZipFile(file).use { zip -> zip.getInputStream(zip.getEntry("plugin.json")).reader().readText() }
            fun field(name: String) = Regex("\"$name\"\\s*:\\s*\"([^\"]*)\"").find(json)?.groupValues?.get(1)
            assertEquals(plugin.name, field("name"))
            assertEquals(plugin.author, field("author"))
            assertEquals(plugin.version, field("version"))
        }
    }
}
