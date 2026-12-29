package club.touchtech.openmemeband.backup

import android.net.Uri
import club.touchtech.openmemeband.backup.AppBackup.RestoreResult
import club.touchtech.openmemeband.backup.BackupEntries.MANIFEST
import club.touchtech.openmemeband.ui.RealApp
import java.io.File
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
        return BackupEntries.of(copy)
    }

    /** What the app makes of a backup with these [entries]. */
    private fun read(entries: Map<String, ByteArray>): RestoreResult {
        BackupEntries.write(copy, entries)
        val uri = Uri.fromFile(copy)
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { copy.inputStream() }
        return AppBackup.stageRestore(app, uri).also {
            unpacked = staging.walkTopDown().filter { it.isFile }.map { it.relativeTo(staging).invariantSeparatorsPath }.toSet()
            AppBackup.cancelStaged(app)
        }
    }

    /** What the last one read would have put on the phone. */
    private var unpacked = emptySet<String>()
    private val staging by lazy { File(app.noBackupFilesDir, "restore") }

    /** These [entries] with one file more, that the manifest knows of. */
    private fun with(entries: Map<String, ByteArray>, name: String, bytes: ByteArray): Map<String, ByteArray> {
        val manifest = JSONObject(entries.getValue(MANIFEST).decodeToString())
        manifest.put("files", manifest.getInt("files") + 1)
        manifest.getJSONObject("sha256").put(name, BackupEntries.sha256(bytes))
        return entries + mapOf(name to bytes, MANIFEST to manifest.toString().toByteArray())
    }

    @Test
    fun `one that holds more than this version knows of is from a newer one`() {
        File(app.filesDir, "sport_zones.json").writeText("{}")
        val entries = backUp()
        assertTrue(read(entries) is RestoreResult.Staged)

        assertEquals(RestoreResult.TooNew, read(with(entries, "files/made_later.json", "{}".toByteArray())))

        assertEquals("one of its files is missing", RestoreResult.NotABackup, read(entries - "files/sport_zones.json"))
        assertEquals("one of its files is another", RestoreResult.NotABackup, read(entries + ("files/sport_zones.json" to "[]".toByteArray())))
    }

    @Test
    fun `one that holds what the app no longer keeps is taken, and that is let go of`() {
        val name = "shared_prefs/star_nudge.xml"
        val entries = backUp()
        assertTrue("nobody keeps it any more", name !in entries)
        val older = with(entries, name, "<map />".toByteArray())

        val taken = read(older)
        assertTrue("$taken", taken is RestoreResult.Staged)
        assertTrue("$unpacked", "databases/health.db" in unpacked && name !in unpacked)
        assertEquals("it came damaged, and so may the rest have", RestoreResult.NotABackup, read(older + (name to "<map".toByteArray())))
        assertEquals("it is missing", RestoreResult.NotABackup, read(older - name))
    }

    @Test
    fun `an app closed in the middle of a backup or of a restore leaves nothing behind`() {
        val left = listOf("backup-123/databases/health.db", "restore-archive-123.zip", "drive-restore-123.zip", "phone-move-123.zip")
            .map { File(app.cacheDir, it).apply { parentFile!!.mkdirs() }.apply { writeText("the whole history") } }
        // A copy on its way to Google Drive goes on.
        val going = File(app.cacheDir, "drive-backup-123.zip").apply { writeText("a copy") }
        AppBackup.applyPending(app)
        assertEquals(emptyList<File>(), left.filter { it.exists() })
        assertEquals(false, File(app.cacheDir, "backup-123").exists())
        assertTrue(going.delete())
    }
}
