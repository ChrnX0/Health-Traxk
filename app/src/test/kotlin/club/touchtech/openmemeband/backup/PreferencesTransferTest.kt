package club.touchtech.openmemeband.backup

import android.content.Context
import android.net.Uri
import club.touchtech.openmemeband.backup.AppBackup.RestoreResult
import club.touchtech.openmemeband.data.ShadowFullDisk
import club.touchtech.openmemeband.features.SettingMemory
import club.touchtech.openmemeband.health.JsonFile
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Settings travel alone: what the file lacks, the database above all, stays as it was. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class PreferencesTransferTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private fun live(path: String) = File(context.dataDir, path).apply { parentFile?.mkdirs() }

    private fun read(archive: File) = PreferencesTransfer.stage(context) { archive.inputStream() }

    private fun restore(archive: File) {
        assertTrue(read(archive) is RestoreResult.Staged)
        PreferencesTransfer.markConfirmed(context)
        PreferencesTransfer.applyPending(context)
    }

    @Test
    fun `restoring replaces only the settings in the file`() {
        live("files/guidance.json").writeText("old choice")
        live("files/sport_zones.json").delete()
        val archive = File(context.cacheDir, "settings.zip")
        assertEquals(1, PreferencesTransfer.export(context, Uri.fromFile(archive)))

        live("files/guidance.json").writeText("new choice")
        live("files/sport_zones.json").writeText("made later")
        live("databases/health.db").writeText("history")
        assertTrue(read(archive) is RestoreResult.Staged)
        PreferencesTransfer.applyPending(context)
        assertEquals("not confirmed, so nothing changes", "new choice", live("files/guidance.json").readText())

        live("files/guidance.json.bak").writeText("left there by an Android that closed the app")
        restore(archive)
        assertEquals("old choice", live("files/guidance.json").readText())
        assertFalse("it would come back over the restored one", live("files/guidance.json.bak").exists())
        assertEquals("made later", live("files/sport_zones.json").readText())
        assertEquals("history", live("databases/health.db").readText())
    }

    @Test
    @Config(shadows = [ShadowFullDisk::class])
    fun `what is only in memory yet goes along too`() {
        live("files/guidance.json").writeText("""{"goal":"old choice"}""")
        val guidance = JsonFile("guidance.json")
        try {
            ShadowFullDisk.full = true
            guidance.edit(context) { it.put("goal", "new choice") }
            assertEquals("the phone is full", """{"goal":"old choice"}""", live("files/guidance.json").readText())
        } finally {
            ShadowFullDisk.full = false
        }
        val archive = File(context.cacheDir, "settings.zip")
        PreferencesTransfer.export(context, Uri.fromFile(archive))
        live("files/guidance.json").delete()
        restore(archive)
        assertEquals("""{"goal":"new choice"}""", live("files/guidance.json").readText())
    }

    @Test
    fun `what only the app knows of a band goes along, and not the history`() = runTest {
        fun memory() = SettingMemory(context, backgroundScope, flowOf("AA:BB")).also { runCurrent() }
        memory().apply {
            chose("the check", before = "false", value = "true")
            taken("the check", "true")
        }
        val archive = File(context.cacheDir, "settings.zip")
        assertEquals(1, PreferencesTransfer.export(context, Uri.fromFile(archive)))

        context.getSharedPreferences(SettingMemory.PREFS, Context.MODE_PRIVATE).edit().clear().commit()
        restore(archive)
        val here = memory().records.value
        assertEquals("true", here.chosen("the check"))
        assertTrue(here.changes.isEmpty())
    }

    @Test
    fun `a file with anything else in it is refused`() {
        val archive = File(context.cacheDir, "crafted.zip")
        val zones = "{}"
        write(archive, "databases/health.db" to "1")
        assertEquals(RestoreResult.NotABackup, read(archive))
        write(archive, "files/sport_zones.json" to zones, "databases/health.db" to "1", MANIFEST to manifest("files/sport_zones.json" to zones))
        assertEquals(RestoreResult.NotABackup, read(archive))
        assertFalse(File(context.noBackupFilesDir, "restore-preferences/databases").exists())
        write(archive, "files/sport_zones.json" to zones, MANIFEST to manifest("files/sport_zones.json" to zones))
        assertTrue("without it, it is one", read(archive) is RestoreResult.Staged)
    }

    @Test
    fun `a file with more settings than this version knows of is from a newer one`() {
        val archive = File(context.cacheDir, "newer.zip")
        val files = arrayOf("files/sport_zones.json" to "{}", "files/made_later.json" to "{}")
        write(archive, *files, MANIFEST to manifest(*files))
        assertEquals(RestoreResult.TooNew, read(archive))
        write(archive, files[0], MANIFEST to manifest(files[0], format = 2))
        assertEquals("nor can it be sure of another format", RestoreResult.TooNew, read(archive))
    }

    private fun write(archive: File, vararg entries: Pair<String, String>) = ZipOutputStream(archive.outputStream()).use { zip ->
        entries.forEach { (name, text) ->
            zip.putNextEntry(ZipEntry(name))
            zip.write(text.toByteArray())
        }
    }

    private fun manifest(vararg files: Pair<String, String>, format: Int = 1): String {
        val sums = files.associate { (name, text) ->
            name to MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
        }
        return JSONObject().put("app", "Health Traxk").put("format", format).put("versionName", "9").put("sha256", JSONObject(sums)).toString()
    }

    private companion object {
        const val MANIFEST = "health-traxk-preferences.json"
    }
}
