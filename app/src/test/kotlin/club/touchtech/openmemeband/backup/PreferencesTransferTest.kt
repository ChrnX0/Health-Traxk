package club.touchtech.openmemeband.backup

import android.content.Context
import android.net.Uri
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Settings travel alone: what the file lacks, the database above all, stays as it was. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class PreferencesTransferTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private fun live(path: String) = File(context.dataDir, path).apply { parentFile?.mkdirs() }

    @Test
    fun `restoring replaces only the settings in the file`() {
        live("files/guidance.json").writeText("old choice")
        live("files/sport_zones.json").delete()
        val archive = File(context.cacheDir, "settings.zip")
        assertEquals(1, PreferencesTransfer.export(context, Uri.fromFile(archive)))

        live("files/guidance.json").writeText("new choice")
        live("files/sport_zones.json").writeText("made later")
        live("databases/health.db").writeText("history")
        assertNotNull(PreferencesTransfer.stage(context) { archive.inputStream() })
        PreferencesTransfer.applyPending(context)
        assertEquals("not confirmed, so nothing changes", "new choice", live("files/guidance.json").readText())

        assertNotNull(PreferencesTransfer.stage(context) { archive.inputStream() })
        PreferencesTransfer.markConfirmed(context)
        PreferencesTransfer.applyPending(context)
        assertEquals("old choice", live("files/guidance.json").readText())
        assertEquals("made later", live("files/sport_zones.json").readText())
        assertEquals("history", live("databases/health.db").readText())
    }

    @Test
    fun `a file with anything else in it is refused`() {
        val archive = File(context.cacheDir, "crafted.zip")
        ZipOutputStream(archive.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("databases/health.db"))
            zip.write(1)
        }
        assertNull(PreferencesTransfer.stage(context) { archive.inputStream() })
        assertFalse(File(context.noBackupFilesDir, "restore-preferences/databases").exists())
    }
}
