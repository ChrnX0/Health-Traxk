package club.touchtech.openmemeband.backup

import android.net.Uri
import club.touchtech.openmemeband.backup.AppBackup.RestoreResult
import club.touchtech.openmemeband.ui.RealApp
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** What goes into a backup's file, and what is said of one that this version can't take. JUnit 4, for Robolectric. */
class BackupFileTest : RealApp() {
    private val copy by lazy { File(app.cacheDir, "copy.zip") }

    /** Everything in a backup made now, by name. */
    private fun backUp(): Map<String, ByteArray> {
        assertTrue(AppBackup.backup(app, Uri.fromFile(copy)) > 0)
        return ZipFile(copy).use { zip -> zip.entries().asSequence().associate { it.name to zip.getInputStream(it).readBytes() } }
    }

    /** What the app makes of a backup with these [entries]. */
    private fun read(entries: Map<String, ByteArray>): RestoreResult {
        ZipOutputStream(copy.outputStream()).use { zip ->
            entries.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        val uri = Uri.fromFile(copy)
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { copy.inputStream() }
        return AppBackup.stageRestore(app, uri).also { AppBackup.cancelStaged(app) }
    }

    @Test
    fun `one that holds more than this version knows of is from a newer one`() {
        File(app.filesDir, "sport_zones.json").writeText("{}")
        val entries = backUp()
        assertTrue(read(entries) is RestoreResult.Staged)

        val more = "{}".toByteArray()
        val manifest = JSONObject(entries.getValue(MANIFEST).decodeToString())
        manifest.put("files", manifest.getInt("files") + 1)
        manifest.getJSONObject("sha256").put("files/made_later.json", sha256(more))
        val newer = entries + mapOf("files/made_later.json" to more, MANIFEST to manifest.toString().toByteArray())
        assertEquals(RestoreResult.TooNew, read(newer))

        assertEquals("one of its files is missing", RestoreResult.NotABackup, read(entries - "files/sport_zones.json"))
        assertEquals("one of its files is another", RestoreResult.NotABackup, read(entries + ("files/sport_zones.json" to "[]".toByteArray())))
    }

    /** Android renames a preferences file to .bak, writes the new one in its place, and only then deletes the .bak. */
    @Test
    fun `what is being written at that moment goes in whole`() {
        val folder = File(app.dataDir, "shared_prefs").apply { mkdirs() }
        File(folder, "sleep_notes.xml").writeText(WHOLE.take(60))
        File(folder, "sleep_notes.xml.bak").writeText(WHOLE)
        File(folder, "star_nudge.xml").delete()
        File(folder, "star_nudge.xml.bak").writeText(WHOLE)
        val entries = backUp()
        assertEquals("cut short", WHOLE, entries["shared_prefs/sleep_notes.xml"]?.decodeToString())
        assertEquals("not begun yet", WHOLE, entries["shared_prefs/star_nudge.xml"]?.decodeToString())
        assertTrue(read(entries) is RestoreResult.Staged)
    }

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private companion object {
        const val MANIFEST = "openmemeband-backup.json"
        const val WHOLE = "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n    <boolean name=\"kept\" value=\"true\" />\n</map>\n"
    }
}
