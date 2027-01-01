/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.SupervisorJob

class SpottyFlyVoicePackTest {
    private val root = Files.createTempDirectory("voices").toFile()
    private var now = 1_000_000L
    private val day = 24 * 60 * 60 * 1000L

    private val zip = File(root, "served.zip").also { file ->
        ZipOutputStream(file.outputStream()).use { out ->
            listOf("model.onnx", "tokens.txt", "espeak-ng-data/lang/gmw/en", "../escaped", "surprise.sh").forEach {
                out.putNextEntry(ZipEntry(it))
                out.write(it.toByteArray())
                out.closeEntry()
            }
        }
    }
    private val sha = MessageDigest.getInstance("SHA-256").digest(zip.readBytes()).joinToString("") { "%02x".format(it) }

    private fun packs(expected: String = sha) = FileVoicePacks(
        File(root, "voices"), "https://example.invalid/voice.zip", expected, 1,
        { _, into, progress -> zip.copyTo(into, overwrite = true); progress(1f) },
        CoroutineScope(SupervisorJob()), { now },
    )

    private fun FileVoicePacks.fetched() = apply {
        download()
        runBlocking { state.first { it.ready || it.failed } }
    }

    @AfterTest
    fun clear() {
        root.deleteRecursively()
    }

    @Test
    fun onlyTheExpectedFilesAreUnpacked() {
        val packs = packs().fetched()
        assertTrue(packs.state.value.ready)
        assertTrue(File(packs.folder, "espeak-ng-data/lang/gmw/en").isFile)
        assertFalse(File(packs.folder, "surprise.sh").exists())
        assertFalse(File(root, "voices/escaped").exists())
    }

    @Test
    fun aFileThatIsNotTheOneExpectedIsThrownAway() {
        val packs = packs("0".repeat(64)).fetched()
        assertTrue(packs.state.value.failed)
        assertFalse(packs.folder.exists())
        assertEquals(emptyList(), File(root, "voices").list().orEmpty().toList())
    }

    @Test
    fun anUnusedVoiceGoesAfterTwoDays() {
        val packs = packs().fetched()
        now += day
        packs.tidy(wanted = false)
        assertTrue(packs.state.value.ready)
        now += day
        packs.tidy(wanted = false)
        assertFalse(packs.state.value.ready)
        assertFalse(packs.folder.exists())
    }

    @Test
    fun theChosenDjsVoiceStaysHoweverLongItIsUnused() {
        val packs = packs().fetched()
        now += 30 * day
        packs.tidy(wanted = true)
        assertTrue(packs.state.value.ready)
        // And the two days start again from when it was last chosen.
        now += day
        packs.tidy(wanted = false)
        assertTrue(packs.state.value.ready)
    }
}
